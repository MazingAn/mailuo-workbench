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

test('each of two spoken dates belongs to its own quoted fact in either order', () => {
  const contract = structuredClone(request.contract)
  contract.milestones.push({id:'delivery',label:'系统交付',kind:'DELIVERY',canEditActual:true})
  const acceptance = { ...action, date:'2023-11-25', evidence:'实际验收就是二零二三年的十一月二十五号',nodeMention:'验收' }
  const delivery = { ...action, nodeId:'delivery',date:'2023-12-01',evidence:'系统交付是二零二三年的十二月一号',nodeMention:'系统交付' }
  for (const question of [
    '项目验收的日期，实际验收就是二零二三年的十一月二十五号。你你现在登记一下，然后系统交付是二零二三年的十二月一号。',
    '请一起补录：系统交付是二零二三年的十二月一号，实际验收就是二零二三年的十一月二十五号。',
  ]) {
    const turn = {...request, contract, question}
    const result = reply([acceptance,delivery],turn)
    assert.deepEqual(result.actions.map(a=>[a.nodeId,a.date,a.evidence]),[
      ['acceptance','2023-11-25',acceptance.evidence],['delivery','2023-12-01',delivery.evidence],
    ])
    for (const wrong of [{...delivery,date:acceptance.date},{...delivery,evidence:acceptance.evidence,nodeMention:'验收'}, {...delivery,evidence:''}]) {
      assert.deepEqual(reply([acceptance,wrong],turn).actions.map(a=>a.date),[acceptance.date,null])
    }
    assert.deepEqual(result.changes,[])
    assert.ok(result.answer.includes('待确认') && result.answer.includes(acceptance.date) && result.answer.includes(delivery.date))
  }
})

test('verified date cards determine the reply even if the model says it already saved', () => {
  const turn = dialogueReply(JSON.stringify({answer:'已经保存了。',changes:[],actions:[action]}),request)
  assert.doesNotMatch(turn.answer,/已经保存/)
  assert.match(turn.answer,/待确认.*2022-10-08/)
})

test('reply cards are generated from approved projections only', () => {
  assert.deepEqual(reply([action]).cards, reply([action]).actions.map(payload => ({
    version: 1, type: 'contract.actual', slot: 'reply', payload,
  })))
  const model = { answer: '请查看履约清单', changes: [], view: 'priorities',
    cards: [{ type: 'remote.html', slot: 'tools', payload: '<div>外部组件</div>' }] }
  assert.deepEqual(dialogueReply(JSON.stringify(model), request).cards,
    [{ version: 1, type: 'contract.priorities', slot: 'reply' }])
  assert.deepEqual(dialogueReply(JSON.stringify(model), { ...request, allowActualForms: false }).cards, [])
  assert.deepEqual(dialogueReply(JSON.stringify({ ...model, view: null }), request).cards, [])
})

test('a numbered quote and unique literal label suffice when the provider omits the repeated label', () => {
  const question = '实际验收就是二零二三年的十一月二十五号。现在登记，然后系统交付是二零二三年的十二月一号。'
  const delivery = { id: 'delivery', label: '系统交付', kind: 'DELIVERY', canEditActual: true }
  const contract = { ...request.contract, milestones: [...request.contract.milestones, delivery] }
  const proposals = [{ type:'record_actual', nodeId:'acceptance', statement:1 },
    { type:'record_actual', nodeId:'delivery', statement:2 }]
  const dates = (actions, context) => reply(actions, { ...request, question, contract, ...context }).actions.map(a => a.date)
  assert.deepEqual(dates(proposals), ['2023-11-25','2023-12-01'])
  assert.deepEqual(dates(proposals.map(p => ({ ...p, statement:3-p.statement }))), [null,null])
  const ambiguous = { ...contract, milestones:[...contract.milestones,{...delivery, id:'second-delivery'}] }
  assert.deepEqual(dates(proposals,{contract:ambiguous}), ['2023-11-25',null])
})
