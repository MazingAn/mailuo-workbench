import { createInterface } from 'node:readline'
import { stdin, stdout } from 'node:process'
import { Context } from '@deepseek-ai/cordis'
import AgentRegistry from '@deepseek-ai/dsh-agent'
import AgentLoop from '@deepseek-ai/dsh-agent-loop'
import LlmRuntime, { LlmAdapter, createUserMessage, expandAssistantStream } from '@deepseek-ai/dsh-llm'
import SessionStore, { SessionId } from '@deepseek-ai/dsh-session'
import * as JsonlSessionPersistence from '@deepseek-ai/dsh-session-persistence-jsonl'
import SessionProjectionRegistry from '@deepseek-ai/dsh-session-projection'
import SystemPrompt from '@deepseek-ai/dsh-system-prompt'
import * as NativeToolExecutor from '@deepseek-ai/dsh-tool-executor-native'
import ToolRuntime from '@deepseek-ai/dsh-tools'
import { registerContractTools } from './contract-tools.mjs'
import { conversationMessages, toolChunks } from './model-bridge.mjs'
import { contractBatchReply, dialoguePrompt, dialogueReply } from './contract-dialogue.mjs'
import { followUpPrompt } from './contract-follow-up-actions.mjs'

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
  return conversationMessages({...options, messages})
}

class TauriModelAdapter extends LlmAdapter {
  calls = 0

  constructor(mode, workstationReply) {
    super()
    this.mode = mode
    this.workstationReply = workstationReply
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
    if (this.mode === 'chat' || this.mode === 'general') {
      send({ type: 'conversation-model', messages: this.mode === 'chat' ? contractModelMessages(options) : conversationMessages(options), tools: options.tools ?? [] })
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
    if (this.mode === 'general' && reply.toolCalls?.length) throw new Error('General chat accepts text only')
    yield* toolChunks(reply)
  }
}

async function run(request) {
  const ctx = new Context()
  try {
    await ctx.plugin(SessionStore)
    await ctx.plugin(JsonlSessionPersistence, { root: request.root, compression: 'none' })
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
    const existing = await ctx.sessionPersistence.stat(id)
    if (request.type === 'previous-sources') {
      if (!existing) return {type:'sources',references:[]}
      const handle = await ctx.sessionPersistence.open(id,'read')
      try {
        const {events} = await handle.read()
        const user = events.findLastIndex(event => event.type === 'user/message')
        const completed = user >= 0 && events.slice(user + 1).some(event => event.type === 'assistant/message'
          && !event.data.interrupted && !hasToolCalls(event) && sessionText(event).trim())
        // Sources inherited by the assistant can describe several older turns. Only the current
        // turn's workstation-selected roots and evidence may establish its subject on the next turn.
        const references = completed ? dialogueInput(textBlocks(events[user].data.content)).scopedTopicReferences : []
        return {type:'sources', references:Array.isArray(references) && references.length <= 50 ? references : []}
      } finally { await handle.close() }
    }
    if (request.type === 'history') {
      if (!existing) return { type: 'history', turns: [] }
      const handle = await ctx.sessionPersistence.open(id, 'read')
      try {
        const { events } = await handle.read()
        const turns = []
        let question
        for (const event of events) {
          if (event.type === 'user/message') question = dialogueInput(textBlocks(event.data.content))
          if (event.type === 'assistant/message' && question && !event.data.interrupted && !hasToolCalls(event)) {
            const answer = sessionText(event)
            let provenance=[];try{provenance=JSON.parse(answer)._mailuoReferences??[]}catch{}
            if (answer.trim()) turns.push({ id: event.seq, question: question.question, references: [...new Map([...(question.references??[]),...provenance].map(ref=>[ref.kind+':'+ref.id,ref])).values()], ...dialogueReply(answer, question),
              ...(question.workstationAnswer && { origin: 'workstation' }) })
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
        return { type: 'history', turns: recent.reverse() }
      } finally { await handle.close() }
    }
    await ctx.plugin(LlmRuntime)
    await ctx.plugin(SessionProjectionRegistry)
    const workstation = request.type === 'workstation-answer'
    const dialogue = request.type === 'chat' || workstation
    const turnInput = dialogue ? dialogueInput(request.input) : null
    let workstationReply
    if (workstation) {
      if (typeof request.reply !== 'string' || !request.reply.trim() || !Array.isArray(turnInput.references))
        throw new Error('Expected a verified workstation result')
      request.input = JSON.stringify({question:turnInput.question, references:turnInput.references,
        scopedTopicReferences:turnInput.references, readOnly:true, workstationAnswer:true})
      workstationReply = JSON.stringify({answer:request.reply, section:null, changes:[], _mailuoReferences:turnInput.references})
    }
    await ctx.plugin(SystemPrompt, { personaPrefix: request.type === 'general'
      ? '你是脉络工作台的通用对话助手。结合当前对话，用用户使用的语言回答。平台内置真实麦克风录音、服务器或本机千问语音识别、文字纠正和语音朗读：你收到的是识别后的文字，回复由平台朗读。不要否认平台的语音能力，不要臆测用户正在用系统输入法。不能直接判断用户的麦克风、扬声器或听感，需依据实测。模型由公司网关配置，未提供真实型号时不要编造模型品牌或版本。历史回答可能有误，应按当前事实纠正。'
      : workstation || turnInput?.queryOnly ? resourceAnswerPrompt : turnInput?.readOnly
      ? followUpPrompt
      : request.type === 'chat' ? dialoguePrompt : request.system })
    await ctx.plugin(ToolRuntime)
    await ctx.plugin(NativeToolExecutor)
    if (request.type === 'chat' && !turnInput.queryOnly) registerContractTools(ctx, turnInput)
    await ctx.plugin(AgentRegistry)
    await ctx.plugin(AgentLoop, { agents: [] })
    const provider = workstation ? 'mailuo-workstation-result' : 'workstation'
    ctx.llm.registerAdapter([provider], new TauriModelAdapter(request.type, workstationReply))
    const model = { provider, model: workstation ? 'business-query' : request.model }
    const agent = existing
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
    if (request.type === 'general') return { type: 'result', text }
    if (dialogue) {
      const context = dialogueInput(request.input)
      return { type: 'turn', turn: { id: message.seq, question: context.question, ...dialogueReply(text, context),
        ...(workstation && { origin: 'workstation' }) } }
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
    if (!['extract', 'chat', 'history', 'catalog', 'general', 'workstation-answer', 'previous-sources'].includes(request.type)) throw new Error('Unexpected Harness input frame')
    send(await run(request))
  } catch {
    send({ type: 'error' })
  }
}
