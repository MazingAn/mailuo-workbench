'use strict'

const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const {randomUUID, randomBytes, createHash} = require('node:crypto')
const {withIsolatedWorkbench} = require('../verify-sop.cjs')
const {native} = require('../../frontend/design-review/2026-11-25/checks/projects-live.cjs')
const {withLocalModel} = require('./local-model.cjs')

const root = path.resolve(__dirname,'../..')
const evidence = path.join(root,'acceptance','project-intake',new Date().toISOString().replace(/[:.]/g,'-'))
fs.mkdirSync(evidence,{recursive:true})
process.env.MAILUO_UI_CLIENT ||= path.join(root,'frontend/src-tauri/target/release/mailuo-workbench-desktop.exe')
const calls = [], results = []
function pass(name) { results.push(name); console.log('通过 '+name) }
async function shot(page,name) { await page.screenshot({path:path.join(evidence,name+'.png'),scale:'css'}) }
const button = (p,name)=>p.getByRole('button',{name,exact:true})
async function enter(p,account) {
  await p.locator('#username').fill(account.username)
  await p.locator('#password').fill(account.password)
  await button(p,'登录').click()
  await p.locator('#workspace-navigation').waitFor()
  await p.evaluate(()=>location.hash='/my-workbench')
}
const material='项目名称：夜班检修交接\n项目目标：让夜班发现的故障在白班得到复核。\n范围与边界：只覆盖甲车间。\n交付一份夜班交接表。先登记设备编号和故障现象。用三份样例核对设备编号均可查回。'
const note='试点现场只有两台终端，保留原件供交接。'
function projectSheet() {
  const {zipSync,strToU8}=require(require.resolve('fflate',{paths:[path.join(root,'frontend')]}))
  const parts={
    '_rels/.rels':'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml" Id="book"/></Relationships>',
    'xl/workbook.xml':'<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="立项编号" sheetId="1" r:id="s1"/></sheets></workbook>',
    'xl/_rels/workbook.xml.rels':'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml" Id="s1"/></Relationships>',
    'xl/worksheets/sheet1.xml':'<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>已知合同编号</t></is></c><c r="B1" t="inlineStr"><is><t>QA-517</t></is></c></row></sheetData></worksheet>',
    '[Content_Types].xml':'<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>'
  }
  return Buffer.from(zipSync(Object.fromEntries(Object.entries(parts).map(([k,v])=>[k,strToU8(v)]))))
}
async function nativeWithLostReceipt(wb,run) {
  const http=require('node:http')
  let lost=false
  const proxy=http.createServer((req,res)=>{
    const upstream=http.request(new URL(req.url,wb.base),{method:req.method,headers:req.headers},response=>{
      if (!lost && req.method==='POST' && /\/projects\/[a-f0-9-]+\/materials$/.test(req.url) && response.statusCode===200) {
        lost=true;response.resume()
        res.writeHead(503,{'Content-Type':'application/json'})
        res.end(JSON.stringify({code:'QA_LOST_RECEIPT',message:'测试模拟归档回执丢失'}));return
      }
      res.writeHead(response.statusCode,response.headers);response.pipe(res)
    })
    upstream.on('error',()=>res.destroy());req.pipe(upstream)
  })
  await new Promise(resolve=>proxy.listen(0,'127.0.0.1',resolve))
  try {
    await native('http://127.0.0.1:'+proxy.address().port,wb.scratch,run)
    assert.ok(lost)
  } finally {proxy.closeAllConnections();await new Promise(resolve=>proxy.close(resolve))}
}

async function verify(wb,baseUrl) {
  assert.equal(new URL(wb.base).hostname,'127.0.0.1')
  assert.notEqual(new URL(wb.base).port,'8080')
  const token=await wb.login(wb.admin)
  const post=(route,data,method='POST')=>wb.request(route,{token,data,method})
  const get=async(route,actor)=>(await wb.request(route,{token:actor})).json()
  const org='qa-intake'
  await post('/admin/organizations',{id:org,displayName:'项目试点部'})
  const roles=[
    ['dev','架构师',['projects.read','projects.manage','knowledge.read','knowledge.manage']],
    ['sales','商务专员',['projects.read']],
    ['finance','会计',['finance.reconcile','invoices.read']],
  ]
  const accounts={}
  for (const [id,name,permissions] of roles) {
    const a={username:'qa-'+id,password:randomBytes(24).toString('hex')}
    accounts[id]=a
    await post('/admin/positions',{id,displayName:name,organizationId:org})
    await post('/admin/accounts',{...a,personId:a.username,displayName:name,profile:{homeOrganizationId:org}})
    await post('/admin/appointments',{personId:a.username,positionId:id,effectiveFrom:'2020-01-01T00:00:00Z'})
    await post('/admin/access/roles',{id,name,version:0,enabled:true,permissions})
    await post('/admin/access/grants',{personId:a.username,roleId:id,scope:'DEPARTMENT',organizationIds:[org]})
  }
  await post('/admin/crm/positions/sales',{version:0,capabilities:['CUSTOMER_MAINTAINER']},'PUT')
  await post('/admin/models/save',{id:'qa-model',name:'项目提取',baseUrl,model:'qa-contract',apiKey:'qa-only',enabled:true,version:0,inputPrice:0,outputPrice:0,currency:'CNY',maxOutput:2200})
  await post('/admin/models/default',{routeId:'qa-model'},'PUT')
  await post('/admin/models/allowances',{personId:accounts.dev.username,routeId:'qa-model',dailyLimit:250000,enabled:true})
  const developer=await wb.login(accounts.dev)
  let recordedNote=note
  const sheet=projectSheet()
  const sample=path.join(root,'acceptance','离线语音','2026-11-24','官方中文样例.wav')
  const useVoice=fs.existsSync(sample)
  if (useVoice) {
    const device=path.join(wb.scratch,'input.wav')
    fs.copyFileSync(sample,device)
    process.env.MAILUO_UI_BROWSER_ARGUMENTS='--use-fake-ui-for-media-stream --use-fake-device-for-media-stream --use-file-for-fake-audio-capture="'+device+'"'
  }
  if (useVoice) {
    const deadline=Date.now()+180000
    let state=''
    do {
      const response=await wb.request('/speech',{token:developer,data:{operation:'status'}})
      state=(await response.json()).recognition?.state
      if (state!=='ready') await new Promise(resolve=>setTimeout(resolve,2000))
    } while (state!=='ready' && Date.now()<deadline)
    assert.equal(state,'ready','测试账套 ASR 未完成预热')
  }
  await nativeWithLostReceipt(wb,async p=>{
    try {
      await enter(p,accounts.dev)
      await p.getByRole('link',{name:'研发流程设计'}).waitFor()
      await shot(p,'01-engineering')
      await p.getByRole('link',{name:'从资料新建项目'}).click()
      await p.getByRole('textbox',{name:'项目说明'}).fill(note)
      if(useVoice) {
        await button(p,'语音补充').click()
        await p.locator('.speech-input.is-recording').waitFor()
        await new Promise(resolve=>setTimeout(resolve,6500))
        await button(p,'完成录入').click()
        await p.waitForFunction(n=>document.querySelector('.intake textarea').value.length>n,note.length,{timeout:160000})
        recordedNote=await p.getByRole('textbox',{name:'项目说明'}).inputValue()
        assert.match(recordedNote,/交易/)
        pass('WebView 输入预录中文音频，服务端 ASR 转写并追加到原说明')
      }
      await p.getByLabel('添加建档资料',{exact:true}).setInputFiles([{name:'交接需求.md',mimeType:'text/markdown',buffer:Buffer.from(material)},
        {name:'立项编号.xlsx',mimeType:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',buffer:sheet}])
      await p.getByText('录入已保存在本机，可退出后继续',{exact:true}).waitFor()
      await p.reload()
      const editor=p.getByRole('textbox',{name:'项目说明'})
      await editor.waitFor()
      assert.equal(await editor.inputValue(),recordedNote)
      await button(p,'移除 交接需求.md').waitFor()
      const pixels=await p.evaluate(()=>{
        const canvas=document.createElement('canvas')
        canvas.width=1000;canvas.height=160
        const ctx=canvas.getContext('2d')
        ctx.fillStyle='white';ctx.fillRect(0,0,1000,160);ctx.fillStyle='black';ctx.font='44px Microsoft YaHei'
        ctx.fillText('验收方式：核对三份交接清单',30,90)
        return canvas.toDataURL('image/png').split(',')[1]
      })
      const meta=Buffer.from(JSON.stringify({filename:'验收扫描.png'}))
      const size=Buffer.alloc(4);size.writeInt32BE(meta.length)
      const ocr=await fetch(wb.base+'/api/v1/projects/intake/preview',{method:'POST',
        headers:{Authorization:'Bearer '+developer,'Content-Type':'application/octet-stream'},body:Buffer.concat([size,meta,Buffer.from(pixels,'base64')]),signal:AbortSignal.timeout(120000)})
      assert.equal(ocr.status,200)
      assert.match((await ocr.json()).text,/交接清单/)
      pass('真实 OCR 从测试扫描图中读出验收条款')
      await shot(p,'02-restored-input');pass('重开录入页恢复说明和待传文件')
      await button(p,'提取并建立项目').click()
      await p.getByText(/项目档案已保存，资料尚待归档/).waitFor({timeout:170000})
      await shot(p,'03-recoverable')
      await p.reload()
      await button(p,'继续完成建档').click()
      pass('原件已写入后模拟回执丢失，重开后继续同一笔建档')
      await p.waitForURL(/projects\/[0-9a-f-]{36}/,{timeout:170000})
      await p.getByRole('heading',{name:'夜班检修交接',exact:true}).waitFor()
      await p.getByText('让夜班发现的故障在白班得到复核。',{exact:true}).first().waitFor()
      await shot(p,'03-project-record')
      const list=await get('/projects',developer)
      assert.equal(list.items.length,1)
      const id=list.items[0].id
      const docs=await get('/projects/'+id+'/materials',developer)
      assert.equal(docs.length,3)
      assert.equal((await get('/projects/'+id,developer)).project.information.values.contractNumber,'QA-517')
      for(const [name,content] of [['交接需求.md',material],['建档说明.txt',recordedNote],['立项编号.xlsx',sheet]]) {
        const doc=docs.find(d=>d.filename===name)
        const response=await wb.request('/projects/'+id+'/materials/'+doc.id+'/original',{token:developer})
        assert.deepEqual(Buffer.from(await response.arrayBuffer()),Buffer.from(content))
      }
      pass('Excel 合同编号已提取，三份建档来源与提交内容逐字节一致')
      await p.getByRole('tab',{name:'设计与任务'}).click()
      await button(p,'打开方案文档').click();await button(p,'从项目资料填入').click()
      await button(p,'交接需求.md').click()
      await p.getByText('已填入原文，可编辑后保存',{exact:true}).waitFor()
      await button(p,'编辑正文').click()
      assert.equal(await p.getByRole('textbox',{name:'设计正文'}).inputValue(),material)
      await button(p,'保存并拆解').click()
      await button(p,'确认创建任务').first().waitFor({timeout:120000})
      await shot(p,'04-task-proposal')
      await button(p,'确认创建任务').first().click()
      await button(p,'办理任务').first().waitFor()
      await button(p,'返回方案').click()
      const savedLocation=await p.evaluate(()=>location.hash)
      await p.locator('.mw-account').click()
      await p.getByText('退出登录',{exact:true}).click()
      await enter(p,accounts.dev)
      await p.evaluate(hash=>location.hash=hash,savedLocation)
      await p.getByRole('button',{name:/^研发任务/}).click()
      await button(p,'办理任务').first().waitFor()
      await shot(p,'05-saved-task')
      const design=await get('/projects/'+id+'/design-work',developer)
      assert.equal(design.tasks.length,1)
      assert.equal(design.tasks[0].ownerId,accounts.dev.username)
      assert.match(design.tasks[0].criterion,/三份样例/)
      assert.match(design.tasks[0].guidance,/设备编号/)
      pass('设计取自归档原件，一次保存并拆解，任务负责人和验收原句重登后与后台一致')
      await button(p,'返回方案').click()
      await p.getByRole('link',{name:'返回项目',exact:true}).click()
      await p.getByRole('tab',{name:'项目知识库',exact:true}).click()
      const source=p.getByRole('row').filter({hasText:'交接需求.md'})
      await source.getByRole('button',{name:'查看摘要'}).click()
      await p.getByRole('heading',{name:'正文节选'}).waitFor()
      await shot(p,'05-original-after-signin')
      await p.keyboard.press('Escape')
      const requestId=randomUUID(), route='/projects/'+id+'/materials'
      const metadata=Buffer.from(JSON.stringify({filename:'重试.txt',title:'回执重试',section:'overview',tags:[],requestId}))
      const header=Buffer.alloc(4);header.writeInt32BE(metadata.length)
      const send=(body,expected)=>wb.request(route,{token:developer,bytes:Buffer.concat([header,metadata,Buffer.from(body)]),expected})
      const first=await (await send('回执')).json(),again=await (await send('回执')).json()
      assert.equal(first.id,again.id)
      await send('其他内容',[409])
      assert.equal((await get(route,developer)).length,4)
      pass('归档回执重放无重复，同请求改内容遭拒')
    } catch(e) {await shot(p,'failure-dev');throw new Error(e.message+' '+(await p.locator('body').innerText()).slice(-1400),{cause:e})}
  })
  for (const role of ['sales','finance']) await native(wb.base,wb.scratch,async p=>{
    await enter(p,accounts[role])
    const link=p.getByRole('navigation',{name:'岗位业务组件'}).getByRole('link',{name:role==='sales'?'客户访谈':'导入银行流水',exact:true})
    await link.waitFor()
    assert.equal(await p.getByRole('link',{name:'从资料新建项目',exact:true}).count(),0)
    await shot(p,'06-'+role)
    await link.click()
    if (role==='finance') await p.getByRole('dialog').waitFor()
    else await p.waitForURL(/interview/)
    await shot(p,'07-'+role+'-action')
    pass(role==='finance'?'财务从岗位直接进入流水导入，未入账':'商务从岗位直接进入客户访谈')
  })
  assert.ok(calls.some(c=>c.status===200 && c.text?.includes('tasks')))
}
withLocalModel(url=>withIsolatedWorkbench(wb=>verify(wb,url),{javaEnv:{MAILUO_SPEECH_COMMAND:JSON.stringify(['wsl.exe','--cd','/','-e','env','MAILUO_SPEECH_DEVICE=cpu','/mnt/e/AI/tools/mailuo-speech/venv/bin/python','-u','/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py']),MAILUO_SPEECH_TTS_COMMAND:'[]',MAILUO_SPEECH_PROOFREAD_COMMAND:'[]'}}),calls)
  .catch(e=>{console.error(e.message);process.exitCode=1})
  .finally(()=>{fs.writeFileSync(path.join(evidence,'results.json'),JSON.stringify({passed:!process.exitCode,results,calls,
    clientSha256:createHash('sha256').update(fs.readFileSync(process.env.MAILUO_UI_CLIENT)).digest('hex')},null,2));console.log(evidence)})
