import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import fs from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createServer } from '../../frontend/node_modules/vite/dist/node/index.js'
import { chromium } from '../../frontend/node_modules/playwright-core/index.mjs'
import harness from '../verify-sop.cjs'

const root = fileURLToPath(new URL('../../frontend',import.meta.url))
const output = fileURLToPath(new URL('../../acceptance/personal-work-records/2026-12-01/',import.meta.url))
await fs.mkdir(output,{recursive:true})
await harness.withIsolatedWorkbench(async wb => {
  const staff = {personId:'qa-records',username:'qa-records',displayName:'测试员工',password:randomBytes(24).toString('hex')}
  const admin = await wb.login(wb.admin)
  await wb.request('/admin/accounts',{token:admin,data:staff})
  const token = await wb.login(staff)
  const me = await (await wb.request('/me',{token})).json()
  const day = '2026-12-01'
  const projects = ['qa-assigned','qa-hidden'].map((id,index)=>{
    const ownerId=index===0?me.employeeId:'another-employee'
    const name=index===0?'设备验收项目':'未参与的项目'
    const information={version:0,name,organizationId:'qa',ownerId,customerId:null,templateId:'general',
      templateVersion:1,status:'ACTIVE',values:{quote:'qa-private-amount'},required:{},customFields:[]}
    const data={id,version:1,information,template:{id:'general',version:1,name:'通用',fields:[],phases:['验收'],knowledgeSections:[]},
      contracts:[],createdBy:'qa',createdAt:'2026-12-01T00:00:00Z',updatedAt:'2026-12-01T00:00:00Z'}
    return {_id:id,version:1,organizationId:'qa',ownerId,nameKey:name,contractIds:[],data:JSON.stringify(data)}
  })
  wb.mongoFixture('db.projects.insertMany('+JSON.stringify(projects)+')')
  const visible=await (await wb.request('/me/projects',{token})).json()
  assert.deepEqual(visible.items.map(item=>item.id),['qa-assigned'])
  assert.ok(!JSON.stringify(visible).includes('qa-private-amount'))
  await wb.request('/projects/qa-assigned',{token,expected:[404]})
  const cache = await fs.mkdtemp(path.join(os.tmpdir(),'mailuo-work-records-vite-'))
  const server = await createServer({root, configFile:path.join(root,'vite.config.ts'),cacheDir:cache,
    server:{port:0,host:'127.0.0.1',strictPort:false,hmr:false},logLevel:'error'})
  let browser
  try {
    await server.listen()
    const base = 'http://127.0.0.1:'+server.httpServer.address().port
    browser = await chromium.launch({channel:'msedge',headless:true})
    const page = await browser.newPage({viewport:{width:1440,height:900}})
    const errors = []
    page.on('pageerror',e=>errors.push(e.message))
    // Browser transport adapter; the personal record commands read/write the isolated Java HTTP service.
    await page.exposeFunction('qaInvoke',async (cmd,args) => {
      if (cmd === 'current_session') return me
      if (cmd === 'read_crm_context') return {readableOrganizations:[],customerScopes:{}}
      if (cmd !== 'project_request') return []
      const {operation,id,input,after} = args.request
      let response
      if (operation === 'mine') response=await wb.request('/me/projects?after='+encodeURIComponent(after??''),{token})
      else if (operation === 'work-record-week') response=await wb.request('/me/work-records?day='+input.day,{token})
      else if (operation === 'work-record-draft') response=await wb.request('/me/work-records/draft?day='+input.day,{token})
      else if (operation === 'work-record-save') response=await wb.request('/me/work-records/'+id,{token,data:input,method:'PUT'})
      else return []
      return response.json()
    })
    await page.addInitScript(()=>{ window.__TAURI_INTERNALS__={invoke:(cmd,args)=>window.qaInvoke(cmd,args)} })
    await page.goto(base+'/#/me/work-records')
    await page.locator('#work-records-title').waitFor()
    await page.getByLabel('选择周内日期').fill(day)
    const dialog=page.getByRole('dialog')
    const open=async name=>{await page.getByRole('button',{name,exact:true}).click();await dialog.waitFor()}
    const save=async()=>{await dialog.getByRole('button',{name:'保存',exact:true}).click();await dialog.waitFor({state:'hidden'})}
    await open('新增工时')
    await dialog.getByLabel('事项').fill('验收清单复核')
    await dialog.getByLabel('补充说明').fill('记录核对结果')
    await dialog.getByRole('combobox').click()
    await page.getByRole('option',{name:'设备验收项目',exact:true}).click()
    await save()
    await page.getByText('验收清单复核',{exact:true}).waitFor()
    assert.equal((await (await wb.request('/me/work-records?day='+day,{token})).json()).hours[0].projectId,'qa-assigned')
    await page.getByRole('button',{name:'成长记录',exact:true}).click()
    await open('新增成长记录')
    await dialog.getByLabel('事项').fill('掌握联调方法')
    await save()
    await page.getByRole('button',{name:'个人 OKR',exact:true}).click()
    await open('新增个人 OKR')
    await dialog.getByLabel('目标',{exact:true}).fill('完成交付验收')
    await dialog.getByRole('textbox',{name:'关键结果 1'}).fill('通过三项联调测试')
    await dialog.getByLabel('进度 %').fill('60')
    await save()
    await page.getByText('通过三项联调测试 · 60%').waitFor()
    await page.getByRole('button',{name:'周报',exact:true}).click()
    await open('写周报')
    await dialog.getByRole('button',{name:'从本周工时和成长记录生成草稿'}).click()
    const body=dialog.getByLabel('周报正文')
    await page.waitForFunction(()=>document.querySelector('#personal-record-form textarea')?.value.includes('掌握联调方法'))
    const draft=await body.inputValue()
    assert.match(draft,/验收清单复核/)
    assert.equal((await (await wb.request('/me/work-records?day='+day,{token})).json()).report,null)
    await body.fill(draft+'\n已人工核对。')
    await dialog.getByRole('button',{name:'关闭',exact:true}).last().click()
    await open('写周报')
    assert.match(await body.inputValue(),/已人工核对/)
    const metrics=[]
    for (const [width,height] of [[1440,900],[530,740],[1000,420]]) {
      await page.setViewportSize({width,height})
      await body.scrollIntoViewIfNeeded()
      const footer=await dialog.getByRole('button',{name:'保存'}).boundingBox()
      assert.ok(footer && footer.y>=0 && footer.y+footer.height<=height)
      const layout=await dialog.evaluate(e=>({horizontal:e.scrollWidth-e.clientWidth,
        overflow:e.querySelector('.el-dialog__body').scrollHeight-e.querySelector('.el-dialog__body').clientHeight}))
      assert.ok(layout.horizontal<=1)
      metrics.push({width,height,footerY:footer.y,...layout})
      await page.screenshot({path:path.join(output,'week-'+width+'x'+height+'.png')})
    }
    await save()
    await page.reload()
    await page.getByRole('button',{name:'周报',exact:true}).click()
    await page.getByLabel('选择周内日期').fill(day)
    await page.getByText(/已人工核对。/).waitFor()
    assert.equal((await (await wb.request('/me/work-records?day='+day,{token:admin})).json()).report,null)
    assert.deepEqual(errors,[])
    await fs.writeFile(path.join(output,'browser.json'), JSON.stringify({transport:'浏览器命令适配至隔离 Java HTTP',metrics,errors},null,2))
    console.log('通过本人项目投影与工时关联、OKR、成长记录、周报草稿、关闭恢复、保存回读及三种窗口检查。')
  } finally {
    if (browser) await browser.close()
    await server.close()
    await fs.rm(cache,{recursive:true,force:true,maxRetries:5,retryDelay:100})
  }
},{javaEnv:{MAILUO_SPEECH_COMMAND:'[]',MAILUO_SPEECH_TTS_COMMAND:'[]',MAILUO_SPEECH_PROOFREAD_COMMAND:'[]'}})
