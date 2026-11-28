import assert from 'node:assert/strict'
import test from 'node:test'
import { spawn, spawnSync } from 'node:child_process'
import { mkdtemp } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { createInterface } from 'node:readline'
import { fileURLToPath } from 'node:url'

// 实际 DSH 源码、AgentLoop、ToolRuntime、JSONL 存储；供应商边界使用确定性测试回包。
test('native DSH loops through local tools, resumes memory and never submits business data', { timeout: 60_000 }, async () => {
  const root = await mkdtemp(join(tmpdir(), 'mailuo-dsh-native-'))
  const bundle = join(root, 'contract-intake-harness.mjs')
  const build = spawnSync(process.execPath, [fileURLToPath(new URL('./build-contract-intake.mjs', import.meta.url)), bundle], { encoding: 'utf8', windowsHide: true, timeout: 30_000 })
  assert.equal(build.status, 0, build.stderr)
  const child = spawn(process.execPath, [bundle], { stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true })
  let errors = ''
  child.stderr.on('data', chunk => { errors += chunk })
  const lines = createInterface({ input: child.stdout })[Symbol.asyncIterator]()
  const send = data => child.stdin.write(JSON.stringify(data) + '\n')
  const receive = async () => {
    let timer
    try {
      const row = await Promise.race([lines.next(), new Promise((_, reject) => { timer = setTimeout(() => reject(Error('DSH frame timeout: ' + errors)), 15_000) })])
      assert.equal(row.done, false, errors)
      return JSON.parse(row.value)
    } finally { clearTimeout(timer) }
  }
  const contract = { referenceOn: '2026-11-24', signedOn: '2021-06-08', amount:'123456.78',currency:'CNY',summary:'研发虚拟演练与评估系统',technicalExcerpt:'系统开发与验收',payments: [{ row: 1, text: '质保金', due: '验收后1年', source: '第5页' }] }
  const base = { root: join(root, 'memory'), session: 'native-contract-conversation', model: 'isolated-model' }
  const proposal = { answer: '已准备修改，等你核对。', section: 'payments', changes: [{ group: 'payments', row: 1, field: 'due', value: '验收后6年' }] }
  const toolReply = (id, name, args) => ({ type: 'model-result', text: '先核对本轮草稿。', toolCalls: [{ id, type: 'function', function: { name, arguments: JSON.stringify(args) } }] })
  try {
    send({ ...base, session: 'general-chat', type: 'general', input: '请解释什么是复利' })
    const general = await receive()
    assert.equal(general.type, 'conversation-model')
    assert.deepEqual(general.tools, [])
    assert.equal(general.messages.at(-1).content, '请解释什么是复利')
    assert.ok(general.messages.slice(0, -1).every(message => ['system', 'developer'].includes(message.role)))
    assert.doesNotMatch(JSON.stringify(general.messages), /contract_read_context|合同录入草稿/)
    const generalText = '**复利**是把利息计入下期本金。'
    send({ type: 'model-result', text: generalText })
    assert.deepEqual(await receive(), { type: 'result', text: generalText })
    send({ ...base, type: 'chat', input: JSON.stringify({ question: '质保金改为验收后6年', contract }) })
    const first = await receive()
    assert.equal(first.type, 'conversation-model')
    assert.deepEqual(first.tools.map(tool => tool.name).sort(), ['contract_read_context', 'contract_validate_changes'])
    send(toolReply('call-1', 'contract_read_context', { section: 'payments' }))
    const second = await receive()
    assert.equal(second.type, 'conversation-model', JSON.stringify(second) + errors)
    assert.equal(second.messages.at(-1).role, 'tool')
    assert.match(second.messages.at(-1).content, /2026-11-24/)
    send(toolReply('call-2', 'contract_validate_changes', { proposal: JSON.stringify(proposal) }))
    const third = await receive()
    assert.equal(third.type, 'conversation-model', JSON.stringify(third) + errors)
    assert.equal(JSON.parse(third.messages.at(-1).content).changes[0].before, '验收后1年')
    send({ type: 'model-result', text: JSON.stringify(proposal) })
    const result = await receive()
    assert.equal(result.type, 'turn', JSON.stringify(result) + errors)
    assert.equal(result.turn.changes[0].after, '验收后6年')
    send({ ...base, type: 'history' })
    const history = await receive()
    assert.equal(history.turns.length, 1, '工具过程不应被误认为完成的用户答复')
    assert.equal(history.turns[0].answer, proposal.answer)
    send({ ...base, type: 'chat', input: JSON.stringify({ question: '继续解释原约定', contract }) })
    const resumed = await receive()
    assert.match(JSON.stringify(resumed.messages), /质保金改为验收后6年/)
    assert.equal(resumed.messages.at(-1).role, 'user')
    send({ type: 'model-result', text: JSON.stringify({ answer: '原约定为验收后1年。', section: null, changes: [] }) })
    assert.equal((await receive()).type, 'turn')
    send({ ...base, type: 'history' })
    assert.equal((await receive()).turns.length, 2)
    const sources = [{kind:'WORKPLACE_DIRECTORY',id:'count#test'}]
    send({ ...base, type:'workstation-answer', input:JSON.stringify({question:'公司有多少员工？', references:sources}),
      reply:'当前在职员工共 12 人。' })
    const direct = await receive()
    assert.equal(direct.type, 'turn', '工作站答复应直接持久化，无供应商请求')
    assert.equal(direct.turn.origin, 'workstation')
    assert.equal(direct.turn.answer, '当前在职员工共 12 人。')
    send({ ...base, type:'history' })
    const saved = await receive()
    assert.equal(saved.turns.length, 3)
    assert.deepEqual(saved.turns.at(-1).references, sources)
    assert.equal(saved.turns.at(-1).origin, 'workstation')
    send({ ...base, type:'previous-sources' })
    assert.deepEqual(await receive(), {type:'sources',references:sources}, '追问只发上轮的工作站来源')
    const roster = [{kind:'WORKPLACE_DIRECTORY',id:'roster#test'}]
    send({ ...base,type:'workstation-answer',input:JSON.stringify({question:'分别是谁？',references:roster}),
      reply:'本轮授权名单包含甲和乙。' })
    assert.equal((await receive()).turn.answer,'本轮授权名单包含甲和乙。')
    send({ ...base, type:'previous-sources' })
    assert.deepEqual(await receive(), {type:'sources',references:roster})
    send({ ...base, type:'chat', input:JSON.stringify({question:'翻译“将质保金改为六年”',readOnly:true,queryOnly:true}) })
    const translated = await receive()
    assert.equal(translated.type,'conversation-model')
    assert.deepEqual(translated.tools,[])
    assert.doesNotMatch(JSON.stringify(translated.messages), /当前在职员工共 12 人|本轮授权名单包含甲和乙/)
    send({ type:'model-result',text:JSON.stringify(proposal) })
    const readonly = await receive()
    assert.deepEqual(readonly.turn.changes,[])
    assert.deepEqual(readonly.turn.actions,[])
    send({ ...base, type:'previous-sources' })
    assert.deepEqual(await receive(), {type:'sources',references:[]}, '翻译后不从历史回复继承名单主题')
    // The recovery catalog includes real dialogue sessions, never extraction jobs or general chat.
    const recoveryId = '00000000-0000-0000-0000-000000000123'
    send({ ...base, session: recoveryId + '-conversation', type: 'chat', input: JSON.stringify({ question: '历史会话索引检查', contract }) })
    assert.equal((await receive()).type, 'conversation-model')
    send({ type: 'model-result', text: JSON.stringify({ answer: '可恢复历史', section: null, changes: [] }) })
    assert.equal((await receive()).type, 'turn')
    send({ root: base.root, type: 'catalog' })
    const catalog = await receive()
    assert.equal(catalog.type, 'catalog')
    assert.deepEqual(catalog.sessions.map(item => [item.id, item.kind]), [[recoveryId, 'CONTRACT_DRAFT']])
    assert.ok(Number.isFinite(Date.parse(catalog.sessions[0].observedAt)))
    send({ ...base, session: 'read-only-follow-up', type: 'chat', input: JSON.stringify({ question: '解释付款节点', contract, readOnly: true }) })
    assert.deepEqual((await receive()).tools.map(tool => tool.name), ['contract_read_context'])
    send({ type: 'model-result', text: JSON.stringify(proposal) })
    const readOnlyTurn = await receive()
    assert.equal(readOnlyTurn.type, 'turn')
    assert.deepEqual(readOnlyTurn.turn.changes, [])
    assert.equal(readOnlyTurn.turn.rejected, true, '履约说明不能修改已登记合同')
    const followUpInput = { question: '因为疫情，二零二二年的十月八号才验收，请更新。', readOnly: true, allowActualForms: true,
      contract: { ...contract, milestones: [{ id: 'acceptance', label: '验收', text: '验收', kind: 'DELIVERY', state: 'DATE_NEEDED', canEditActual: true }] } }
    send({ ...base, session: 'read-only-follow-up', type: 'chat', input: JSON.stringify(followUpInput) })
    const formRequest = await receive()
    assert.deepEqual(formRequest.tools.map(tool => tool.name), ['contract_read_context'])
    assert.match(JSON.stringify(formRequest.messages), /record_actual/)
    assert.match(JSON.stringify(formRequest.messages), /本轮有值时不要沿用历史/)
    assert.match(JSON.stringify(formRequest.messages), /123456.78/)
    send(toolReply('follow-up-identity','contract_read_context',{section:'identity'}))
    const withIdentity=await receive()
    assert.match(JSON.stringify(withIdentity.messages),/研发虚拟演练与评估系统/)
    assert.match(JSON.stringify(withIdentity.messages),/123456.78/)
    send({ type: 'model-result', text: JSON.stringify({ answer: '请在表单核对后确认保存。', changes: [], actions: [{ type: 'record_actual', nodeId: 'acceptance', date: '2022-10-08' }] }) })
    const formTurn = await receive()
    assert.deepEqual(formTurn.turn.changes, [])
    assert.equal(formTurn.turn.actions[0].date, '2022-10-08')
    send({ ...base, session: 'read-only-follow-up', type: 'history' })
    const formHistory = await receive()
    assert.deepEqual(formHistory.turns.at(-1).actions, formTurn.turn.actions, '恢复历史仍保留可重新核对的表单入口')
    send({ ...base, session: 'bounded-local-task', type: 'chat', input: JSON.stringify({ question: '反复核对付款', contract }) })
    for (let step = 0; step < 6; step++) {
      assert.equal((await receive()).type, 'conversation-model')
      send(toolReply(`bounded-${step}`, 'contract_read_context', { section: 'payments' }))
    }
    assert.equal((await receive()).type, 'error', '重复调用须结束，不能无限执行或自动提交')
  } finally { child.stdin.end(); child.kill(); }
})
