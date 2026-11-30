import assert from 'node:assert/strict'
import test from 'node:test'
import { conversationMessages, toolChunks } from './model-bridge.mjs'

test('native tool calls and results retain matching ids and complete current turn', () => {
  const options = { messages: [
    { role: 'user', content: [{ type: 'text', text: '修改付款期限' }] },
    { role: 'assistant', content: [{ type: 'tool-call', id: 'call-1', name: 'contract_read_context', arguments: '{"section":"payments"}' }] },
    { role: 'tool', toolCallId: 'call-1', content: [{ type: 'text', text: '{"payments":[]}' }] },
  ] }
  const messages = conversationMessages(options)
  assert.equal(messages[1].tool_calls[0].id, messages[2].tool_call_id)
  assert.equal(messages[2].content, '{"payments":[]}')
  const chunks = toolChunks({ text: '', toolCalls: messages[1].tool_calls })
  assert.equal(chunks.at(-1).reason.kind, 'tool-calls')
  assert.equal(chunks.find(chunk => chunk.type === 'block-end').block.name, 'contract_read_context')
})
test('context trimming drops whole older turns without orphan tool results', () => {
  const messages = [{ role: 'user', content: [{ type: 'text', text: '旧'.repeat(40_000) }] },
    { role: 'assistant', content: [{ type: 'text', text: '旧答复' }] },
    { role: 'user', content: [{ type: 'text', text: '当前问题' }] }]
  assert.deepEqual(conversationMessages({ messages }), [{ role: 'user', content: '当前问题' }])
})
