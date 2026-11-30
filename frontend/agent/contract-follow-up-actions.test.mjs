import assert from 'node:assert/strict'
import test from 'node:test'
import { dialogueReply } from './contract-dialogue.mjs'

const request = { question: '呃，因为疫情，二零二二年的十月八号才验收，按照这个节奏来更新一下吧。', readOnly: true, allowActualForms: true,
  contract: { referenceOn: '2026-11-26', payments: [{ id: 'payment', label: '验收款', kind: 'PAYMENT', canEditActual: false }],
    milestones: [{ id: 'acceptance', label: '验收', kind: 'DELIVERY', state: 'DATE_NEEDED', canEditActual: true }] } }
const reply = (actions, context = request) => dialogueReply(JSON.stringify({ answer: '请核对实际验收日后确认保存。', changes: [], actions }), context)
const action = { type: 'record_actual', nodeId: 'acceptance', date: '2022-10-08' }

test('explicit acceptance fact opens a review proposal, never a persisted contract edit', () => {
  const result = reply([action])
  assert.deepEqual(result.changes, [])
  assert.deepEqual(result.actions, [{ ...action, label: '验收', evidence: request.question }])
  assert.equal(result.rejected, false)
})
test('queries, negated updates, missing capability and inaccessible nodes cannot propose forms', () => {
  for (const context of [{ ...request, question: '解释验收日期' }, { ...request, question: '不要修改，只解释2022年10月8日验收' },
    { ...request, allowActualForms: false }, { ...request, contract: { ...request.contract, milestones: [] } }]) {
    assert.deepEqual(reply([action], context).actions, [])
  }
  assert.deepEqual(reply([{ ...action, nodeId: 'payment' }, { ...action, nodeId: 'invented' }]).actions, [])
})
test('inferred, impossible or future dates are never prefilled; duplicate proposals collapse', () => {
  for (const date of ['2022-09-13', '2022-99-99', '2022-02-30', '2030-10-08']) assert.equal(reply([{ ...action, date }]).actions[0].date, null)
  assert.equal(reply([action, action]).actions.length, 1)
  const stopped = structuredClone(request); stopped.contract.milestones[0].state = 'STOPPED'
  assert.deepEqual(reply([action], stopped).actions, [])
})
test('Chinese and numeric calendar dates remain equivalent without assuming actual payments', () => {
  for (const phrase of ['2022年10月8日', '2022-10-08', '二〇二二年十月八号']) {
    assert.equal(reply([action], { ...request, question: `实际${phrase}验收，请更新` }).actions[0].date, action.date)
  }
  assert.equal(reply([{ ...action, type: 'save_actual' }]).actions.length, 0)
})
test('a request to preserve other facts does not block the explicitly requested acceptance form', () => {
  for (const suffix of ['只打开待确认表单，不要保存，也不要改其他实际记录。', '不要修改其他记录。']) {
    const result = reply([action], { ...request, question: request.question + suffix })
    assert.equal(result.actions[0].date, '2022-10-08')
    assert.deepEqual(result.changes, [])
  }
})
