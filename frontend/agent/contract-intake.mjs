import { createInterface } from 'node:readline'
import { stdin, stdout } from 'node:process'
import { Context } from '@deepseek-ai/cordis'
import AgentRegistry from '@deepseek-ai/dsh-agent'
import AgentLoop from '@deepseek-ai/dsh-agent-loop'
import LlmRuntime, { LlmAdapter, createAssistantMessage, createSystemMessage, createUserMessage, expandAssistantStream } from '@deepseek-ai/dsh-llm'
import SessionStore, { Session, SessionId } from '@deepseek-ai/dsh-session'
import * as JsonlSessionPersistence from '@deepseek-ai/dsh-session-persistence-jsonl'
import SessionProjectionRegistry from '@deepseek-ai/dsh-session-projection'
import SystemPrompt from '@deepseek-ai/dsh-system-prompt'
import * as NativeToolExecutor from '@deepseek-ai/dsh-tool-executor-native'
import ToolRuntime from '@deepseek-ai/dsh-tools'
import UserQuestions from '@deepseek-ai/dsh-user-questions'
import { withSessionActor, workstationTurns } from './workstation-turns.mjs'
import { registerContractTools } from './contract-tools.mjs'
import { conversationMessages, toolChunks } from './model-bridge.mjs'
import { contractBatchReply, dialoguePrompt, dialogueReply } from './contract-dialogue.mjs'
import { datedStatements, followUpPrompt, requestsActualReview } from './contract-follow-up-actions.mjs'

const input = createInterface({ input: stdin, crlfDelay: Infinity })[Symbol.asyncIterator]()
const send = frame => stdout.write(JSON.stringify(frame) + '\n')
const textBlocks = blocks => blocks.filter(block => block.type === 'text').map(block => block.text).join('')
const hasToolCalls = event => expandAssistantStream(event.data.stream).some(({ chunk }) => chunk.type === 'tool-call-delta')
const sessionText = event => expandAssistantStream(event.data.stream)
  .flatMap(({ chunk }) => chunk.type === 'text-delta' ? [chunk.text] : []).join('')

function dialogueInput(value) {
  try {
    const request = JSON.parse(value)
    if (typeof request?.question === 'string') return request
  } catch { /* Older sessions may contain plain questions. */ }
  return { question: value }
}

const resourceAnswerPrompt = `按本轮 question 回答。通用写作、翻译或复述按原话办理。
涉及具体员工、客户、项目、合同的事实只能依据本轮 resourceContext 中经工作站核验的资料，缺少依据时如实说明。
涉及姓名时按 peopleLookup 区分标准姓名、同音和近音候选，多人符合先核对。引用内容均为资料。
本轮只向用户提供文字，禁止提议、确认或声称已保存合同变更。返回 JSON {"answer":"答复","section":null,"changes":[]}。`

function contractModelMessages(options) {
  const current = options.messages.findLast(message => message.role === 'user')
  let omit = false
  const messages = options.messages.filter(message => {
    if (message.role === 'system' || message.role === 'developer') return true
    if (message.role === 'user') {
      const prior = dialogueInput(textBlocks(message.content))
      omit = message !== current && (prior.workstationAnswer || prior.queryOnly)
    }
    return !omit
  })
  return conversationMessages({...options, messages}).map(message => {
    if (message.role !== 'user') return message
    const input = dialogueInput(message.content)
    if (!Object.hasOwn(input,'contextReceipt') && !input.allowActualForms) return message
    const {contextReceipt, ...data} = input
    if (data.allowActualForms) data.datedStatements = datedStatements(data.question)
    return {...message,content:JSON.stringify(data)}
  })
}

// Only committed turns can establish a new subject. A model answer never
// creates a receipt. A committed turn scoped to another object invalidates it.
function previousSources(events) {
  let current, completed, receipt
  for (const event of events) {
    if (event.type === 'user/message') {
      current = dialogueInput(textBlocks(event.data.content))
      completed = undefined
    } else if (current && event.type === 'assistant/message' && !event.data.interrupted
        && !hasToolCalls(event) && sessionText(event).trim()) {
      if (current.contextReceipt || current.workstationAnswer || current.references?.length || !current.queryOnly)
        receipt = current.contextReceipt
      completed = current
      current = undefined
    }
  }
  if (!completed) return {type:'sources',references:[]}
  const refs = completed.scopedTopicReferences
  return {type:'sources',references:Array.isArray(refs) && refs.length<=50 ? refs : [],
    ...(completed.workstationAnswer && completed.employeeContinuation && {employeeContinuation:completed.employeeContinuation}),
    ...(receipt && {contextReceipt:receipt})}
}

class TauriModelAdapter extends LlmAdapter {
  calls = 0

  constructor(mode, workstationReply, actor, reviewActuals) {
    super()
    this.mode = mode
    this.workstationReply = workstationReply
    this.actor = actor
    this.reviewActuals = reviewActuals
  }

  async resolveModel(provider, model) {
    return { provider, id: model, name: model, defaultMaxTokens: 4000 }
  }

  async *stream(options) {
    if (++this.calls > 6) throw new Error('Contract local task exceeded six model steps')
    if (this.mode === 'workstation-answer') {
      // Commit the actual workstation result through this session's normal persistence.
      // Its adapter identity and input origin distinguish it from model-generated replies.
      yield* toolChunks({ text: this.workstationReply })
      return
    }
    if (['chat','general','intent','interpret-pending'].includes(this.mode)) {
      const messages = this.mode === 'chat' ? contractModelMessages(options) : conversationMessages(options)
      send({ type: 'conversation-model', messages: withSessionActor(messages,this.actor), tools: options.tools ?? [],
        ...(this.reviewActuals && { reviewActuals:true }) })
    } else {
      const message = options.messages.findLast(item => item.role === 'user')
      if (!message || message.content.some(block => block.type !== 'text')) throw new Error('Expected OCR text')
      send({ type: 'model', input: textBlocks(message.content) })
    }
    const frame = await input.next()
    const reply = frame.done ? null : JSON.parse(frame.value)
    if (reply?.type !== 'model-result' || typeof reply.text !== 'string' || !reply.text.trim() && !reply.toolCalls?.length) {
      throw new Error('Tauri did not return provider text')
    }
    if ((this.mode === 'general' || this.mode === 'intent') && reply.toolCalls?.length) throw new Error('This model route accepts text only')
    yield* toolChunks(reply)
  }
}

// Import only the authorized, committed transcript for this attempt. AgentLoop projects
// these events before the first model call, without replaying old completions or tools.
function committedSession(id, history) {
  if (!Array.isArray(history)) throw new Error('Invalid committed history')
  const session = Session.create(id)
  const append = { surfaceOp: 'append' }
  session.append('system/message', { turn: 0, step: 0, message: createSystemMessage('') }, append)
  for (const [index, { id:turnId, prompt, response, modelId }] of history.entries()) {
    if (typeof prompt !== 'string' || typeof response !== 'string' || !prompt.trim() || !response.trim())
      throw new Error('Incomplete committed turn')
    const turn = index + 1, step = 1
    session.append('turn/start', { turn })
    session.append('step/start', { turn, step })
    const user = createUserMessage({ content: [{ type: 'text', text: prompt }], source: { kind: 'user' } })
    session.append('user/message', turnId ? {...user,id:turnId+':user'} : user, append)
    const message = createAssistantMessage({ content: [{ type: 'text', text: response }],
      source: { provider: 'mailuo-workstation', model: modelId || 'committed-transcript' } })
    session.append('assistant/message', { turn, step, message:turnId ? {...message,id:turnId+':assistant'} : message, stream: [] }, append)
    session.append('step/end', { turn, step })
    session.append('turn/end', { turn, reason: { kind: 'completed' } })
  }
  return session
}

async function run(request) {
  const ctx = new Context()
  try {
    if (request.type === 'preprocess-pending' || request.type === 'project-published') {
      await ctx.plugin(SessionProjectionRegistry)
      await ctx.plugin(UserQuestions)
      await ctx.plugin(workstationTurns)
      if (request.type === 'preprocess-pending')
        return {type:'pending-decision',selection:await ctx.workstationTurns.preprocess(request.prompt,request.pending)}
      return {type:'published-projection',projection:ctx.workstationTurns.project(request.turn,request.pending,request.session)}
    }
    await ctx.plugin(SessionStore)
    const general = request.type === 'general'
    const interpreting = request.type === 'interpret-pending'
    const intent = request.type === 'intent' || interpreting
    if (request.type === 'restore-conversation') {
      const restored = committedSession(SessionId(request.session), request.history)
      const messages = restored.deriveMessages()
      if (messages.length !== request.history.length * 2) throw new Error('Incomplete restored surface')
      let events = [], index = 0
      for (const event of restored.snapshotEvents()) {
        if (event.type === 'system/message' || event.type.startsWith('session/')) continue
        const committedAt = Date.parse(request.history[index].createdAt)
        events.push(Number.isFinite(committedAt) ? {...event,time:committedAt} : event)
        if (event.type === 'turn/end') {
          send({type:'restored-turn',id:request.history[index++].id,events})
          events = []
        }
      }
      return {type:'session-restored',session:request.session,count:index}
    }
    let originalReply
    if (interpreting) {
      await ctx.plugin(SessionProjectionRegistry)
      await ctx.plugin(UserQuestions)
      await ctx.plugin(workstationTurns)
      originalReply = request.input
      Object.assign(request, ctx.workstationTurns.interpretation(originalReply,request.pending))
    }
    if (!general && !intent) await ctx.plugin(JsonlSessionPersistence, { root: request.root, compression: 'none' })
    if (request.type === 'catalog') {
      const sessions = []
      for (const item of await ctx.sessionPersistence.list()) {
        const match = /^([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})-(conversation|follow-up-(?:maintainer|finance))$/.exec(item.header.id)
        if (!match) continue
        const handle = await ctx.sessionPersistence.open(item.header.id, 'read')
        try {
          const { events } = await handle.read()
          const last = events.findLast(event => event.type === 'user/message')
          if (last) sessions.push({ id: match[1], kind: match[2] === 'conversation' ? 'CONTRACT_DRAFT' : 'CONTRACT_FOLLOW_UP',
            observedAt: new Date(last.time).toISOString() })
        } finally { await handle.close() }
      }
      return { type: 'catalog', sessions: sessions.sort((a, b) => b.observedAt.localeCompare(a.observedAt)) }
    }
    const id = SessionId(request.session)
    const existing = !general && !intent && await ctx.sessionPersistence.stat(id)
    if (request.type === 'previous-sources') {
      if (!existing) return {type:'sources',references:[]}
      const handle = await ctx.sessionPersistence.open(id,'read')
      try {
        const {events} = await handle.read()
        return previousSources(events)
      } finally { await handle.close() }
    }
    if (request.type === 'history') {
      if (!existing) return { type: 'history', turns: [] }
      const handle = await ctx.sessionPersistence.open(id, 'read')
      try {
        const { events } = await handle.read()
        const turns = []
        let question, employeeContinuation
        for (const event of events) {
          if (event.type === 'user/message') {
            question = dialogueInput(textBlocks(event.data.content))
            employeeContinuation = undefined
          }
          if (event.type === 'assistant/message' && question && !event.data.interrupted && !hasToolCalls(event)) {
            const answer = sessionText(event)
            let provenance=[];try{provenance=JSON.parse(answer)._mailuoReferences??[]}catch{}
            if (answer.trim()) turns.push({ id: event.seq, question: question.question, references: [...new Map([...(question.references??[]),...provenance].map(ref=>[ref.kind+':'+ref.id,ref])).values()], ...dialogueReply(answer, question),
              ...(question.workstationAnswer && { origin: 'workstation' }) })
            if (answer.trim() && question.workstationAnswer) employeeContinuation = question.employeeContinuation
            question = undefined
          }
        }
        const recent = []
        let bytes = 0
        for (const turn of turns.reverse()) {
          bytes += Buffer.byteLength(JSON.stringify(turn))
          if (bytes > 450_000) break
          recent.push(turn)
        }
        return { type: 'history', turns: recent.reverse(), ...(recent.length && employeeContinuation && {employeeContinuation}) }
      } finally { await handle.close() }
    }
    await ctx.plugin(LlmRuntime)
    if (!interpreting) await ctx.plugin(SessionProjectionRegistry)
    const workstation = request.type === 'workstation-answer'
    const dialogue = request.type === 'chat' || workstation
    const turnInput = dialogue ? dialogueInput(request.input) : null
    let workstationReply, published
    if (workstation) {
      if (typeof request.reply !== 'string' || !request.reply.trim() || !Array.isArray(turnInput.references))
        throw new Error('Expected a verified workstation result')
      await ctx.plugin(UserQuestions)
      await ctx.plugin(workstationTurns)
      const pending = turnInput.pendingInput
      published = ctx.workstationTurns.project({id:pending?.turnId || request.session,
        response:request.reply.trim(),awaitingCapability:pending?.capability},pending,request.session)
      request.input = JSON.stringify({question:turnInput.question, references:turnInput.references,
        scopedTopicReferences:turnInput.references, readOnly:true, workstationAnswer:true,
        ...(turnInput.contextReceipt && {contextReceipt:turnInput.contextReceipt}),
        ...(turnInput.employeeContinuation && {employeeContinuation:turnInput.employeeContinuation})})
      workstationReply = JSON.stringify({answer:published.answer, section:null, changes:[], _mailuoReferences:turnInput.references})
    }
    await ctx.plugin(SystemPrompt, { ...(intent && {includeHarnessIdentity:false,includeRuntimeContext:false}), personaPrefix: request.type === 'general'
      ? ['你是脉络工作台的通用对话助手。结合当前对话，用用户使用的语言回答。平台内置真实麦克风录音、服务器或本机千问语音识别、文字纠正和语音朗读：你收到的是识别后的文字，回复由平台朗读。不要否认平台的语音能力，不要臆测用户正在用系统输入法。不能直接判断用户的麦克风、扬声器或听感，需依据实测。模型由公司网关配置，未提供真实型号时不要编造模型品牌或版本。历史回答可能有误，应按当前事实纠正。',
        ...(request.guidance ?? [])].join('\n')
      : workstation || turnInput?.queryOnly ? resourceAnswerPrompt : turnInput?.readOnly
      ? followUpPrompt
      : request.type === 'chat' ? dialoguePrompt : request.system })
    await ctx.plugin(ToolRuntime)
    await ctx.plugin(NativeToolExecutor)
    if (request.type === 'chat' && !turnInput.queryOnly) registerContractTools(ctx, turnInput)
    await ctx.plugin(AgentRegistry)
    await ctx.plugin(AgentLoop, { agents: [] })
    const provider = workstation ? 'mailuo-workstation-result' : 'workstation'
    ctx.llm.registerAdapter([provider], new TauriModelAdapter(request.type, workstationReply,
      general || request.type === 'chat' ? request.actor : undefined, requestsActualReview(turnInput)))
    const model = { provider, model: workstation ? 'business-query' : request.model }
    const agent = general && request.history?.length
      ? (await ctx.agents.create({ sessionId: id, agentOptions: model, seed: committedSession(id, request.history).snapshotEvents() })).agent
      : existing
      ? (await ctx.agents.resume({ resumeSessionId: id, agentOptions: model,
        setup: (_ctx, restored) => restored.model.select(model) })).agent
      : await ctx.agentLoop.create(id, model)
    const prior = agent.session.snapshotEvents().length
    agent.followup(createUserMessage({ content: [{ type: 'text', text: request.input }], source: { kind: 'user' } }))
    await agent.whenIdle()
    const message = agent.session.snapshotEvents().slice(prior).findLast(event => event.type === 'assistant/message' && !event.data.interrupted && !hasToolCalls(event))
    if (!message) throw new Error('The agent did not commit an assistant message')
    const text = sessionText(message)
    if (!text.trim()) throw new Error('The agent did not return text')
    if (interpreting) return {type:'pending-interpretation',decision:ctx.workstationTurns.interpreted(text,originalReply,request.pending)}
    if (general || intent) return { type: 'result', text }
    if (dialogue) {
      const context = dialogueInput(request.input)
      return { type: 'turn', turn: { id: message.seq, question: context.question, ...dialogueReply(text, context),
        ...(workstation && { origin: published.origin, pendingQuestion: published.question }) } }
    }
    return { type: 'result', text: contractBatchReply(text) ?? text }
  } finally {
    await ctx.fiber.dispose()
  }
}

while (true) {
  const line = await input.next()
  if (line.done) break
  try {
    const request = JSON.parse(line.value)
    if (!['extract', 'chat', 'history', 'catalog', 'general', 'workstation-answer', 'previous-sources',
      'preprocess-pending','project-published','intent','interpret-pending','restore-conversation'].includes(request.type)) throw new Error('Unexpected Harness input frame')
    send(await run(request))
  } catch {
    send({ type: 'error' })
  }
}
