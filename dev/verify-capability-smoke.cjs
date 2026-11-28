'use strict'

// Usage: node dev/verify-capability-smoke.cjs <candidate.jar> <candidate.exe> <jar-sha256> <exe-sha256>
// Uses the existing ephemeral database harness and an independent loopback llama.cpp process.
const assert = require('node:assert/strict')
const { randomBytes, randomUUID, createHash } = require('node:crypto')
const path = require('node:path')
const os = require('node:os')
const fs = require('node:fs')
const { setTimeout: delay } = require('node:timers/promises')
const { withIsolatedWorkbench } = require('./verify-sop.cjs')
const root = path.dirname(__dirname)
const { withLocalModel } = require(path.join(root, 'acceptance/product-report/2026-11-28/agent-usability/saved-actions/local-model.cjs'))
const { native } = require(path.join(root, 'client/design-review/2026-11-25/checks/projects-live.cjs'))
const [jar, exe, expectedJar, expectedExe] = process.argv.slice(2)
const customerRead=process.argv.includes('--customer-read')
const leafIsolation=process.argv.includes('--leaf-isolation')
const stepBindings=process.argv.includes('--step-bindings')
const replay=leafIsolation || stepBindings || process.argv.includes('--replay-selectors')
const checkSelector=customerRead || replay || process.argv.includes('--contract-selection')
const digest = data => createHash('sha256').update(data).digest('hex')
const folder = path.join(root, 'acceptance/普通对话/2026-11-28/注册能力隔离冒烟',new Date().toISOString().replace(/[-:.]/g, ''))
const logfile = path.join(os.tmpdir(), 'mailuo-cap-smoke-' + randomUUID() + '.log')
const result = { passed:false, modelCalls:[], turns:[], logs:[], screenshots:[] }
const prompts = {
  direct: '看看我的待办',
  contract: checkSelector ? '从公司的合同簿里挑签字时间最靠后的那一笔，单面上约定的总价也一道带上。' : '公司最近签订的合同是哪份？',
  mixed: checkSelector ? '烟浦声学样件社签字时间最靠后的合同，约定的总价给个数；再把这份合同关联到项目。' : '列出我的待办；再把这份合同关联到项目。'
}
const fact = {
  dept: 'qa-smoke-office', customer: stepBindings ? '陈桐' : '烟浦声学样件社', contract: '烟浦消声夹具联测合同',
  number:'SMOKE-A17', mine:'复核青石夹具刻度', decoy:'复核杏色线缆批次'
}
const brokenLeaf='按签字日期挑一笔合同；'
const independentRead=brokenLeaf+'也列出我的待办。'
const boundRequest='核实员工陈桐的身份；再查同名客户最后签署的合同及其价款；请给这份合同关联项目。'
const button = (page, name) => page.getByRole('button', { name, exact:true })
const card = page => page.locator('section[aria-label="合同关联项目"]')
function save() { fs.writeFileSync(path.join(folder,'核对.json'), JSON.stringify(result,null,2)+'\n') }
function readLogs() {
  if (!fs.existsSync(logfile)) return
  result.logs = fs.readFileSync(logfile,'utf8').split(/\r?\n/).flatMap(line => {
    const m = / (MAILUO_INTENT_MODEL|MAILUO_WORK_ITEM) (\{.*\})\s*$/.exec(line)
    return m ? [{type:m[1], ...JSON.parse(m[2])}] : []
  })
}
// Only a protocol control. The fixture proposes the literal arguments; all amounts, records and card IDs must come from Java.
async function withPlanReplay(run,calls) {
  const server=require('node:http').createServer(async(req,res)=>{
    try {
      const body=[]; for await (const chunk of req) body.push(chunk)
      const request=JSON.parse(Buffer.concat(body))
      const {prompt}=JSON.parse(request.messages.at(-1).content)
      const expected=stepBindings ? [boundRequest] : leafIsolation ? [independentRead,brokenLeaf] : [prompts.contract,prompts.mixed]
      if (!expected.includes(prompt)) throw Error('非本对照的输入')
      const customer=prompt===prompts.mixed
      const selection={capability:'contract.latest_signed',scope:customer ? 'CUSTOMER':'COMPANY',
        subject:customer ? fact.customer : '',projection:['PRICE'],conditions:[]}
      const invalid={capability:'contract.latest_signed',scope:'CUSTOMER',subject:'未提供的客户',projection:[],conditions:[]}
      const bound={steps:[{endPart:1,capability:'employee.identity',subject:fact.customer},
        {endPart:2,capability:'contract.latest_signed',scope:'CUSTOMER',subjectFrom:1,projection:['PRICE'],conditions:[]},
        {endPart:3,capability:'action.contract_project',scope:'PREVIOUS',sourceStep:2,projection:[],conditions:[]}]}
      const plan=stepBindings ? bound : leafIsolation ? prompt===independentRead ? {steps:[{endPart:1,...invalid},{endPart:2,capability:'task.my_open',subject:''}]} : invalid
        : customer ? {steps:[{endPart:2,...selection},{endPart:3,capability:'action.contract_project',subject:''}]} : selection
      const content=JSON.stringify(plan)
      calls.push({provider:'controlled-semantic-proposal',plan})
      res.writeHead(200,{'content-type':'application/json'})
      res.end(JSON.stringify({model:request.model,choices:[{message:{role:'assistant',content},finish_reason:'stop'}]}))
    } catch(error) {res.writeHead(400);res.end(error.message)}
  })
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve))
  try {await run('http://127.0.0.1:'+server.address().port+'/v1','controlled-semantic-proposal')}
  finally {server.closeAllConnections();await new Promise(resolve=>server.close(resolve))}
}
async function seed(wb,base) {
  const admin = await wb.login(wb.admin)
  const post = async (route,data,token=admin,method='POST') => {
    const payload = await (await wb.request(route,{data,token,method})).text()
    return payload ? JSON.parse(payload) : null
  }
  await post('/admin/organizations',{id:fact.dept,displayName:'夹具联测组'})
  const position='qa-smoke-representative'
  await post('/admin/positions',{id:position,organizationId:fact.dept,displayName:'经办岗'})
  await post('/admin/crm/positions/'+position,{version:0,capabilities:['CUSTOMER_MAINTAINER']},admin,'PUT')
  await post('/admin/access/roles',{id:'qa-smoke-business',name:'联测业务',version:0,enabled:true,permissions:[
    'customers.company.read','contracts.manage','contracts.original.read','contracts.finance.read','projects.read','projects.manage'
  ]})
  const users = []
  for (const [i,title] of [fact.mine,fact.decoy].entries()) {
    const username='smoke-worker-'+i, password=randomBytes(24).toString('hex')
    await post('/admin/accounts',{username,password,personId:username,displayName:['陈桐','沈岑'][i],profile:{homeOrganizationId:fact.dept}})
    await post('/admin/appointments',{personId:username,positionId:position,effectiveFrom:'2020-01-01T00:00:00Z'})
    if (i===0) {
      await post('/admin/access/grants',{personId:username,roleId:'qa-smoke-business',scope:'DEPARTMENT',organizationIds:[fact.dept]})
      await post('/admin/content-labels?subjectType=PERSON&subjectId='+username,{version:0,labels:['FINANCE','TECHNICAL']},admin,'PUT')
    }
    const token = await wb.login({username,password})
    await post('/tasks/create',{id:'qa-smoke-task-'+i,title,ownerId:username,organizationId:fact.dept},token)
    users.push({username,password,token})
  }
  const user=users[0], t=user.token
  await post('/admin/models/save',{id:'local-smoke',name:'隔离本地推理',model:'qa-contract',baseUrl:base,apiKey:'isolated-loopback',enabled:true,
    version:0,inputPrice:0,outputPrice:0,currency:'CNY',maxOutput:2048})
  await post('/admin/models/default',{routeId:'local-smoke'},admin,'PUT')
  await post('/admin/models/allowances',{personId:user.username,routeId:'local-smoke',dailyLimit:200000,enabled:true})
  await post('/crm/customers',{id:'qa-smoke-customer',name:fact.customer,type:'COMPANY',enabled:true,organizationId:fact.dept,version:0},t)
  const draft=await post('/contracts/intake/working-drafts',{},t)
  const contract=await post('/contracts/intake/working-drafts/'+draft.id+'/register',{version:draft.version,number:fact.number,noNumber:false,
    title:fact.contract,customerId:'qa-smoke-customer',partyA:fact.customer,partyB:'夹具测试社',ourSide:'B',
    content:{summary:'消声夹具校准',amount:'18450.00',currency:'CNY',amountSource:'第二条'},
    lifecycle:{signedOn:'2026-02-17',status:'PENDING'}},t)
  if (checkSelector) {
    const customerId='qa-smoke-second-customer', company='冰岑标准件社'
    await post('/crm/customers',{id:customerId,name:company,type:'COMPANY',enabled:true,organizationId:fact.dept,version:0},t)
    const another=await post('/contracts/intake/working-drafts',{},t)
    const later=await post('/contracts/intake/working-drafts/'+another.id+'/register',{version:another.version,number:'SMOKE-B29',
      noNumber:false,title:'冰岑双轴工装合同',customerId,partyA:company,partyB:'夹具测试社',ourSide:'B',
      content:{summary:'工装复核',amount:'29971.00',currency:'CNY',amountSource:'第一条'},
      lifecycle:{signedOn:'2026-06-05',status:'PENDING'}},t)
    result.companyOracle={id:later.id,title:'冰岑双轴工装合同',amount:'29971',date:'2026-06-05'}
    result.customerOracle={id:contract.id,title:fact.contract,amount:'18450',date:'2026-02-17'}
  }
  const read=(route,token=t)=>wb.request(route,{token}).then(r=>r.json())
  result.oracle={ownerTasks:(await read('/me/tasks')).active.map(row=>row.title),
    otherTasks:(await read('/me/tasks',users[1].token)).active.map(row=>row.title),contractId:contract.id,contractTitle:fact.contract}
  assert.deepEqual(result.oracle.ownerTasks,[fact.mine]); assert.deepEqual(result.oracle.otherTasks,[fact.decoy])
  return { user,read,contract }
}
async function login(page,user) {
  await page.setViewportSize({width:1440,height:940})
  await page.locator('#username').fill(user.username); await page.locator('#password').fill(user.password)
  await button(page,'登录').click(); await page.locator('#workspace-navigation').waitFor()
  assert.equal(new URL(page.url()).hostname,'tauri.localhost')
  await page.getByRole('link',{name:'对话',exact:true}).click()
  await button(page,'朗读方式').click()
  const audio=page.getByRole('menuitem',{name:/随回复朗读/})
  if ((await audio.innerText()).includes('✓')) await audio.click(); else await page.keyboard.press('Escape')
}
async function shot(page,name) {
  await page.screenshot({path:path.join(folder,name+'.png'),animations:'disabled',scale:'css'})
  result.screenshots.push(name+'.png'); save()
}
async function send(page,f,prompt) {
  const field=page.getByRole('textbox',{name:'普通消息',exact:true})
  await field.fill(prompt); await button(page,'发送').click()
  await page.waitForURL(/#\/chat\/[a-f\d-]{36}$/)
  const chatId=page.url().split('/').at(-1)
  const deadline=Date.now()+75000
  do {
    const current=await f.read('/agent/conversations/'+chatId)
    const turn=current.turns.findLast(row=>row.prompt===prompt)
    if (turn) {
      await page.locator('.general-history .agent-message-user').filter({hasText:prompt}).last().waitFor()
      result.turns.push({chatId,title:current.title,turn})
      readLogs(); save()
      return turn
    }
    const err=page.locator('.general-error:visible')
    if (await err.count()) throw Error(await err.first().innerText())
    await delay(250)
  } while (Date.now()<deadline)
  throw Error('未读到本次用户消息的持久化答复')
}
function databaseState(wb) {
  return JSON.parse(wb.mongoFixture('print(JSON.stringify({contracts:db.contract_register.countDocuments({}), projects:db.projects.find({},{_id:1,version:1,contractIds:1}).sort({_id:1}).toArray()}))'))
}
async function run(wb,base) {
  assert.equal(new URL(wb.base).hostname,'127.0.0.1'); assert.notEqual(new URL(wb.base).port,'8080')
  const f=await seed(wb,base)
  result.workstation=wb.base; result.before=databaseState(wb); save()
  await native(wb.base,wb.scratch,async page=>{
    try {
      await login(page,f.user)
      if (stepBindings) {
        const turn=await send(page,f,boundRequest)
        assert.equal(turn.parts.length,3)
        const [employee,customer,review]=turn.parts
        assert.ok(employee.response.includes('smoke-worker-0') && employee.response.includes('夹具联测组'),employee.response)
        assert.ok(customer.response.includes(fact.contract) && customer.response.replaceAll(',','').includes('18450'),customer.response)
        assert.ok(!customer.response.includes(result.companyOracle.title))
        assert.equal(review.actionDraft?.fields.contractId,f.contract.id)
        assert.ok(employee.references.some(r=>r.kind==='WORKPLACE_DIRECTORY'))
        assert.ok(customer.references.some(r=>r.kind==='CONTRACT_REGISTER_QUERY'))
        const traces=result.logs.filter(r=>r.inputSha256===digest(boundRequest))
        const classification=traces.find(r=>r.type==='MAILUO_INTENT_MODEL' && r.decoded)
        assert.deepEqual(classification.stepBindings,[{index:1,use:'SUBJECT_LITERAL',sourceStep:1},{index:2,use:'CONTRACT_SOURCE',sourceStep:2}])
        assert.deepEqual(traces.filter(r=>r.type==='MAILUO_WORK_ITEM').map(r=>r.status),['DONE','DONE','AWAITING_CONFIRMATION'])
        await button(card(page),'确认新建并关联').waitFor()
        result.after=databaseState(wb);assert.deepEqual(result.after,result.before)
        await shot(page,'同名跨域与待确认卡');return
      }
      if (leafIsolation) {
        const turn=await send(page,f,independentRead)
        assert.equal(turn.parts.length,2);assert.ok(turn.parts[1].response.includes(fact.mine))
        assert.ok(!turn.response.includes(fact.decoy) && !turn.response.includes(fact.contract))
        assert.ok(turn.parts[1].references.some(r=>r.kind==='BUSINESS_EVIDENCE'))
        assert.equal(turn.parts[0].references.length,0)
        const traces=result.logs.filter(r=>r.inputSha256===digest(independentRead))
        assert.ok(traces.some(r=>r.leafIssues?.some(i=>i.index===0 && i.capability==='contract.latest_signed')))
        assert.ok(traces.some(r=>r.repairLeaf===0 && r.modelInputSha256===digest(brokenLeaf) && !r.decoded))
        assert.deepEqual(traces.filter(r=>r.type==='MAILUO_WORK_ITEM').map(r=>r.status),['NEEDS_INPUT','DONE'])
        result.after=databaseState(wb);assert.deepEqual(result.after,result.before)
        await shot(page,'坏叶保留独立待办');return
      }
      if (customerRead) {
        const prompt=prompts.mixed.split('；')[0]+'。'
        const read=await send(page,f,prompt)
        const classification=result.logs.find(r=>r.type==='MAILUO_INTENT_MODEL' && r.inputSha256===digest(prompt) && r.decoded)
        assert.ok(classification?.contractSelectors?.some(s=>s.scope==='CUSTOMER' && s.latestBySignedDate && s.price && !s.hasPeriod))
        assert.ok(read.response.includes(fact.contract) && read.response.replaceAll(',','').includes(result.customerOracle.amount))
        assert.ok(!read.response.includes(result.companyOracle.title) && read.references.some(r=>r.kind==='CONTRACT_REGISTER_QUERY'))
        result.after=databaseState(wb);assert.deepEqual(result.after,result.before)
        await shot(page,'客户签约读取');return
      }
      const before=result.modelCalls.length, direct=await send(page,f,prompts.direct)
      assert.equal(result.modelCalls.length,before,'目录直达调用了模型')
      assert.ok(direct.response.includes(fact.mine) && !direct.response.includes(fact.decoy))
      assert.ok(direct.references.some(r=>r.kind==='BUSINESS_EVIDENCE' && r.id.includes('MY_OPEN_TASKS')))
      await shot(page,'01-本人待办')
      const contract=await send(page,f,prompts.contract)
      assert.ok(contract.response.includes(checkSelector ? result.companyOracle.title : fact.contract),contract.response)
      assert.ok(contract.references.some(r=>r.kind==='CONTRACT_REGISTER_QUERY'))
      if (checkSelector) {
        assert.ok(contract.response.replaceAll(',','').includes(result.companyOracle.amount))
        const selector=result.logs.find(r=>r.type==='MAILUO_INTENT_MODEL' && r.inputSha256===digest(prompts.contract) && r.decoded)
        assert.ok(selector?.contractSelectors?.some(s=>s.scope==='COMPANY' && s.latestBySignedDate && s.price && !s.hasPeriod))
        await shot(page,'公司签约读取')
      }
      const mixed=await send(page,f,prompts.mixed)
      const hash=digest(prompts.mixed)
      const classification=result.logs.find(r=>r.type==='MAILUO_INTENT_MODEL' && r.inputSha256===hash && r.decoded)
      assert.ok(classification,'缺少本次规划路径的解码回执')
      assert.deepEqual(classification.steps,[checkSelector ? 'contract.latest_signed' : 'task.my_open','action.contract_project'])
      assert.ok(classification.steps.every(id=>classification.candidateIds.includes(id)))
      assert.equal(classification.routeId,'local-smoke'); assert.ok(classification.gatewayCallId)
      assert.deepEqual(result.logs.filter(r=>r.type==='MAILUO_WORK_ITEM' && r.inputSha256===hash).map(r=>r.status),['DONE','AWAITING_CONFIRMATION'])
      assert.equal(mixed.parts.length,2)
      const [read,action]=mixed.parts
      if (checkSelector) {
        assert.ok(classification.contractSelectors?.some(s=>s.index===0 && s.scope==='CUSTOMER' && s.latestBySignedDate && s.price && !s.hasPeriod))
        assert.ok(read.response.includes(fact.contract) && read.response.replaceAll(',','').includes(result.customerOracle.amount))
        assert.ok(!read.response.includes(result.companyOracle.title))
        assert.ok(read.references.some(r=>r.kind==='CONTRACT_REGISTER_QUERY'))
      } else {
        assert.ok(read.response.includes(fact.mine) && !read.response.includes(fact.decoy))
        assert.ok(read.references.some(r=>r.kind==='BUSINESS_EVIDENCE'))
      }
      assert.equal(action.actionDraft.kind,'CONTRACT_PROJECT'); assert.equal(action.actionDraft.fields.contractId,f.contract.id)
      const section=card(page),confirm=button(section,'确认新建并关联')
      await confirm.waitFor(); assert.ok((await section.innerText()).includes(fact.contract))
      await shot(page,'02-查询和待确认')
      const {chatId,title}=result.turns.at(-1)
      await button(page,'新建对话').click(); await page.waitForURL(/#\/chat$/)
      await page.reload()
      await page.locator('.recent-conversations').getByTitle(title,{exact:true}).click()
      await page.waitForURL(url=>url.hash==='#/chat/'+chatId); await confirm.waitFor()
      assert.ok((await section.innerText()).includes(fact.contract))
      const reloaded=(await f.read('/agent/conversations/'+chatId)).turns.at(-1)
      assert.deepEqual(reloaded,mixed)
      assert.ok((await page.locator('.general-history').innerText()).includes(fact.mine))
      result.reopened={chatId,parentId:mixed.id,partIds:mixed.parts.map(p=>p.id),card:await section.innerText()}
      result.after=databaseState(wb); assert.deepEqual(result.after,result.before)
      await shot(page,'03-重新打开')
    } catch (error) {
      result.visible=(await page.locator('body').innerText()).slice(-2600)
      await shot(page,'诊断现场'); throw error
    }
  })
}
async function main() {
  assert.ok(jar && exe && expectedJar && expectedExe)
  result.jarSha=digest(fs.readFileSync(jar));result.exeSha=digest(fs.readFileSync(exe))
  assert.equal(result.jarSha,expectedJar.toLowerCase()); assert.equal(result.exeSha,expectedExe.toLowerCase())
  fs.mkdirSync(folder,{recursive:true}); process.env.MAILUO_UI_CLIENT=path.resolve(exe)
  process.env.MAILUO_UI_BROWSER_ARGUMENTS='--mute-audio'
  console.log(folder)
  try {
    const withProvider=replay ? withPlanReplay : withLocalModel
    await withProvider(async (base,gguf)=>{
      assert.equal(new URL(base).hostname,'127.0.0.1')
      result.model=replay ? {modelBase:base,engine:'受控协议重放，不计入真实模型验收'}
        : {weight:path.basename(gguf),modelBase:base,engine:'llama.cpp CPU, 8 threads, no GPU layers'}
      await withIsolatedWorkbench(wb=>run(wb,base),{javaEnv:{JDK_JAVA_OPTIONS:'-Dmailuo.speech.command=[] -Dmailuo.speech.tts-command=[] -Dmailuo.speech.proofread-command=[] "-Dlogging.file.name='+logfile+'"' }})
    },result.modelCalls)
    result.passed=true
  } catch(error) {result.error=error.message;throw error}
  finally {readLogs();save();if(fs.existsSync(logfile)) fs.unlinkSync(logfile)}
}
main().catch(error=>{console.error(error.stack);process.exitCode=1})
