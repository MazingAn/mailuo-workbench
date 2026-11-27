
import {spawn} from 'node:child_process'
import {readFile,mkdtemp,writeFile} from 'node:fs/promises'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {pathToFileURL} from 'node:url'
let source=await readFile(new URL('./workspace-fixture.js',import.meta.url),'utf8')
const modeOnly=process.argv.includes('--contract-modes')
if(modeOnly)source=await readFile(new URL('./contract-mode-fixture.js',import.meta.url),'utf8')
const featureOnly=process.argv.includes('--remaining-items')
if(featureOnly)source=await readFile(new URL('./remaining-items-fixture.js',import.meta.url),'utf8')
const contractOnly=process.argv.includes('--contract-only')
if(contractOnly){
  const end=source.indexOf("  await router.push({name:'people'})")
  if(end<0)throw Error('Contract fixture boundary missing')
  source=source.slice(0,end)+"  document.body.dataset.result='passed'\n})().catch(e=>document.body.dataset.result=e?.message||String(e))"
}

const pdf=await readFile(process.env.MAILUO_UI_PDF || 'E:/mailuo-workbench/data/originals/5554899e336e4e4acb3ef522b5f60035437cf27d3c2903a0d0f961eaf00c4b7f')

function makeTextPdf(){
  const text='BT /F1 16 Tf 40 730 Td (The total contract price is 1280000 CNY.) Tj ET'
  const objects=['<< /Type /Catalog /Pages 2 0 R >>','<< /Type /Pages /Kids [3 0 R] /Count 1 >>','<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>','<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>','<< /Length '+text.length+' >>\nstream\n'+text+'\nendstream']
  let pdf='%PDF-1.4\n';const offsets=[0]
  objects.forEach((value,i)=>{offsets.push(pdf.length);pdf+=(i+1)+' 0 obj\n'+value+'\nendobj\n'})
  const xref=pdf.length
  pdf+='xref\n0 6\n0000000000 65535 f \n'+offsets.slice(1).map(value=>String(value).padStart(10,'0')+' 00000 n \n').join('')+'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n'+xref+'\n%%EOF'
  return Buffer.from(pdf,'ascii')
}
const textPdf=makeTextPdf()

const {createServer}=await import(pathToFileURL(join(process.cwd(),'node_modules/vite/dist/node/index.js')))
const plugin={name:'contract-workspace-check',configureServer(vite){vite.middlewares.use(async(req,res,next)=>{
  const path=new URL(req.url,'http://localhost')
  if(path.pathname==='/__workspace_check'){
    res.setHeader('Content-Type','text/html; charset=utf-8')
    return res.end('<!doctype html><style>body{margin:0}#test{height:100vh}</style><div id="test" class="admin-theme"></div><script type="module" src="/@id/virtual:workspace-fixture"></script>')
  }
  if(path.pathname==='/__pdf_length')return res.end(String((path.searchParams.get('text')==='1'?textPdf:pdf).length))
  if(path.pathname==='/__pdf_range')return res.end((path.searchParams.get('text')==='1'?textPdf:pdf).subarray(Number(path.searchParams.get('begin')),Number(path.searchParams.get('end'))))
  if(path.pathname==='/__schedule'){
    const input=[]
    for await(const chunk of req)input.push(chunk)
    const data = await new Promise((ok,fail)=>{
      const child=spawn(process.env.MAILUO_FIXTURE_JAVA,['--class-path',process.env.MAILUO_FIXTURE_CP,join(process.cwd(),'design-review/2026-11-24/checks/AgentDialogueSchedule.java')],{windowsHide:true})
      const chunks=[], errors=[]
      child.stdout.on('data', chunk=>chunks.push(chunk))
      child.stderr.on('data', chunk=>errors.push(chunk))
      child.on('error',fail)
      child.on('close', code=>code ? fail(Error(Buffer.concat(errors).toString())) : ok(Buffer.concat(chunks)))
      child.stdin.end(Buffer.concat(input))
    }).catch(error=>{console.error(error.message);res.statusCode=500;return Buffer.from('{}')})
    res.setHeader('content-type','application/json')
    return res.end(data)
  }
  next()
})},resolveId(id){if(id==='virtual:workspace-fixture')return '\0'+id},load(id){if(id==='\0virtual:workspace-fixture')return source}}
const folder=await mkdtemp(join(tmpdir(),'mailuo-workspace-ui-'))
const port=58410
const debug=58411
const url='http://127.0.0.1:'+port+'/__workspace_check'
const server=await createServer({ root:process.cwd(),plugins:[plugin],optimizeDeps:{noDiscovery:true,include:['vue','vue-router','element-plus','@element-plus/icons-vue','lucide-vue-next','dayjs','dayjs/locale/zh-cn','element-plus/es/locale/lang/zh-cn']},server:{port,host:'127.0.0.1',strictPort:true,hmr:false},cacheDir:join(folder,'vite') })
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms))
let chrome, ws, seq=0
try{
  await server.listen()
  chrome=spawn('C:/Program Files/Google/Chrome/Application/chrome.exe',['--headless=new','--no-first-run','--window-size=1440,880',
    '--remote-debugging-port='+debug,'--user-data-dir='+join(folder,'chrome'),url],{stdio:'ignore',windowsHide:true})
  let target
  for(let i=0;!target&&i<100;i++){
    try{target=(await (await fetch('http://127.0.0.1:'+debug+'/json/list')).json()).find(t=>t.url===url)}catch{}
    if(!target)await pause(140)
  }
  if(!target)throw Error('Chrome unable to load fixture')
  ws=new WebSocket(target.webSocketDebuggerUrl)
  await new Promise((resolve,reject)=>{ws.addEventListener('open',resolve,{once:true});ws.addEventListener('error',reject,{once:true})})
  function cdp(method,params={}){
    const id=++seq
    return new Promise((resolve,reject)=>{
      const listen=e=>{const data=JSON.parse(e.data);if(data.id===id){ws.removeEventListener('message',listen);data.error?reject(data.error):resolve(data.result)}}
      ws.addEventListener('message',listen)
      ws.send(JSON.stringify({id,method,params}))
    })
  }
  await cdp('Runtime.enable');ws.addEventListener('message',event=>{const value=JSON.parse(event.data);if(value.method==='Runtime.exceptionThrown')console.log(value.params.exceptionDetails.exception?.description||value.params.exceptionDetails.text)})
  const evaluate=async expression=>(await cdp('Runtime.evaluate',{expression,returnByValue:true})).result.value
  await cdp('Emulation.setDeviceMetricsOverride',{width:989,height:1162,deviceScaleFactor:1,mobile:false})
  const stages=['open-calendar','calendar-zh','inline-actual','focus','technical','review-identity','wide','narrow','before','impact','select-zh','employees','employee-detail','ledger','manual','organization','positions','appointments','crm','access','models','account-info','account','employee-access','short-table','evidence-text']
  if(modeOnly)stages.splice(0,stages.length,'mode-business','mode-conversation','mode-registered','mode-permission')
  if(featureOnly)stages.splice(0)
  if(contractOnly)stages.splice(stages.indexOf('select-zh'))
  for(let i=0;i<400;i++){
    const status=await evaluate('JSON.stringify({result:document.body?.dataset.result,stage:document.body?.dataset.stage})')
    const state=JSON.parse(status||'{}')
    if(state.result==='passed'){console.log(modeOnly ? '通过：合同双模式、同一草稿与原件、保存失败拦截、会话恢复、登记关联与权限提示。' : featureOnly ? '通过：员工文件分批预检、确认提交、错误隔离、日期处理及扫描原文坐标高亮。' : '通过：实际 Vue 页面、卡内补录、中文组件、原文定位、Java 日期重算、会话恢复、权限菜单及分页滚动。');break}
    if(state.result) {
  const diagnostic = await evaluate('JSON.stringify([...document.querySelectorAll(".chat-thread,.contract-original-panel,canvas")].map(e=>[e.className,e.getBoundingClientRect().width,e.getBoundingClientRect().height,e.width,e.height]))')
  const png=await cdp('Page.captureScreenshot',{format:'png'})
  const fail=join(folder,'failure.png');await writeFile(fail,Buffer.from(png.data,'base64'));console.log(fail,diagnostic)
  throw Error(state.result)
}
    if(stages.length && state.stage===stages[0]){
      if(state.stage==='open-calendar'){const rect=JSON.parse(await evaluate('JSON.stringify(window.__signedBounds)'));const x=rect.x+rect.width/2,y=rect.y+rect.height/2;await cdp('Input.dispatchMouseEvent',{type:'mousePressed',x,y,button:'left',clickCount:1});await cdp('Input.dispatchMouseEvent',{type:'mouseReleased',x,y,button:'left',clickCount:1})}
      await pause(450)
      const png=await cdp('Page.captureScreenshot',{format:'png'})
      const file=join(folder,state.stage+'.png')
      await writeFile(file,Buffer.from(png.data,'base64'))
      console.log(file)
      console.log(await evaluate("JSON.stringify({stage:document.body.dataset.stage,viewport:[innerWidth,innerHeight],overflow:document.documentElement.scrollWidth>innerWidth,sidebar:document.querySelector('.mw-sidebar')?.getBoundingClientRect().width,headers:document.querySelectorAll('.contract-working-toolbar').length,sidebars:document.querySelectorAll('.agent-conversation-list').length})"))
      if(state.stage==='employees')console.log(await evaluate("JSON.stringify([...document.querySelectorAll('.admin-pagination-controls,.admin-page-size,.el-pagination,.admin-department .el-select__placeholder')].map(e=>({class:e.className,txt:e.textContent,display:getComputedStyle(e).display,rect:e.getBoundingClientRect().toJSON(),color:getComputedStyle(e).color})))"))
      stages.shift()
      if(state.stage==='short-table')await cdp('Emulation.setDeviceMetricsOverride',{width:989,height:1162,deviceScaleFactor:1,mobile:false})
      if(state.stage==='employee-access')await cdp('Emulation.setDeviceMetricsOverride',{width:989,height:560,deviceScaleFactor:1,mobile:false})
      if(state.stage==='wide')await cdp('Emulation.setDeviceMetricsOverride',{width:800,height:760,deviceScaleFactor:1,mobile:false})
      if(state.stage==='narrow')await evaluate('window.continueFixture();true')
      else if(state.stage==='before'){
        await cdp('Emulation.setDeviceMetricsOverride',{width:989,height:1162,deviceScaleFactor:1,mobile:false})
        await evaluate('window.continueFixture();true')
      } else await evaluate('window.continueFixture();true')
    }
    if(i===399){console.log(await evaluate('JSON.stringify({dataset:document.body.dataset,text:document.body.innerText.slice(-2500)})'));const png=await cdp('Page.captureScreenshot',{format:'png'});await writeFile(join(folder,'stalled.png'),Buffer.from(png.data,'base64'));console.log(join(folder,'stalled.png'));throw Error('Fixture stalled')}
    await pause(160)
  }
}finally{ws?.close();chrome?.kill();await server.close()}

