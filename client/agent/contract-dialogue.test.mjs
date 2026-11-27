import assert from 'node:assert/strict'
import test from 'node:test'
import { contractBatchReply, dialogueReply } from './contract-dialogue.mjs'

const input = { contract: {
  signedOn: '2021-06-08', referenceOn: '2026-11-24',
  payments: [{ row: 1, text: '验收款', due: '验收后15天' }, { row: 2, text: '质保金', due: '验收后1年', source: '第5页' }],
  milestones: [{ row: 1, text: '质保期', due: '验收后6年' }],
} }
const edit = { group: 'payments', row: 2, field: 'due', value: '验收合格后6年' }
const response = changes => JSON.stringify({ answer: '请核对付款期限。', section: 'payments', changes })

test('fenced replies attach the correct original payment row to a proposed edit', () => {
  const result = dialogueReply('```json\n' + response([edit]) + '\n```', input)
  assert.deepEqual(result, {
    answer: '请核对付款期限。', section: 'payments', rejected: false,
    changes: [{ group: 'payments', row: 2, field: 'due', label: '质保金', originalDue: '验收后1年',
      originalSource: '第5页', before: '验收后1年', after: '验收合格后6年' }],
  })
})

test('invalid or duplicate edits are rejected as a group', () => {
  for (const invalid of [{ ...edit, row: 3 }, edit, { field: 'register', value: 'true' },
    { field: 'signedOn', value: '2026-02-30' }, { field: 'signedOn', value: '2026-12-01' }]) {
    const result = dialogueReply(response([edit, invalid]), input)
    assert.equal(result.rejected, true)
    assert.deepEqual(result.changes, [])
  }
})

test('answers with no change and historic plain replies stay readable', () => {
  assert.deepEqual(dialogueReply(response([]), input).changes, [])
  assert.equal(dialogueReply('原件约定验收后一年。', input).answer, '原件约定验收后一年。')
  assert.equal(contractBatchReply('```json\n{"content":{"payments":[]}}\n```'), '{"content":{"payments":[]}}')
})
