import assert from 'node:assert/strict'
import test from 'node:test'
import { spawn, spawnSync } from 'node:child_process'
import { mkdtemp } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { createInterface } from 'node:readline'
import { fileURLToPath } from 'node:url'

// 实际 DSH 源码、AgentLoop、ToolRuntime、JSONL 存储；供应商边界使用确定性测试回包。
test('native DSH loops through local tools, resumes memory and never submits business data', { timeout: 60_000 }, async t => {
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
    const pending = {turnId:'pending-10',capability:'employee.identity',question:'请选择要核对的员工编号。',
      choices:[{value:'19',label:'王臣'},{value:'10',label:'王臣'}]}
    const turn = {id:pending.turnId,prompt:'你知道王晨是谁吗',response:'请核对工作通讯录的候选。',awaitingCapability:'employee.identity'}
    await t.test('published business turns retain their authorized answer and expose only the matching native question', async () => {
      send({type:'project-published',turn,pending})
      assert.deepEqual(await receive(), {type:'published-projection',projection:{turnId:turn.id,origin:'workstation',
        answer:turn.response,question:{id:turn.id,question:'请选择要核对的员工编号。',multiSelect:false,
          options:[{label:'19',description:'王臣'},{label:'10',description:'王臣'}]}}})
      const other = {id:'directory-count',response:'当前在职员工有 19 人。'}
      send({type:'project-published',turn:other,pending})
      assert.deepEqual(await receive(), {type:'published-projection',projection:{turnId:other.id,
        origin:'workstation',answer:other.response,question:null}})
    })
    await t.test('the DSH user-questions service admits one offered value or defers the input', async () => {
      for (const prompt of ['10',' 10 ']) {
        send({type:'preprocess-pending',pending,prompt})
        assert.deepEqual(await receive(), {type:'pending-decision',selection:{turnId:turn.id,value:'10'}})
      }
      for (const prompt of ['查的是员工编号是的王晨','王臣','20','不是10，是19','算了','10号合同多少钱']) {
        send({type:'preprocess-pending',pending,prompt})
        assert.deepEqual(await receive(), {type:'pending-decision',selection:null})
      }
      send({type:'preprocess-pending',pending:null,prompt:'10'})
      assert.deepEqual(await receive(), {type:'pending-decision',selection:null})
      send({type:'preprocess-pending',pending:{...pending,choices:[pending.choices[1],pending.choices[1]]},prompt:'10'})
      assert.deepEqual(await receive(), {type:'pending-decision',selection:null})
    })
    await t.test('an open question delegates free text to DSH, preserving scope and requiring an explicit valid selection', async () => {
      for (const [input,raw,action] of [
        ['我还是说刚才那个人','{"action":"CLARIFY"}','CLARIFY'],
        ['10','{"action":"SELECT","value":"10"}','SELECT'],
        ['我选员工编号是10','{"action":"SELECT","value":"10"}','SELECT'],
        ['请核对这个人','{"action":"SELECT","value":"10"}','CLARIFY'],
        ['换个话题查项目','{"action":"NEW"}','NEW'],
      ]) {
        send({...base,type:'interpret-pending',input,pending})
        const call = await receive()
        assert.equal(call.type,'conversation-model')
        assert.deepEqual(call.tools,[])
        assert.doesNotMatch(call.messages[1].content,/王臣|19/)
        send({type:'model-result',text:raw})
        const result=await receive()
        assert.equal(result.type,'pending-interpretation')
        assert.equal(result.decision.action,action)
        assert.equal(result.decision.turnId,pending.turnId)
      }
    })
    await t.test('the intent agent forwards only the granted model messages and commits its proposal', async () => {
      const system = '请从已授权能力中选择一项，返回 JSON。'
      const input = '{"question":"有待确认的事项吗","capabilities":["tasks.mine"]}'
      send({ ...base, type:'intent', system, input })
      const call = await receive()
      assert.equal(call.type, 'conversation-model')
      assert.deepEqual(call.tools, [])
      assert.deepEqual(call.messages.map(m=>[m.role,m.content.trim()]), [['system',system],['user',input]])
      const text = '{"capability":"tasks.mine"}'
      send({type:'model-result',text})
      assert.deepEqual(await receive(),{type:'result',text})
    })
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
    const transcript = [{ prompt: '我们把这次复盘叫松果。', response: '我记下了松果。' },
      { prompt: '谁整理？', response: '本次演练由小林整理。' }]
    await t.test('reopening restores the complete authorized display session in order, with stable identities', async () => {
      const createdAt='2026-11-28T01:02:03Z'
      const history=transcript.map((row,i)=>({...row,id:'row-'+i,createdAt}))
      for(let open=0;open<2;open++){
        send({...base,type:'restore-conversation',history})
        for(const row of history){
          const restored=await receive()
          assert.equal(restored.id,row.id)
          assert.deepEqual(restored.events.map(e=>e.type),['turn/start','step/start','user/message','assistant/message','step/end','turn/end'])
          const user=restored.events[2].data,assistant=restored.events[3].data.message
          assert.deepEqual([user.id,user.content[0].text,assistant.id,assistant.content[0].text],
            [row.id+':user',row.prompt,row.id+':assistant',row.response])
          assert.ok(restored.events.every(event=>event.time===Date.parse(createdAt)))
        }
        assert.deepEqual(await receive(),{type:'session-restored',session:base.session,count:2})
      }
    })
    send({ ...base, session: 'ordinary-A', type: 'general', history: transcript, input: '名字呢？' })
    const projected = await receive()
    assert.equal(projected.type, 'conversation-model')
    assert.deepEqual(projected.tools, [])
    assert.deepEqual(projected.messages.filter(m => !['system', 'developer'].includes(m.role)), [
      ...transcript.flatMap(({ prompt, response }) => [{ role: 'user', content: prompt }, { role: 'assistant', content: response }]),
      { role: 'user', content: '名字呢？' }])
    send({ type: 'model-result', text: '松果。' })
    assert.deepEqual(await receive(), { type: 'result', text: '松果。' })
    // Different chat, or a retry after the authorized server snapshot changes.
    for (const session of ['ordinary-B', 'ordinary-A']) {
      send({ ...base, session, type: 'general', history: [], input: '新问题' })
      const fresh = await receive()
      assert.equal(fresh.type, 'conversation-model')
      assert.deepEqual(fresh.messages.filter(m => m.role !== 'system' && m.role !== 'developer'), [{ role: 'user', content: '新问题' }])
      send({ type: 'model-result', text: '新的答复。' })
      assert.equal((await receive()).type, 'result')
    }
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
    const staff = { ...base, session: 'employee-confirmation-contract' }
    const ordered = ['p/王晨#proof','p/19#proof','p/10#proof'].map(id => ({kind:'WORKPLACE_DIRECTORY',id}))
    const employeeContinuation = {references:ordered, signature:'a'.repeat(64), turnId:'contract-pending-turn'}
    const pendingInput = {turnId:employeeContinuation.turnId,capability:'employee.identity',
      choices:[{value:'19',label:'王沉'},{value:'10',label:'王臣'}],requestedSubject:'王晨'}
    const displayed = [...ordered].reverse()
    for (const question of ['你知道王晨是谁吗', '查的是员工编号是的王晨']) {
      send({...staff,type:'workstation-answer',input:JSON.stringify({question,references:displayed,employeeContinuation,pendingInput}),
        reply:'请核对所列员工编号。'})
      const committed = (await receive()).turn
      assert.equal(committed.origin, 'workstation')
      assert.deepEqual(committed.pendingQuestion.options, [{label:'19',description:'王沉'},{label:'10',description:'王臣'}])
      send({...staff,type:'history'})
      const reopened = await receive()
      assert.deepEqual(reopened.employeeContinuation,employeeContinuation)
      assert.equal(reopened.turns.at(-1).pendingQuestion,undefined,'历史需工作站复验后才显示员工选项')
      send({...staff,type:'previous-sources'})
      assert.deepEqual(await receive(),{type:'sources',references:displayed,employeeContinuation},
        '回执始终使用服务端签发的候选顺序')
    }
    const contextReceipt = {references:[ordered[2]],signature:'b'.repeat(64),turnId:'confirmed-person'}
    send({...staff,type:'workstation-answer',input:JSON.stringify({question:'10',references:[ordered[2]],contextReceipt}),
      reply:'已核对员工编号 10。'})
    assert.equal((await receive()).turn.origin,'workstation')
    send({...staff,type:'previous-sources'})
    assert.deepEqual(await receive(),{type:'sources',references:[ordered[2]],contextReceipt},'确认后对象回执与待选项分开')
    send({...staff,type:'chat',actor:{employeeId:'E17',displayName:'顾玲'},input:JSON.stringify({question:'谢谢',readOnly:true,queryOnly:true})})
    const acknowledged = await receive()
    assert.match(acknowledged.messages[0].content,/顾玲/)
    assert.doesNotMatch(JSON.stringify(acknowledged.messages),new RegExp(contextReceipt.signature))
    send({type:'model-result',text:JSON.stringify({answer:'不客气。',changes:[]})})
    assert.equal((await receive()).turn.answer,'不客气。')
    send({...staff,type:'previous-sources'})
    assert.deepEqual(await receive(),{type:'sources',references:[],contextReceipt},'寒暄不把发言人当成上次查询对象')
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
