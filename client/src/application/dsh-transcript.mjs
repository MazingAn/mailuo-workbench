import { ConversationNodeAssembler } from '@deepseek-ai/dsh-client-ui-conversation/src/client/conversation/assembler.ts'
import { messageDefinition } from '@deepseek-ai/dsh-client-ui-chat/src/client/conversation-nodes/message.ts'
import { assistantDefinition } from '@deepseek-ai/dsh-client-ui-chat/src/client/conversation-nodes/assistant.ts'
import { chatViewDefinition } from '@deepseek-ai/dsh-client-ui-chat/src/client/conversation-nodes/chat-snapshot-builder.ts'

const definitions = { entries: () => [messageDefinition, assistantDefinition], fallbackEntry: () => undefined }
const views = { entries: () => [chatViewDefinition] }
const blocks = text => [{type: 'text', text}]

// The workstation supplies already authorized turns. Only display messages enter this
// view. Attachments, mutation receipts and source permissions remain in their owning APIs.
function chatWindow() {
  const assembler = new ConversationNodeAssembler(definitions, views)
  assembler.activateTarget('chat')
  let sequence = 0
  function append(type, data, surfaceOp, transient = false) {
    const event = { seq: ++sequence, time: sequence, type, data, surfaceOp }
    assembler.append({type: transient ? 'transient' : 'event', event})
  }
  function start(turn, prompt) {
    append('turn/start', {turn})
    append('step/start', {turn, step: 1})
    if (prompt !== undefined) append('user/message', {
      id: String(turn), turn, step: 1, source: {kind: 'user'}, content: blocks(prompt),
    }, 'append')
  }
  function settle(turn, answer) {
    append('assistant/message', {turn, step: 1, message: {id: String(turn), content: blocks(answer)}}, 'append')
    append('step/end', {turn, step: 1})
    append('turn/end', {turn})
  }
  function rows() {
    assembler.flush()
    const chat = assembler.snapshot('chat')
    return chat.order.map(key => chat.nodes.get(key))
  }
  function replay(events) {
    assembler.replaceWindow(events.map(event => ({type: 'event', event})), false)
  }
  return {append, start, settle, rows, replay}
}

function assistantText(node) {
  return node?.data.blocks.filter(block => block.kind === 'text').map(block => block.text).join('') ?? ''
}

export function projectTranscript(turns, promptOf, answerOf, eventsOf) {
  return turns.map((source, index) => {
    const session = chatWindow()
    const events = eventsOf?.(source)
    if (events) session.replay(events)
    else {
      session.start(index + 1, promptOf(source))
      session.settle(index + 1, answerOf(source))
    }
    const nodes = session.rows()
    const user = nodes.find(node => node.kind === 'user')
    return {
      source,
      prompt: user?.data.content.filter(block => block.type === 'text').map(block => block.text).join('') ?? '',
      answer: assistantText(nodes.find(node => node.kind === 'assistant-step')),
    }
  })
}

export function createReplyProjection() {
  const session = chatWindow()
  session.start(1)
  const current = () => assistantText(session.rows().find(node => node.kind === 'assistant-step'))
  return {
    delta(text) {
      session.append('assistant/live-chunk', {turn: 1, step: 1, attemptId: 'reply', chunk: {type: 'text-delta', index: 0, text}}, undefined, true)
      return current()
    },
    complete(text) {
      session.settle(1, text)
      return current()
    },
  }
}
