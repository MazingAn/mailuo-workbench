'use strict'

const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { randomUUID, randomBytes, createHash } = require('node:crypto')
const { withIsolatedWorkbench } = require('../verify-sop.cjs')
const { native } = require('./verify-project-stage-navigation-native.cjs')
const { withStageModel } = require('./verify-project-stage-navigation-model.cjs')

const root = path.resolve(__dirname, '../..')
const out = process.env.STAGE_QA_OUTPUT || path.join(root, 'acceptance/product-report/2026-12-01/project-stage-navigation')
const mode = process.env.STAGE_QA_PHASE || 'after'


const client = process.env.MAILUO_UI_CLIENT || path.join(root, 'frontend/src-tauri/target/release/mailuo-workbench-desktop.exe')

const dimensions = {desktop:[1440,920], narrow:[760,820], short:[1100,530], compact:[480,640]}
const calls = [], measurements = [], checks = []
const employee = 'qa-designer', peer = 'qa-reviewer', org = 'qa-development'
const requirement = '撤回报修后保留原工单编号，主管可以在交接表查到撤回原因。'
const prototype = '从列表打开交接侧栏，点击蓝色复核按钮后显示确认回执。'
const taskTitle = '实现交接复核按钮'
const otherTitle = '核验导出格式'
const projectName = '巡检交接平台'
function digest(file){return createHash('sha256').update(fs.readFileSync(file)).digest('hex')}

async function seed(wb, modelUrl, profile=mode) {
  assert.equal(new URL(wb.base).hostname, '127.0.0.1')
  assert.notEqual(new URL(wb.base).port, '8080')
  const admin = await wb.login(wb.admin)
  const post = (route,data,method='POST') => wb.request(route,{data,method,token:admin})
  await post('/admin/organizations',{id:org,displayName:'产品研发组'})
  await post('/admin/positions',{id:'qa-engineer',displayName:'架构师',organizationId:org})
  await post('/admin/access/roles',{id:'qa-editor',name:'项目经办',version:0,enabled:true,
    permissions:['projects.read','projects.manage','knowledge.read','knowledge.manage']})
  const password = randomBytes(20).toString('hex')
  for (const [id, displayName] of [[employee,'林知远'],[peer,'周简']]) {
    await post('/admin/accounts',{username:id,password,personId:id,displayName,profile:{homeOrganizationId:org}})
    await post('/admin/appointments',{personId:id,positionId:'qa-engineer',effectiveFrom:'2020-01-01T00:00:00Z'})
    await post('/admin/access/grants',{personId:id,roleId:'qa-editor',scope:'DEPARTMENT',organizationIds:[org]})
  }
  if(modelUrl){
    await post('/admin/models/save',{id:'qa-model',name:'研发顾问',baseUrl:modelUrl,model:'qa-contract',
      apiKey:'qa-only',enabled:true,version:0,inputPrice:0,outputPrice:0,currency:'CNY',maxOutput:1200})
    await post('/admin/models/default',{routeId:'qa-model'},'PUT')
    await post('/admin/models/allowances',{personId:employee,routeId:'qa-model',dailyLimit:150000,enabled:true})
  }
  const token = await wb.login({username:employee,password})
  const get = async route=>(await wb.request(route,{token})).json()
  const id = randomUUID(), route='/projects/'+id
  const template=(await get('/projects/templates')).find(t=>t.id==='software-development')
  await wb.request(route,{token,method:'PUT',data:{version:0,name:projectName,organizationId:org,ownerId:employee,
    customerId:null,templateId:template.id,templateVersion:template.version,status:['before','layout'].includes(profile)?'ACTIVE':'DRAFT',
    values:{objective:'现场交接人员可以回查报修、复核和撤回记录。',scope:'仅覆盖试点车间交接。',acceptance:'逐一核对三份交接样例。',users:'现场检修人员与值班主管。',functionalScope:'登记、撤回和复核。'},required:{},customFields:[]}})
  const plan=(await get(route+'/execution')).plan
  const steps=plan.steps.map((step,index)=>({...step,ownerId:index===1?peer:employee}))
  if(profile==='before'||profile==='layout'){
    Object.assign(steps[0],{state:'DONE',progressPercent:100,plannedOn:'2026-11-29',completedOn:'2026-11-29',evidence:'已核对三组交接样例与现场访谈记录。'})
    Object.assign(steps[1],{state:'IN_PROGRESS',plannedOn:'2026-12-03'})
  }
  await wb.request(route+'/execution',{token,method:'PUT',data:{version:plan.version,historical:false,steps}})
  const materials = []
  for(const [title,tag,target] of [['交接需求清单','需求',requirement],['交接原型说明','原型',prototype]]) {
    const header=Buffer.from(JSON.stringify({filename:title+'.md',title,section:'requirements',summary:null,tags:[tag]}))
    const len=Buffer.alloc(4); len.writeInt32BE(header.length)
    const body=['# '+title,'',...Array.from({length:16},(_,i)=>'第'+(i+1)+'项 核对样例设备 '+(i+1)+' 的交接时间。'),
      '## '+(tag==='需求'?'撤回追踪':'复核侧栏'), target,'最后一项 验证交接回执完整。'].join('\n')
    const saved=await (await wb.request(route+'/materials',{token,method:'POST',bytes:Buffer.concat([len,header,Buffer.from(body)])})).json()
    materials.push({...saved,body,target})
  }
  await wb.request(route+'/design-work/document',{token,method:'PUT',data:{version:0,title:'交接研发方案',
    body:[taskTitle,otherTitle].map(title=>['工作包：'+title,'实施步骤：在测试环境验证交接操作。','验收标准：对照三组样例检查结果。'].join('\n')).join('\n\n')}})
  const suggestions=await get(route+'/design-work/suggestions')
  assert.equal(suggestions.items.length,2)
  for(const [index, item] of suggestions.items.entries()) await wb.request(route+'/design-work/confirm',{token,data:{
    documentVersion:suggestions.documentVersion,sourceKey:item.sourceKey,title:item.title,guidance:item.guidance,criterion:item.criterion,ownerId:index?peer:employee}})
  const design=await get(route+'/design-work')
  assert.equal(design.tasks.length,2)
  const execution=await get(route+'/execution')
  async function acceptPeerTask(){
    const item=design.tasks.find(t=>t.ownerId===peer)
    const taskRoute=route+'/design-work/tasks/'+encodeURIComponent(item.id)
    const peerToken=await wb.login({username:peer,password})
    const submitted=await (await wb.request(taskRoute+'/submit',{token:peerToken,data:{version:item.version,evidence:'三份交接样例的编号格式一致。'}})).json()
    const next=submitted.tasks.find(t=>t.id===item.id)
    assert.equal(next.status,'IN_REVIEW')
    await wb.request(taskRoute+'/review',{token,data:{version:next.version,passed:true,result:'逐份复核编号格式通过。'}})
  }
  return {id,username:employee,password,peer,organizationId:org,route,get,execution,materials,design,acceptPeerTask}
}

const button=(p,name)=>p.getByRole('button',{name,exact:true})
async function capture(p,tag) {
  await p.evaluate(()=>document.fonts.ready)
  const counts=await p.evaluate(()=>{
    const rect=el=>{if(!el)return null;const r=el.getBoundingClientRect();return {x:r.x,y:r.y,w:r.width,h:r.height,bottom:r.bottom}}
    const selectors={heading:'#project-title',content:'.project-execution',stage:'.execution-steps button,.stage-rail button[aria-current],.stage-picker select',tabs:'[role=tablist]',editor:'.execution-editor',toolbar:'#project-title',lastAction:'.execution-actions button:last-child,.stage-actions button:last-child'}
    const result=Object.fromEntries(Object.entries(selectors).map(([k,s])=>[k,rect(document.querySelector(s))]))
    return {...result,window:[innerWidth,innerHeight],documentWidth:document.documentElement.scrollWidth}
  })
  measurements.push({tag,...counts})
  await p.screenshot({path:path.join(out,mode+'-'+tag+'.png'),scale:'css',animations:'disabled'})
}

async function run(wb,modelUrl){
  const seedData=await seed(wb,modelUrl)
  const http=require('node:http')
  const requests=[]
  const proxy=http.createServer((req,res)=>{
    requests.push({method:req.method,path:req.url.split('?')[0]})
    const upstream=http.request(new URL(req.url,wb.base),{method:req.method,headers:req.headers},response=>{
      res.writeHead(response.statusCode,response.headers);response.pipe(res)
    })
    upstream.on('error',()=>res.destroy());req.pipe(upstream)
  })
  await new Promise(resolve=>proxy.listen(0,'127.0.0.1',resolve))
  try { await native('http://127.0.0.1:'+proxy.address().port,wb.scratch,async p=>{
    try{
      await p.setViewportSize({width:1440,height:920})
      await p.locator('#username').fill(employee)
      await p.locator('#password').fill(seedData.password)
      await button(p,'登录').click()
      await p.locator('#workspace-navigation').waitFor()
      await p.evaluate(id=>location.hash='/projects/'+id+'?step=execution&stage=phase-1',seedData.id)
      await p.getByRole('heading',{name:projectName,exact:true}).waitFor()
      await p.getByRole('button',{name:/需求调研/}).first().waitFor()

      if(mode==='conversation'){
        await button(p,'带我办理这个阶段').click()
        await p.waitForURL(/chat\/projects\/[^/]+\/stages?\//)
        await verifyConversation(p,requests)
        assert.deepEqual((await seedData.get(seedData.route+'/execution')).plan,seedData.execution.plan)
        await recordRoundTrip(p,seedData)
        return
      }
      if(mode==='record'){
        await button(p,'带我办理这个阶段').click()
        await recordRoundTrip(p,seedData)
        return
      }
      for(const [size,[width,height]] of Object.entries(dimensions)){
        await p.setViewportSize({width,height})
        await capture(p,size)
      }
      await p.setViewportSize({width:1672,height:941})
      if(mode==='before'){
        await p.getByRole('button',{name:/方案与原型/}).first().click()
        await p.getByRole('heading',{name:'方案与原型',exact:true}).waitFor()
      }else{
        await stage(p,'phase-2','方案与原型')
      }
      await capture(p,'reference-1672')
      checks.push('隔离客户端加载真实项目；桌面、窄窗、矮窗、480 宽和 1672×941 同场景对照已采集')
      if(mode==='layout') { await verifyLayout(p); return }
      if(mode==='after') await verifyAfter(p,seedData,requests)
    } catch(error){
      console.error('页面检查失败',p.url().split('?')[0],error.stack)
      await p.screenshot({path:path.join(out,mode+'-failure.png')}).catch(()=>{})
      throw error
    }
  }) } finally {proxy.closeAllConnections();await new Promise(resolve=>proxy.close(resolve))}
}
async function hit(target){
  return target.evaluate(el=>{
    return Array.from(el.getClientRects()).some(r=>{
      const x=r.left+r.width/2,y=r.top+r.height/2
      return r.width>0 && r.height>0 && x>=0 && x<innerWidth && y>=0 && y<innerHeight && el.contains(document.elementFromPoint(x,y))
    })
  })
}
async function stage(p,id,title){
  const select=p.getByRole('combobox',{name:'选择项目阶段',exact:true})
  if(await select.isVisible()) await select.selectOption(id)
  else await p.getByRole('navigation',{name:'选择项目阶段'}).getByRole('button',{name:new RegExp(title)}).click()
  await p.getByRole('heading',{name:title,exact:true}).waitFor()
}
async function openResults(p,name) {
  await button(p,name).click()
  const drawer=p.getByRole('dialog',{name,exact:true})
  await drawer.waitFor()
  return drawer
}
async function closeResults(drawer){
  await drawer.locator('.el-drawer__close-btn').click()
  await drawer.waitFor({state:'hidden'})
}
async function openStageEditor(p){
  await button(p,'查看办理清单').click()
  const checklist=p.getByRole('dialog',{name:'阶段办理清单',exact:true})
  await button(checklist,'编辑阶段').click()
  await p.getByRole('dialog',{name:'编辑阶段',exact:true}).waitFor()
}
async function verifyLayout(p){
  for(const [size,[width,height]] of Object.entries({...dimensions,reference:[1672,941]})){
    await p.setViewportSize({width,height})
    await stage(p,'phase-1','需求调研')
    const source=await openResults(p,'需求原文')
    const last=source.locator('.result-list button').last()
    await last.scrollIntoViewIfNeeded()
    assert.ok(await hit(last),'阶段末项可见：'+size)
    await closeResults(source)
    await button(p,'带我办理这个阶段').scrollIntoViewIfNeeded()
    assert.ok(await hit(button(p,'带我办理这个阶段')))
    await openStageEditor(p)
    const form=p.getByRole('dialog',{name:'编辑阶段'})
    await form.getByText('补录过往项目',{exact:true}).scrollIntoViewIfNeeded()
    await button(form,'取消').click({trial:true})
    assert.ok(await hit(button(form,'取消')),'取消可命中：'+size)
    await button(form,'取消').click()
    await form.waitFor({state:'hidden'})
    assert.equal(await p.evaluate(()=>document.documentElement.scrollWidth),width)
    if(size==='compact') assert.ok(await p.getByRole('combobox',{name:'选择项目阶段'}).isVisible())
    measurements.push({tag:size+'-viewport',width,height,stageActionVisible:true,lastEntryReachable:true})
  }
  checks.push('五种尺寸实际滚至需求末项并打开、关闭阶段表单；工作区无横向溢出、主按钮可见，480 宽使用下拉选阶段')
}
async function verifyAfter(p,data,requests){
  const originalExecution=JSON.stringify(data.execution.plan)
  for(const [size,[width,height]] of Object.entries(dimensions)){
    await p.setViewportSize({width,height})
    if(size==='compact') assert.ok(await p.getByRole('combobox',{name:'选择项目阶段'}).isVisible())
    await stage(p,'phase-1','需求调研')
    for(const [idx,target,title] of [[0,requirement,'需求调研'],[1,prototype,'方案与原型']]){
      await stage(p,idx?'phase-2':'phase-1',title)
      const source=await openResults(p,idx?'方案与原型原文':'需求原文')
      const result=source.locator('.passage-link').filter({hasText:target})
      await p.locator('.passage-link').first().waitFor()
      while(!await result.count()){
        const more=p.getByRole('button',{name:/显示更多条目/})
        assert.ok(await more.count(),'阶段列表必须包含测试原文')
        await more.click()
      }
      await result.scrollIntoViewIfNeeded()
      assert.ok(await hit(source.locator('.el-drawer__close-btn')),'长结果可关闭并返回阶段办理')
      const readPosition=()=>source.locator('.el-drawer__body').evaluate(e=>[e.scrollTop,e.querySelector('.result-list').scrollTop])
      const pos=await readPosition()
      await result.click()
      const dialog=p.getByRole('dialog',{name:'文档阅读'})
      const selected=dialog.locator('[aria-current=location]')
      await selected.waitFor()
      await p.waitForFunction(()=>document.activeElement?.getAttribute('aria-current')==='location')
      assert.equal(await selected.textContent(),target)
      assert.equal(await dialog.locator('.reader-title strong').innerText(),data.materials[idx].title)
      await dialog.evaluate(async el=>{
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))
        const overlay=el.closest('.el-overlay') || el
        const active=overlay.getAnimations({subtree:true}).filter(a=>a.effect?.getTiming().iterations!==Infinity)
        await Promise.allSettled(active.map(animation=>animation.finished))
      })
      assert.ok(await hit(selected),'高亮原文应可见：'+size)
      assert.ok(await hit(button(dialog,'关闭')),'阅读关闭按钮应可点：'+size)
      const original=await dialog.locator('.source-paper pre').textContent()
      assert.equal(original,data.materials[idx].body)
      if(size==='desktop'||size==='short')await capture(p,size+'-'+(idx?'prototype':'requirement')+'-source')
      await button(dialog,'关闭').click()
      await dialog.waitFor({state:'hidden'})
      const restored=await readPosition()
      assert.ok(pos.every((v,i)=>Math.abs(v-restored[i])<3),'关闭后保留浏览位置')
      await closeResults(source)
      await button(p,'带我办理这个阶段').scrollIntoViewIfNeeded()
      assert.ok(await hit(button(p,'带我办理这个阶段')),'关闭原文后可继续办理阶段')
    }
    await stage(p,'phase-3','迭代开发')
    const iteration=await openResults(p,'迭代任务')
    const panel=iteration.getByRole('region',{name:'迭代进度'})
    await panel.getByText('我的任务',{exact:true}).waitFor()
    assert.match(await panel.innerText(),/0\s*\/\s*2/)
    assert.equal(await panel.getByRole('link').count(),1)
    assert.match(await panel.getByRole('link').innerText(),new RegExp(taskTitle))
    assert.doesNotMatch(await panel.innerText(),new RegExp(otherTitle))
    await capture(p,size+'-iteration')
    await closeResults(iteration)
    await stage(p,'phase-1','需求调研')
    await openStageEditor(p)
    const form=p.getByRole('dialog',{name:'编辑阶段'})
    await form.waitFor()
    await form.getByText('补录过往项目',{exact:true}).scrollIntoViewIfNeeded()
    assert.ok(await hit(button(form,'取消')) && await hit(form.getByText('补录过往项目',{exact:true})))
    const metrics=await form.evaluate(el=>{
      const box=e=>{const r=e.getBoundingClientRect();return {x:r.x,y:r.y,w:r.width,h:r.height,bottom:r.bottom}}
      const label=el.querySelector('.stage-form label'),input=label.querySelector('.el-input'),range=document.createRange()
      range.selectNodeContents(label.firstChild)
      return {control:box(input),labelGap:box(input).y-range.getBoundingClientRect().bottom,last:box(el.querySelector('.el-checkbox')),footer:box(el.querySelector('.el-dialog__footer'))}
    })
    measurements.push({tag:size+'-edit',...metrics})
    await capture(p,size+'-edit')
    await button(form,'取消').click()
    await form.waitFor({state:'hidden'})
    await button(p,'带我办理这个阶段').scrollIntoViewIfNeeded()
    await p.waitForFunction(()=>{const el=document.querySelector('.stage-actions .el-button--primary');if(!el)return false;const r=el.getBoundingClientRect();return el.contains(document.elementFromPoint(r.x+r.width/2,r.y+r.height/2))})
    assert.equal(await p.evaluate(()=>document.documentElement.scrollWidth),width)
    assert.equal(await p.locator('.stage-body textarea').count(),0)
  }
  checks.push('桌面、窄窗、矮窗的需求和原型逐项查看授权原文并定位目标段，关闭保留列表位置；收起阅读后可继续阶段办理')
  checks.push('三尺寸显示两项真实研发任务，当前员工列表只含自己一项；编辑阶段滚到末项仍可取消')
  await p.setViewportSize({width:1440,height:920})
  await stage(p,'phase-3','迭代开发')
  await data.acceptPeerTask()
  await stage(p,'phase-2','方案与原型')
  await stage(p,'phase-3','迭代开发')
  await openResults(p,'迭代任务')
  await p.getByText('1 / 2',{exact:true}).waitFor()
  assert.equal(await p.getByRole('region',{name:'迭代进度'}).getByRole('link').count(),1)
  await capture(p,'iteration-after-review')
  checks.push('另一员工提交并由项目负责人验收后，迭代进度从 0/2 更新为 1/2，我的任务保持一项')
  await p.getByRole('link',{name:new RegExp(taskTitle)}).click()
  await p.waitForURL(/chat\/projects\/[^/]+\/design\?/)
  assert.equal(new URLSearchParams((new URL(p.url()).hash.split('?')[1])).get('task'),data.design.tasks.find(t=>t.ownerId===employee).id)
  await p.locator('.design-detail').getByRole('heading',{name:taskTitle,exact:true}).waitFor()
  await capture(p,'assigned-task')
  checks.push('本人任务进入项目设计专业对话，打开后台同一任务 ID')
  await button(p,'返回方案').click()
  await p.getByRole('link',{name:'返回当前阶段'}).click()
  await p.getByRole('heading',{name:'迭代开发',exact:true}).waitFor()
  assert.match((new URL(p.url())).hash,/stage=phase-3/)
  checks.push('从任务详情的返回入口回到同一项目的迭代开发阶段')
  await stage(p,'phase-1','需求调研')
  assert.equal(requests.filter(r=>r.path.includes('/coach-completions')).length,0)
  await button(p,'带我办理这个阶段').click()
  await p.waitForURL(/chat\/projects\/[^/]+\/stages?\//)
  await verifyConversation(p,requests)
  assert.equal(JSON.stringify((await data.get(data.route+'/execution')).plan),originalExecution)
  checks.push('浏览、打开任务、进入对话和取消表单全程未修改阶段计划')
  await recordRoundTrip(p,data)
  await verifyAttachment(p,data)
}
async function verifyConversation(p,requests){
  const chatRoute=await p.evaluate(()=>location.hash)
  const requestsToModel=()=>requests.filter(row=>row.method==='POST' && row.path.endsWith('/coach-completions')).length
  const turn=p.locator('.stage-chat .history .agent-message-assistant .message-markdown').filter({hasText:/\S/})
  const deadline=Date.now()+180000
  while(!calls.some(c=>c.status===200 && c.elapsedMs) && Date.now()<deadline) await new Promise(resolve=>setTimeout(resolve,300))
  assert.ok(calls.some(c=>c.status===200 && c.elapsedMs),'已授权的阶段模型须返回真实响应')
  await turn.first().waitFor({timeout:35000})
  assert.equal(await turn.count(),1)
  assert.equal(await p.locator('.stage-chat').getByRole('textbox').count(),1,'阶段首问与后续对话应共用一个输入框')
  const firstReply=await turn.first().innerText()
  const completed=requestsToModel(), callCount=calls.length
  assert.ok(completed>0)
  let back=p.getByRole('link',{name:/返回.*(执行|阶段|项目)/})
  if(!await back.count())back=p.getByRole('button',{name:/返回.*(执行|阶段|项目)/})
  assert.equal(await back.count(),1)
  await capture(p,'conversation')
  await back.click()
  await p.getByRole('heading',{name:'需求调研',exact:true}).waitFor()
  assert.match((new URL(p.url())).hash,/stage=phase-1/)
  await button(p,'带我办理这个阶段').click()
  await turn.first().waitFor()
  assert.equal(await turn.count(),1)
  assert.equal(await turn.first().innerText(),firstReply)
  await back.click()
  await p.getByRole('heading',{name:'需求调研',exact:true}).waitFor()
  await p.evaluate(target=>location.hash=target,chatRoute)
  await p.locator('.message-markdown').filter({hasText:/\S/}).first().waitFor({timeout:15000})
  await p.reload()
  await p.waitForURL(/chat\/projects\/[^/]+\/stages?\//)
  await turn.first().waitFor()
  assert.equal(await turn.count(),1)
  assert.equal(await turn.first().innerText(),firstReply)
  await new Promise(resolve=>setTimeout(resolve,1000))
  assert.equal(requestsToModel(),completed)
  assert.equal(calls.length,callCount)
  measurements.push({tag:'coach',modelHttpRequests:completed,modelCallsAfterClick:callCount,persistedTurnsAfterReopen:await turn.count(),
    modelCallsAfterReturnAndReload:calls.length})
  checks.push('业务页无模型请求；点带我办理后专门路由自动调用真实模型；返回项目恢复同一阶段，直接重新打开和刷新均未重复调用模型')
}
async function recordRoundTrip(p,data){
  const findTurn=p.locator('.stage-chat .history .agent-message-assistant .message-markdown')
  await findTurn.first().waitFor({timeout:220000})
  const fact='现场主管已核对交接单 QA-217，撤回后仍可按原工单编号查到记录。'
  await p.getByRole('textbox',{name:'阶段办理消息'}).fill(fact)
  await button(p,'整理成办理记录').click()
  await findTurn.nth(1).waitFor({timeout:220000})
  const open=button(p,'核对办理草稿')
  await open.last().click()
  const draft=p.getByRole('region',{name:'核对办理草稿'})
  const fields=await draft.locator('label').evaluateAll(labels=>Object.fromEntries(labels.map(label=>[label.innerText.trim(),label.querySelector('textarea').value])))
  const planBefore=(await data.get(data.route+'/execution')).plan
  assert.deepEqual(planBefore,data.execution.plan)
  assert.match(Object.values(fields).join('\n'),/QA-217/)
  await capture(p,'review')
  await button(draft,'确认保存到当前阶段').click()
  await p.getByText('阶段办理记录已保存',{exact:true}).waitFor()
  const planAfter=(await data.get(data.route+'/execution')).plan
  assert.equal(planAfter.version,planBefore.version+1)
  assert.deepEqual(planAfter.steps.filter(s=>s.id!=='phase-1'),planBefore.steps.filter(s=>s.id!=='phase-1'))
  const current=planBefore.steps.find(s=>s.id==='phase-1')
  const expected={...current}
  if('成果依据' in fields) expected.evidence=fields['成果依据']
  if('阶段说明' in fields) expected.note=fields['阶段说明']
  assert.deepEqual(planAfter.steps.find(s=>s.id==='phase-1'),expected)
  assert.notDeepEqual(expected,current)
  await p.getByRole('link',{name:'返回当前阶段'}).click()
  await p.getByRole('heading',{name:'需求调研',exact:true}).waitFor()
  await p.getByRole('region',{name:'办理记录'}).getByText(/QA-217/).first().waitFor()
  await capture(p,'saved')
  checks.push('真实模型使用录入的 QA-217 事实生成阶段草稿；打开核对仍未写业务计划；确认后只更新需求阶段的可见记录字段，其他四阶段逐字段一致')
  measurements.push({tag:'writeback',beforeVersion:planBefore.version,afterVersion:planAfter.version,stageId:'phase-1',fields,otherStagesUnchanged:planBefore.steps.length-1})
}
async function verifyAttachment(p,data) {
  const source=data.materials[0], count=calls.length
  await button(p,'引用阶段资料').click()
  await p.getByRole('menuitem').filter({hasText:source.title}).click()
  await p.getByRole('textbox',{name:'阶段问题'}).fill('根据所选资料，撤回报修后怎样追踪原工单？请引用材料。')
  await button(p,'发送到阶段对话').click()
  await p.waitForURL(/chat\/projects\/[^/]+\/stages?\//)
  await p.locator('.chosen-sources').filter({hasText:source.title}).waitFor({timeout:220000})
  const selected=calls.slice(count).flatMap(call=>call.selectedSources || [])
  assert.ok(selected.some(doc=>doc.id===source.id && doc.version===source.version && doc.excerpt.includes(requirement)), '模型调用须收到所选资料对应 ID、版本和真实授权段落')
  const persisted=await p.locator('.stage-chat .history .agent-message-assistant .message-markdown').count()
  const callsAtReply=calls.length
  await p.reload()
  await p.locator('.chosen-sources').filter({hasText:source.title}).waitFor()
  assert.equal(await p.locator('.stage-chat .history .agent-message-assistant .message-markdown').count(),persisted)
  assert.equal(calls.length,callsAtReply)
  await capture(p,'attached-source')
  checks.push('从阶段执行底部选择归档原件，真实模型收到同一资料 ID、版次和原文段落；重进继续同一对话未重发')
}
module.exports={seed}
if(require.main===module){
  assert.ok(['before','after','record','conversation','layout'].includes(mode))
  fs.mkdirSync(out,{recursive:true})
  process.env.MAILUO_UI_CLIENT=client
  const settings={javaEnv:{MAILUO_SPEECH_COMMAND:'[]',MAILUO_SPEECH_TTS_COMMAND:'[]',MAILUO_SPEECH_PROOFREAD_COMMAND:'[]'}}
const execution=['before','layout'].includes(mode)?withIsolatedWorkbench(wb=>run(wb,null),settings):withStageModel(url=>withIsolatedWorkbench(wb=>run(wb,url),settings),calls)
execution.catch(error=>{console.error(error.stack);process.exitCode=1})
  .finally(()=>fs.writeFileSync(path.join(out,mode+'-results.json'),JSON.stringify({passed:!process.exitCode,
    checks,measurements,modelCalls:calls,clientSha256:digest(client)},null,2)))
}
