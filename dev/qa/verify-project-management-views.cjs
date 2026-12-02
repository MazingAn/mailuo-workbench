'use strict'
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const {randomUUID,createHash} = require('node:crypto')
const {withIsolatedWorkbench} = require('../verify-sop.cjs')
const {native} = require('./verify-project-stage-navigation-native.cjs')
const {seed} = require('./verify-project-stage-navigation.cjs')
const root = path.resolve(__dirname,'../..')
const out = process.env.PROJECT_QA_OUTPUT || path.join(root,'acceptance/product-report/2026-12-01/project-management')
fs.mkdirSync(out,{recursive:true})
const client = process.env.MAILUO_UI_CLIENT || path.join(root,'frontend/src-tauri/target/release/mailuo-workbench-desktop.exe')
process.env.MAILUO_UI_CLIENT = client
const results = {clientSha256:createHash('sha256').update(fs.readFileSync(client)).digest('hex'),views:[]}
async function run(wb) {
  assert.notEqual(new URL(wb.base).port,'8080')
  const f = await seed(wb,null,'layout')
  const admin = await wb.login(wb.admin)
  await wb.request('/admin/access/roles',{token:admin,data:{id:'qa-project-finance-reader',name:'项目材料核对',version:0,enabled:true,permissions:['invoices.read','contracts.manage','contracts.original.read','contracts.finance.read','customers.company.read','customers.company.import']}})
  await wb.request('/admin/crm/positions/qa-engineer',{method:'PUT',token:admin,data:{version:0,capabilities:['CUSTOMER_MAINTAINER']}})
  await wb.request('/admin/content-labels?subjectType=PERSON&subjectId='+f.username,{method:'PUT',token:admin,data:{version:0,labels:['FINANCE','TECHNICAL']}})
  await wb.request('/admin/access/grants',{token:admin,data:{personId:f.username,roleId:'qa-project-finance-reader',scope:'DEPARTMENT',organizationIds:[f.organizationId]}})
  const token = await wb.login({username:f.username,password:f.password})
  const number='QA-XJ-1201', customer='qa-inspection'
  await wb.request('/crm/customers',{token,data:{id:customer,type:'COMPANY',name:'试点巡检组',organizationId:f.organizationId,enabled:true,version:0}})
  const draft=await (await wb.request('/contracts/intake/working-drafts',{token,data:{}})).json()
  await wb.request('/contracts/intake/working-drafts/'+draft.id+'/register',{token,data:{version:draft.version,noNumber:false,number,
    title:'巡检交接平台交付合同',customerId:customer,partyA:'试点巡检组',partyB:'产品研发组',ourSide:'B',
    content:{summary:'交付巡检交接平台'},lifecycle:{signedOn:'2026-11-01',status:'IN_PROGRESS',effectiveOn:'2026-11-01'}}})
  const {project}=await f.get(f.route)
  const code=project.template.fields.find(field=>field.label==='已知合同编号').code
  await wb.request(f.route,{token,method:'PUT',data:{...project.information,version:project.version,customerId:customer,values:{...project.information.values,[code]:number}}})
  const plan = f.execution.plan
  await wb.request(f.route+'/execution',{method:'PUT',token,data:{version:plan.version,historical:false,steps:[...plan.steps,{
    id:'qa-archive',title:'归档与复盘',state:'TODO',ownerId:f.username,plannedOn:null,completedOn:null,evidence:null,note:null,guidance:null
  }]}})
  const question = '交接时从哪里复核撤回原因？'
  await wb.request('/agent/resources/projects/'+f.id+'/discussion',{token,data:{id:randomUUID(),question,answer:'交接需求清单保留撤回原因，可以按原工单编号核对。',references:[{kind:'PROJECT',id:f.id}]}})
  const before = await f.get(f.route+'/execution')
  await native(wb.base,wb.scratch,async p=>{
    try {
    const btn = name=>p.getByRole('button',{name,exact:true})
    const tab = name=>p.getByRole('tab',{name,exact:true})
    const go = loc=>p.evaluate(loc=>{location.hash=loc},loc)
    const shot = async(name,ready,anchor)=>{
      await ready.first().waitFor({state:'visible'})
      await p.evaluate(()=>document.fonts.ready)
      for(const [layout,w,h] of [['desktop',1672,941],['narrow',760,600]]){
        await p.setViewportSize({width:w,height:h})
        await p.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))))
        const data = await p.evaluate(()=>{
          const root=document.querySelector('.workspace-body'), page=root?.firstElementChild
          return {width:innerWidth,height:innerHeight,pageWidth:document.documentElement.scrollWidth,outerScroll:root?root.scrollHeight-root.clientHeight:0,
            pageOverflow:page?page.scrollHeight-page.clientHeight:0}
        })
        assert.ok(data.pageWidth<=w+2,name+' 横向溢出 '+JSON.stringify(data))
        if(anchor) {
          const box=await anchor.first().boundingBox()
          assert.ok(box && box.y>=-1 && box.y+box.height<=h+1,name+' 首屏入口不可见 '+JSON.stringify(box))
        }
        await p.screenshot({path:path.join(out,name+'-'+layout+'.png'),animations:'disabled',scale:'css'})
        results.views.push({name,layout,...data})
      }
      await p.setViewportSize({width:1672,height:941})
    }
    await p.setViewportSize({width:1672,height:941})
    await p.locator('#username').fill(f.username)
    await p.locator('#password').fill(f.password)
    await btn('登录').click()
    await p.locator('#workspace-navigation').waitFor()
    await go('/projects')
    const project = btn('巡检交接平台')
    await shot('01-项目列表',project,project)
    await project.click()
    const progress=p.locator('.project-overview')
    await progress.getByText(/方案与原型.*2.*6/).waitFor()
    assert.equal(await progress.getByText('项目模板').count(),0)
    await shot('02-项目进度',p.locator('.stage-title h2'),btn('带我办理这个阶段'))
    await btn('方案与原型原文').click()
    const filter=p.getByRole('textbox',{name:'查找阶段条目'})
    await filter.fill('蓝色复核按钮')
    assert.equal(await p.locator('.passage-link').count(),1)
    await p.locator('.passage-link').click()
    const reader=p.getByRole('dialog',{name:'文档阅读'})
    await reader.locator('mark').getByText(/蓝色复核按钮/).waitFor()
    await shot('02a-原型原文',reader.locator('mark'),reader.getByRole('button',{name:'关闭',exact:true}).last())
    await reader.getByRole('button',{name:'关闭',exact:true}).last().click()
    await p.getByRole('dialog',{name:'方案与原型原文'}).getByRole('button',{name:/关闭|close/i}).first().click()
    results.filteredSourceMatched=true
    await p.getByRole('button',{name:/需求调研/}).first().click()
    assert.match(await progress.innerText(),/方案与原型/)
    await shot('03-需求调研',p.locator('.stage-title h2'),btn('带我办理这个阶段'))
    for (const [index,step] of before.plan.steps.entries()) {
      await p.locator('.stage-rail nav button').nth(index).click()
      await p.locator('.stage-title h2').getByText(step.title,{exact:true}).or(p.getByRole('heading',{name:step.title,exact:true})).first().waitFor()
      assert.match(await progress.innerText(),/方案与原型.*第 2 \/ 6 阶段/)
      if(index>1) await shot('03'+index+'-'+step.title,p.locator('.stage-title h2'),btn('带我办理这个阶段'))
    }
    await btn('项目操作').click()
    await p.getByRole('menuitem',{name:'项目档案',exact:true}).click()
    await shot('04-项目档案',p.locator('.project-file-meta').getByText('软件开发'),p.getByRole('heading',{name:'项目档案'}))
    await tab('关联合同').click()
    await btn('查找关联合同').click()
    const candidate=p.getByRole('row').filter({hasText:number})
    await candidate.getByRole('button',{name:'核对关联'}).click()
    const dialog=p.getByRole('dialog',{name:'确认合同关联'})
    await dialog.getByRole('checkbox',{name:'已核对合同对应关系'}).locator('xpath=ancestor::label[1]').click()
    await dialog.getByRole('button',{name:'确认关联',exact:true}).click()
    await dialog.waitFor({state:'hidden'})
    await btn('解除关联').waitFor()
    assert.equal((await f.get(f.route)).project.contracts.length,1)
    await btn('收起候选合同').click()
    await shot('05-关联合同',p.locator('.linked-contracts').getByText('巡检交接平台交付合同',{exact:true}),btn('查找关联合同'))
    await tab('知识库').click()
    await shot('06-项目知识库',p.locator('.material-table'),p.locator('.shelf-add'))
    await btn('补充项目资料').click()
    const upload=p.getByRole('dialog',{name:'补充项目资料'})
    const original='三个测试工单的交接时间均已复核。'
    await upload.locator('input[type=file]').setInputFiles({name:'交接复核单.txt',mimeType:'text/plain',buffer:Buffer.from(original)})
    await shot('06a-材料归档',upload.getByText('交接复核单.txt',{exact:true}),btn('上传到项目'))
    await btn('上传到项目').click()
    await upload.waitFor({state:'hidden'})
    const docs=await f.get(f.route+'/materials'), added=docs.find(doc=>doc.filename==='交接复核单.txt')
    assert.ok(added)
    const file=await wb.request(f.route+'/materials/'+added.id+'/original',{token})
    assert.equal(await file.text(),original)
    results.archiveOriginalMatched=true
    await btn('项目操作').click()
    await p.getByRole('menuitem',{name:'项目复盘',exact:true}).click()
    await btn('开始复盘').click()
    const review=p.getByRole('dialog',{name:'编辑项目复盘'})
    await review.getByRole('textbox',{name:'实际结果与差异'}).fill(original)
    await shot('07a-编辑复盘',review,btn('保存复盘'))
    await btn('保存复盘').click()
    await review.waitFor({state:'hidden'})
    await shot('07-项目复盘',p.locator('.review-body').getByText(original),btn('编辑复盘'))
    const saved=await f.get(f.route+'/retrospective')
    assert.equal(saved.actual,original)
    assert.equal(saved.published,false)
    results.reviewReadBack=true
    await btn('项目操作').click()
    await p.getByRole('menuitem',{name:'发票与财务',exact:true}).click()
    await shot('08-项目发票',p.getByText('尚无当前可访问的关联发票。'),p.locator('.invoice-links header'))
    await tab('沟通记录').click()
    await btn('查看共享讨论').click()
    await p.locator('.discussion-entry summary').filter({hasText:question}).click()
    await shot('09-共享讨论',p.locator('.discussion-answer'),btn('讨论项目'))
    await btn('讨论项目').click()
    await p.waitForURL(/project=/)
    assert.ok(p.url().includes(f.id))
    await go('/projects/'+f.id+'?step=information')
    await tab('设计与任务').click()
    await btn('进入方案设计对话').click()
    await shot('10-独立方案设计',p.locator('.design-work .design-head'),p.getByRole('link',{name:'返回项目'}))
    await go('/me/projects')
    await shot('11-我的项目',p.locator('.member-project'),p.locator('.member-project header'))
    await btn('查看项目详情').click()
    await p.locator('.project-overview').getByText(/方案与原型/).waitFor()
    await go('/projects/new')
    await shot('12-资料建档',p.locator('.intake input[type=file]').locator('..'),p.locator('.intake footer button:visible'))
    await btn('手工填表').click()
    await shot('13-模板选择',p.locator('.project-template'),btn('使用此模板'))
    await p.locator('.project-template').filter({hasText:'软件开发'}).click()
    await btn('使用此模板').click()
    await shot('14-手工建档',p.locator('.project-editor form'),btn('建立项目'))
    await btn('返回项目列表').click()
    const discard=p.locator('.el-message-box:visible').filter({hasText:'放弃项目修改'})
    await Promise.race([discard.waitFor(),btn('巡检交接平台').waitFor()])
    if(await discard.isVisible()) await discard.getByRole('button',{name:/确定|确认|放弃/}).click()
    await btn('巡检交接平台').click()
    await p.getByTitle('项目操作',{exact:true}).click()
    await p.getByText('编辑项目',{exact:true}).click()
    await shot('15-编辑项目',p.locator('.project-editor form'),btn('保存修改'))
    } catch (error) {
      await p.screenshot({path:path.join(out,'diagnostic.png')})
      console.error(p.url(),(await p.locator('body').innerText()).slice(-1700))
      throw error
    }
  })
  assert.deepEqual((await f.get(f.route+'/execution')).plan,before.plan)
  results.stagePlanUnchanged = true
  results.scenarioPassed = true
}
withIsolatedWorkbench(run,{javaEnv:{MAILUO_SPEECH_COMMAND:'[]',MAILUO_SPEECH_TTS_COMMAND:'[]',MAILUO_SPEECH_PROOFREAD_COMMAND:'[]'}})
  .then(()=>{results.passed=true;results.cleanupPassed=true}).catch(err=>{
    results.passed=!!results.scenarioPassed
    if (results.scenarioPassed) results.cleanupPassed=false
    results.error=err.message; console.error(err);process.exitCode=1
  })
  .finally(()=>fs.writeFileSync(path.join(out,'checks.json'),JSON.stringify(results,null,2)))
