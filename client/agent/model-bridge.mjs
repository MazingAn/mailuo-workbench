const text = blocks => blocks.filter(block => block.type === 'text').map(block => block.text).join('')

/** 保留 DSH 的工具调用与结果配对；按完整用户轮次裁剪模型上下文，原生日志不裁剪。 */
export function conversationMessages(options) {
  const setup = [], turns = []
  for (const message of options.messages) {
    if (message.role === 'system' || message.role === 'developer') {
      const content = text(message.content)
      if (content) setup.push({ role: message.role, content })
      continue
    }
    if (message.role === 'user') turns.push([])
    const turn = turns.at(-1)
    if (!turn) continue
    if (message.role === 'tool') turn.push({ role: 'tool', tool_call_id: message.toolCallId, content: text(message.content) })
    else if (message.role === 'assistant') {
      const calls = message.content.filter(block => block.type === 'tool-call').map(block => ({
        id: block.id, type: 'function', function: { name: block.name, arguments: block.arguments },
      }))
      const content = text(message.content)
      if (content || calls.length) turn.push({ role: 'assistant', content: content || null, ...(calls.length && { tool_calls: calls }) })
    } else if (message.role === 'user') turn.push({ role: 'user', content: text(message.content) })
  }
  const retained = []
  let bytes = 0
  for (const turn of turns.reverse()) {
    const size = Buffer.byteLength(JSON.stringify(turn))
    if (retained.length && bytes + size > 96_000) break
    bytes += size
    retained.unshift(turn)
  }
  return [...setup, ...retained.flat()]
}

export function toolChunks(reply) {
  const chunks = [], calls = reply.toolCalls ?? []
  let index = 0
  if (reply.text) chunks.push({ type: 'block-start', index, blockType: 'text' },
    { type: 'text-delta', index, text: reply.text }, { type: 'block-end', index: index++, block: { type: 'text', text: reply.text } })
  for (const call of calls) {
    const block = { type: 'tool-call', id: call.id, name: call.function.name, arguments: call.function.arguments }
    chunks.push({ type: 'block-start', index, blockType: 'tool-call' },
      { type: 'tool-call-delta', index, id: block.id, name: block.name, argumentsDelta: block.arguments },
      { type: 'block-end', index: index++, block })
  }
  chunks.push({ type: 'finish', reason: { kind: calls.length ? 'tool-calls' : 'stop' } })
  return chunks
}
