'use strict'
const assert=require('node:assert/strict')
const path=require('node:path')
const os=require('node:os')
const net=require('node:net')
const {spawn,spawnSync}=require('node:child_process')
const {once}=require('node:events')
const {setTimeout:delay}=require('node:timers/promises')
const {chromium}=require(path.join(os.homedir(),'.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'))

async function native(base,scratch,run){
  const probe=net.createServer().listen(0,'127.0.0.1')
  await once(probe,'listening')
  const port=probe.address().port
  await new Promise(resolve=>probe.close(resolve))
  const executable=process.env.MAILUO_UI_CLIENT
  const app=spawn(executable,[],{cwd:path.dirname(executable),windowsHide:true,stdio:['ignore','pipe','pipe'],env:{
    ...process.env,MAILUO_SERVER_URL:base,WEBVIEW2_USER_DATA_FOLDER:path.join(scratch,'webview'),
    WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS:'--remote-debugging-address=127.0.0.1 --remote-debugging-port='+port+' --disable-background-timer-throttling'}})
  const exit=once(app,'exit')
  let stderr='',stopping=false,browser
  app.stderr.on('data',chunk=>stderr=(stderr+chunk).slice(-10000))
  app.stdout.resume()
  app.once('exit',(code,signal)=>{if(!stopping)console.error('隔离 EXE 提前退出',code,(code>>>0).toString(16),signal,stderr)})
  try{
    for(let i=0;i<100;i++){
      assert.equal(app.exitCode,null)
      try{if((await(await fetch('http://127.0.0.1:'+port+'/json/list')).json()).some(t=>t.type==='page'))break}catch{}
      await delay(200)
    }
    browser=await chromium.connectOverCDP('http://127.0.0.1:'+port)
    const p=browser.contexts()[0].pages()[0]
    const errors=[]
    p.on('pageerror',e=>errors.push(e.message))
    p.setDefaultTimeout(12000)
    await run(p)
    assert.deepEqual(errors,[])
  }finally{
    stopping=true
    if(app.exitCode===null&&!app.signalCode){spawnSync('taskkill.exe',['/PID',String(app.pid),'/T','/F'],{windowsHide:true,stdio:'ignore'});await exit}
    if(browser)await browser.close().catch(()=>{})
    await delay(1200)
  }
}
module.exports={native}
