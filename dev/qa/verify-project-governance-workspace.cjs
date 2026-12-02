'use strict'
const assert=require('node:assert/strict')
const path=require('node:path'), fs=require('node:fs')
const {createHash,randomUUID}=require('node:crypto')
const {seed}=require('./verify-project-stage-navigation.cjs')
const {native}=require('./verify-project-stage-navigation-native.cjs')
const {lifecycle}=require('./project-governance-lifecycle.cjs')
const {withIsolatedWorkbench}=require('../verify-sop.cjs')
const root=path.resolve(__dirname,'../..')
const out=path.join(root,'acceptance/product-report/2026-12-01/project-governance')
fs.mkdirSync(out,{recursive:true})
const exe=process.env.MAILUO_UI_CLIENT || path.join(root,'frontend/src-tauri/target/release/mailuo-workbench-desktop.exe')
process.env.MAILUO_UI_CLIENT=exe
const digest=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex')
const proof={client:digest(exe),server:digest(process.argv[2]||path.join(root,'backend/target/mailuo-workbench-0.1.0-SNAPSHOT.jar')),views:[]}
const header=['执行引导','设计与任务','关联合同','知识库','风险与问题','交付物','评审与验收','沟通记录','变更管理']
async function run(wb){
  assert.notEqual(new URL(wb.base).port,'8080')
  const base=await seed(wb,null,'layout'), admin=await wb.login(wb.admin)
  const {username,password,organizationId,peer}=base
  await wb.request('/admin/access/roles',{token:admin,data:{id:'qa-contract',name:'项目合同核对',version:0,enabled:true,permissions:['contracts.manage','contracts.finance.read','contracts.original.read','customers.company.read','customers.company.import']}})
  await wb.request('/admin/crm/positions/qa-engineer',{method:'PUT',token:admin,data:{version:0,capabilities:['CUSTOMER_MAINTAINER']}})
  await wb.request('/admin/content-labels?subjectType=PERSON&subjectId='+username,{method:'PUT',token:admin,data:{version:0,labels:['FINANCE','TECHNICAL']}})
  await wb.request('/admin/access/grants',{token:admin,data:{personId:username,roleId:'qa-contract',scope:'DEPARTMENT',organizationIds:[organizationId]}})
  const reader='qa-project-observer'
  await wb.request('/admin/accounts',{token:admin,data:{username:reader,password,personId:reader,displayName:'观察员',profile:{homeOrganizationId:organizationId}}})
  await wb.request('/admin/appointments',{token:admin,data:{personId:reader,positionId:'qa-engineer',effectiveFrom:'2020-01-01T00:00:00Z'}})
  await wb.request('/admin/access/roles',{token:admin,data:{id:'qa-project-read',name:'项目只读',version:0,enabled:true,permissions:['projects.read']}})
  await wb.request('/admin/access/grants',{token:admin,data:{personId:reader,roleId:'qa-project-read',scope:'DEPARTMENT',organizationIds:[organizationId]}})
  const token=await wb.login({username,password})
  const get=async route=>(await wb.request(route,{token})).json()
  const put=async(route,data)=>(await wb.request(route,{token,method:'PUT',data})).json()
  const id=randomUUID(), route='/projects/'+id, number='HT-2025-0087',customer='qa-platform-customer'
  await wb.request('/crm/customers',{token,data:{id:customer,type:'COMPANY',name:'巡检项目测试甲方',organizationId,enabled:true,version:0}})
  const draft=await(await wb.request('/contracts/intake/working-drafts',{token,data:{}})).json()
  await wb.request('/contracts/intake/working-drafts/'+draft.id+'/register',{token,data:{version:draft.version,noNumber:false,number,title:'设备巡检平台建设合同',customerId:customer,partyA:'巡检项目测试甲方',partyB:'产品研发组',ourSide:'B',content:{summary:'六阶段交付巡检平台',amount:'1280000.00',currency:'CNY',amountSource:'测试合同总价条款'},lifecycle:{signedOn:'2025-01-10',status:'IN_PROGRESS',effectiveOn:'2025-01-10'}}})
  const project=(await put(route,{version:0,name:'设备巡检平台交付',organizationId,ownerId:username,customerId:customer,templateId:'platform-delivery',templateVersion:1,status:'ACTIVE',values:{objective:'一线人员通过终端完成设备巡检。',scope:'试点站点的工单闭环。',acceptance:'签字清单逐项复核。',systemBoundary:'包括现场终端和管理后台。',equipmentScope:'两个试点站点的巡检设备。',contractNumber:number},required:{},customFields:[]})).project
  const match=(await get(route+'/contract-candidates?offset=0')).items.find(row=>row.number===number)
  assert.ok(match)
  await put(route+'/contracts/'+match.contractId,{version:project.version,contractRevision:match.revision,role:'主合同',confirmed:true,note:'按编号及签约客户核对'})
  const plan=(await get(route+'/execution')).plan
  assert.equal(plan.steps.length,6)
  const stage=plan.steps[1], steps=plan.steps.map((s,i)=>({...s,ownerId:i===1?peer:username}))
  Object.assign(steps[0],{state:'DONE',completedOn:'2025-01-12',evidence:'启动会议与范围清单已确认。',progressPercent:100})
  Object.assign(steps[1],{state:'IN_PROGRESS',progressPercent:60})
  await put(route+'/execution',{version:plan.version,historical:false,steps})
  for(const title of ['现场勘查记录（补充关键点）','方案评审纪要（签字版）']){
    await put(route+'/governance/'+randomUUID(),{version:0,requestId:randomUUID(),kind:'DELIVERABLE',title,description:'待补充现场核对依据。',status:'DRAFT',ownerId:peer,stageId:stage.id,materialRequired:true,materialIds:[]})
  }
  for(const [title,filename,body] of [
    ['完成业务方案编制并提交评审','业务方案_v1.2.md','巡检班组负责人复核巡检工单的采集、复核与现场提交。'],
    ['完成首轮方案评审，形成评审意见','方案评审意见稿.md','评审组要求补充现场勘查记录和签字版纪要。']
  ]){
    const header=Buffer.from(JSON.stringify({filename,title:filename,section:'design',summary:null,tags:[]}))
    const length=Buffer.alloc(4);length.writeInt32BE(header.length)
    const doc=await(await wb.request(route+'/materials',{token,bytes:Buffer.concat([length,header,Buffer.from(body)])})).json()
    const recordId=randomUUID(), input={kind:'COMMUNICATION',title,description:null,status:'PLANNED',ownerId:username,stageId:stage.id,materialIds:[doc.id],materialRequired:false}
    await put(route+'/governance/'+recordId,{...input,version:0,requestId:randomUUID()})
    await put(route+'/governance/'+recordId,{...input,version:1,status:'RECORDED',requestId:randomUUID(),note:body})
  }
  const survey=(await get(route+'/governance')).items.find(row=>row.title.startsWith('现场勘查'))
  const surveyHeader=Buffer.from(JSON.stringify({filename:'现场勘查草稿.txt',title:'现场勘查初稿',section:'design',summary:null,tags:[]}))
  const prefix=Buffer.alloc(4);prefix.writeInt32BE(surveyHeader.length)
  const initialSurvey=await(await wb.request(route+'/materials',{token,bytes:Buffer.concat([prefix,surveyHeader,Buffer.from('勘查已完成，试点设备编号待补。')])})).json()
  const requirements={kind:survey.kind,title:survey.title,description:survey.description,stageId:stage.id,ownerId:peer,materialIds:[initialSurvey.id],materialRequired:true}
  await put(route+'/governance/'+survey.id,{...requirements,version:1,status:'SUBMITTED',requestId:randomUUID(),note:'提交现场草稿'})
  await put(route+'/governance/'+survey.id,{...requirements,version:2,status:'RETURNED',requestId:randomUUID(),note:'请补正现场设备编号。'})
  const fixture={id,route,username,peer,get,stageId:stage.id,stageTitle:stage.title}
  await native(wb.base,wb.scratch,async p=>{
    const btn=(name,scope=p)=>scope.getByRole('button',{name,exact:true}),tab=name=>p.getByRole('tab',{name,exact:true})
    const go=loc=>p.evaluate(loc=>location.hash=loc,loc)
    const shot=async name=>{
      await p.evaluate(()=>document.fonts.ready)
      await p.locator('.el-message:visible').first().waitFor({state:'hidden'})
      await p.screenshot({path:path.join(out,name+'.png'),animations:'disabled',scale:'css'})
      proof.views.push(name)
    }
    try {
      await p.setViewportSize({width:1672,height:941})
      await p.locator('#username').fill(username);await p.locator('#password').fill(password);await btn('登录').click()
      await p.locator('#workspace-navigation').waitFor()
      await go(route)
      const facts=p.getByRole('region',{name:'需要补充的材料'})
      await facts.getByText('现场勘查记录（补充关键点）').waitFor()
      assert.deepEqual((await p.locator('.project-record [role=tablist] [role=tab]').allTextContents()).map(x=>x.trim()),header)
      assert.equal(await p.locator('.stage-rail nav button').count(),6)
      assert.equal(await p.locator('progress[aria-label="本阶段完成率"]').getAttribute('value'),'60')
      const contract=p.getByRole('region',{name:'关联合同',exact:true})
      assert.match(await contract.innerText(),/1,280,000/);assert.match(await contract.innerText(),/2025-01-10/)
      await btn('查看办理清单').click()
      await btn('编辑阶段',p.getByRole('dialog',{name:'阶段办理清单'})).click()
      const editor=p.getByRole('dialog',{name:'编辑阶段'})
      const percent=editor.getByRole('spinbutton')
      await percent.fill('65');await editor.getByRole('heading',{name:'编辑阶段'}).click()
      await btn('保存阶段',editor).click()
      await editor.waitFor({state:'hidden'})
      assert.equal((await get(route+'/execution')).plan.steps[1].progressPercent,65)
      await p.reload()
      await p.locator('progress[value="65"]').waitFor()
      proof.progressSaved={before:60,after:65,reopened:true}
      const firstFile=p.locator('.handling .attachments button').first()
      await firstFile.locator('small').waitFor()
      assert.match(await firstFile.innerText(),/\d+ B/)
      await btn('上传',facts).waitFor()
      assert.equal(await facts.getByRole('button',{name:'补充',exact:true}).count(),1)
      assert.equal(await facts.getByRole('button',{name:'上传',exact:true}).count(),1)
      await shot('00-六阶段执行引导')
      await firstFile.locator('xpath=ancestor::li[1]').locator('.event-options').click()
      await p.getByRole('menuitem',{name:/查看归档资料/}).first().click()
      const source=p.getByRole('dialog').filter({has:p.getByRole('heading',{name:'正文节选'})})
      await source.getByRole('button',{name:'下载原件'}).waitFor()
      await shot('00a-从履历定位归档原文')
      await btn('关闭',source).last().click()
      await tab('执行引导').click()
      await btn('查看全部',contract).click()
      await p.locator('.linked-contracts').getByText('设备巡检平台建设合同',{exact:true}).first().waitFor()
      await tab('知识库').click();await p.locator('.material-table').waitFor()
      await tab('执行引导').click()
      await btn('查看办理清单').click()
      const drawer=p.getByRole('dialog',{name:'阶段办理清单'})
      await drawer.getByRole('button',{name:/现场勘查记录/}).waitFor()
      await shot('01-阶段办理清单')
      await drawer.getByRole('button',{name:/关闭|close/i}).first().click()
      proof.lifecycle=await lifecycle(p,fixture,shot)
      await p.getByRole('combobox',{name:'筛选办理记录'}).selectOption('files')
      const attachment=p.locator('.handling .attachments button').first()
      await attachment.waitFor()
      const pendingDownload=p.waitForEvent('download',{timeout:10000})
      await attachment.click()
      const downloaded=await pendingDownload, temp=path.join(wb.scratch,'readback.txt')
      await downloaded.saveAs(temp)
      const doc=(await get(route+'/materials')).find(x=>x.filename===downloaded.suggestedFilename())
      assert.ok(doc)
      const original=Buffer.from(await(await wb.request(route+'/materials/'+doc.id+'/original',{token})).arrayBuffer())
      assert.deepEqual(fs.readFileSync(temp),original)
      proof.originalMatched=true
      await p.getByRole('combobox',{name:'筛选办理记录'}).selectOption('latest')
      await p.locator('.stage-body').evaluate(el=>el.scrollTop=0)
      for(const [name,width,height] of [['desktop',1672,941],['narrow',760,600],['short',1100,530],['compact',480,640]]){
        await p.setViewportSize({width,height})
        await p.evaluate(()=>new Promise(ok=>requestAnimationFrame(()=>requestAnimationFrame(ok))))
        const layout=await p.evaluate(()=>{
          const body=document.querySelector('.workspace-body'), input=document.querySelector('.stage-launch')
          const r=input.getBoundingClientRect()
          const box=selector=>{const b=document.querySelector(selector).getBoundingClientRect();return [b.left,b.top,b.width,b.height].map(Math.round)}
          return {outer:body.scrollHeight-body.clientHeight,width:document.documentElement.scrollWidth,inputBottom:r.bottom,inputTop:r.top,
            rail:box('.stage-rail'),stage:box('.stage-body'),tabs:box('.project-record .el-tabs__header')}
        })
        assert.ok(layout.width<=width+1 && layout.outer<=2 && layout.inputBottom<=height+1 && layout.inputTop>=0,name+' '+JSON.stringify(layout))
        const primary=await btn('带我办理这个阶段').boundingBox()
        assert.ok(primary && primary.y>=0 && primary.y+primary.height<=height,'主操作在首屏 '+name)
        assert.ok(await btn('带我办理这个阶段').evaluate(el=>{
          const r=el.getBoundingClientRect()
          return el.contains(document.elementFromPoint(r.x+r.width/2,r.y+r.height/2))
        }),'首屏主操作可直接点击 '+name)
        await btn('带我办理这个阶段').click({trial:true})
        await shot('02-项目执行-'+name)
        ;(proof.layout??=[]).push({name,width,height,...layout})
      }
      await p.setViewportSize({width:1672,height:941})
      await btn('带我办理这个阶段').click()
      await p.waitForURL(/chat\/projects\/[^/]+\/stages?\//)
      assert.ok(p.url().includes(id) && p.url().includes(stage.id))
      await p.getByRole('link',{name:'返回当前阶段'}).click()
      await facts.getByText('现场勘查记录（补充关键点）').waitFor()
      proof.stageChatRoundTrip=true
      const side=p.getByRole('navigation',{name:'项目工作空间'})
      await side.getByRole('link',{name:'连接与集成'}).click()
      await btn(/合同台账/).click();await p.locator('.linked-contracts').waitFor()
      await side.getByRole('link',{name:'通知中心'}).click()
      await p.locator('.project-related .related-row').first().click()
      await p.getByRole('dialog').getByRole('region',{name:'办理履历'}).waitFor()
      await btn('关闭',p.getByRole('dialog')).last().click()
      async function loginAs(account){
        await p.getByRole('button',{name:/账号菜单/}).click()
        await p.getByRole('menuitem',{name:'退出登录'}).click()
        await p.locator('#username').fill(account);await p.locator('#password').fill(password);await btn('登录').click()
        await p.locator('#workspace-navigation').waitFor()
      }
      const task=proof.lifecycle.find(row=>row.kind==='TASK'), taskRecord=(await get(route+'/governance')).items.find(row=>row.id===task.id)
      assert.equal(taskRecord.ownerId,peer)
      await loginAs(peer)
      for(const [entry,label] of [['/tasks/mine?view=history','我的待办'],['/me/projects','我的项目']]){
        await go(entry);await p.getByRole('link',{name:taskRecord.title,exact:true}).click()
        const detail=p.getByRole('dialog',{name:'办理工作任务'})
        await detail.getByRole('region',{name:'办理履历'}).waitFor()
        assert.ok(p.url().includes(task.id))
        await shot('03-'+label+'打开已指派任务')
        await btn('关闭',detail).last().click()
      }
      await loginAs(reader);await go(route+'?step=risks')
      const risk=(await get(route+'/governance')).items.find(row=>row.id===proof.lifecycle.find(r=>r.kind==='RISK').id)
      await btn('查看风险：'+risk.title).click()
      const read=p.getByRole('dialog',{name:'查看风险'})
      await read.getByRole('region',{name:'办理履历'}).waitFor()
      assert.equal(await read.getByRole('listitem').count(),4)
      assert.equal(await p.getByRole('button',{name:/新建任务|新增风险|保存办理记录/}).count(),0)
      await shot('04-只读员工核对风险履历')
      proof.readOnly=true;proof.personalTaskEntrances=2
    } catch(error) {
      await shot('diagnostic')
      console.error(p.url(),(await p.locator('body').innerText()).slice(-1800))
      throw error
    }
  })
}
withIsolatedWorkbench(run,{javaEnv:{MAILUO_SPEECH_COMMAND:'[]',MAILUO_SPEECH_TTS_COMMAND:'[]',MAILUO_SPEECH_PROOFREAD_COMMAND:'[]'}})
.then(()=>proof.passed=true).catch(error=>{proof.passed=false;proof.error=error.message;console.error(error);process.exitCode=1})
.finally(()=>fs.writeFileSync(path.join(out,'checks.json'),JSON.stringify(proof,null,2)))
