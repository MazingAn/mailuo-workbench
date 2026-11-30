// Isolated actual Vue/audio-worklet regression. ASR uses the real offline Qwen worker.
// The Java draft authorization boundary is covered separately; this fixture never calls business APIs.
import { createServer } from 'vite'
import { spawn } from 'node:child_process'
import { mkdtemp, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { createInterface } from 'node:readline'
const folder = await mkdtemp(join(tmpdir(), 'mailuo-speech-ui-'))
const source = `
import {createApp,ref,h} from 'vue'; import {ElConfigProvider} from 'element-plus'; import zh from 'element-plus/es/locale/lang/zh-cn';
import SpeechInput from '/src/agent/SpeechInput.vue'; import SpeechPlayback from '/src/agent/SpeechPlayback.vue'; import AgentComposer from '/src/agent/AgentComposer.vue'; import '/src/ui/theme.css'; import '/src/ui/admin-theme.css';
const NativeAudio=window.Audio;window.Audio=function(...args){const audio=new NativeAudio(...args);audio.addEventListener('playing',()=>window.__speechPlayed=true);return audio};
window.__TAURI_INTERNALS__={invoke:async(name,args)=>{if(name!=='process_contract_speech'&&name!=='proofread_contract_speech')throw Error('业务API禁止调用');return (await fetch('/__speech',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({name,args})})).json()}};
createApp({setup(){const value=ref('原有手工内容');return()=>h(ElConfigProvider,{locale:zh},{default:()=>h('section',{class:'admin-theme',style:'width:600px;margin:260px auto 0;padding:24px;border:1px solid var(--line);background:var(--surface)'},[h('h3','合同对话 · 语音输入'),h(AgentComposer,{modelValue:value.value,'onUpdate:modelValue':v=>value.value=v,placeholder:'补充合同内容',maxLength:1500},{default:()=>h(SpeechInput,{draftId:'00000000-0000-0000-0000-000000000399',onInsert:text=>value.value+='\\n'+text})}),h('p','识别结果经检查后才放入输入框，不自动发送。'),h(SpeechPlayback,{draftId:'00000000-0000-0000-0000-000000000399',text:'请核对验收日期。'})])})}}).mount('#test');`
const workers = new Map(), waiting = new Map()
function infer(input) {
  const engine=input.operation==='synthesize'?'tts':'asr'
  let worker=workers.get(engine)
  if (!worker) {
    worker = spawn('wsl.exe',['-e','env',engine==='tts'?'MAILUO_SPEECH_DEVICE=cuda:0':'MAILUO_SPEECH_DEVICE=cpu',engine==='tts'?'/mnt/e/AI/tools/mailuo-speech/tts-venv/bin/python':'/mnt/e/AI/tools/mailuo-speech/venv/bin/python','-u','/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py'],{windowsHide:true,stdio:['pipe','pipe','ignore']})
    workers.set(engine,worker)
    createInterface({input:worker.stdout}).on('line',line=>{const next=waiting.get(engine);waiting.delete(engine);try{next?.resolve(JSON.parse(line))}catch(e){next?.reject(e)}})
    worker.on('exit',()=>waiting.get(engine)?.reject(Error('推理进程退出')))
  }
  return new Promise((resolve,reject)=>{waiting.set(engine,{resolve,reject});worker.stdin.write(JSON.stringify(input)+'\n')})
}
const server = await createServer({root:process.cwd(),server:{host:'127.0.0.1',port:58420,strictPort:true,hmr:false},cacheDir:join(folder,'vite'),plugins:[{
  name:'speech-ui-regression',resolveId(id){if(id==='virtual:speech-check')return '\0'+id},load(id){if(id==='\0virtual:speech-check')return source},
  configureServer(server){server.middlewares.use(async(req,res,next)=>{
    if(req.url==='/__speech_ui'){res.setHeader('content-type','text/html;charset=utf-8');return res.end('<!doctype html><html lang="zh-CN"><meta charset="UTF-8"><body><div id="test"></div><script type="module" src="/@id/virtual:speech-check"></script></body></html>')}
    if(req.url!=='/__speech')return next()
    try {
      const chunks=[];for await(const chunk of req)chunks.push(chunk)
      const {name,args}=JSON.parse(Buffer.concat(chunks).toString())
      let result
      if(name==='proofread_contract_speech')result={text:args.text,changed:false,status:'checked'}
      else result=await infer(args.input)
      res.setHeader('content-type','application/json');res.end(JSON.stringify(result))
    } catch(e){res.statusCode=500;res.end(JSON.stringify({error:e.message}))}
  })}
}]})
let chrome,ws,seq=0
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms))
try {
  await server.listen()
  chrome=spawn('C:/Program Files/Google/Chrome/Application/chrome.exe',['--headless=new','--no-first-run','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream',
    '--use-file-for-fake-audio-capture=E:/mailuo-workbench/acceptance/离线语音/2026-11-24/官方中文样例.wav','--window-size=1000,800','--remote-debugging-port=58421','--user-data-dir='+join(folder,'chrome'),'http://127.0.0.1:58420/__speech_ui'],{windowsHide:true,stdio:'ignore'})
  let target
  for(let i=0;i<80&&!target;i++){try{target=(await(await fetch('http://127.0.0.1:58421/json/list')).json()).find(t=>t.url.includes('__speech_ui'))}catch{}if(!target)await pause(200)}
  ws=new WebSocket(target.webSocketDebuggerUrl);await new Promise(resolve=>ws.addEventListener('open',resolve,{once:true}))
  const cdp=(method,params={})=>new Promise((resolve,reject)=>{const id=++seq;const listener=e=>{const result=JSON.parse(e.data);if(result.id===id){ws.removeEventListener('message',listener);result.error?reject(result.error):resolve(result.result)}};ws.addEventListener('message',listener);ws.send(JSON.stringify({id,method,params}))})
  const evaluate=async expression=>(await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true})).result.value
  for(let i=0;i<80;i++){if(await evaluate('!!document.querySelector("[aria-label=语音输入]")'))break;await pause(200)}
  for(let i=0;i<600;i++){if(await evaluate('document.querySelector("[aria-label=语音输入]")?.disabled===false'))break;await pause(200)}
  await evaluate('document.querySelector("[aria-label=语音输入]").click()')
  for(let i=0;i<80;i++){if(await evaluate('!!document.querySelector("[aria-label=停止录音并识别]")'))break;await pause(200)}
  await pause(4200)
  await evaluate('document.querySelector("[aria-label=停止录音并识别]").click()')
  let recognized=''
  for(let i=0;i<500;i++){recognized=await evaluate('document.querySelector(".speech-transcript")?.textContent||""');if(recognized)break;await pause(200)}
  if(!recognized.includes('交易'))throw Error('真实语音识别没有返回预期文字：'+await evaluate('document.body.innerText'))
  const before=await evaluate('document.querySelector("textarea").value')
  if(before!=='原有手工内容')throw Error('识别覆盖了原有文字')
  const png=await cdp('Page.captureScreenshot',{format:'png'});await writeFile(join(folder,'语音确认.png'),Buffer.from(png.data,'base64'))
  await evaluate('[...document.querySelectorAll("button")].find(b=>b.textContent.includes("放入输入框")).click()')
  const after=await evaluate('document.querySelector("textarea").value')
  if(!after.startsWith('原有手工内容\n')||!after.includes('交易'))throw Error('确认后未追加原有文字')
  if(await evaluate('document.documentElement.scrollWidth>innerWidth'))throw Error('页面横向溢出')
  const playBounds=await evaluate('(()=>{const r=[...document.querySelectorAll("button")].find(b=>b.textContent.trim()==="朗读").getBoundingClientRect();return {x:r.x+r.width/2,y:r.y+r.height/2}})()')
  await cdp('Input.dispatchMouseEvent',{type:'mousePressed',...playBounds,button:'left',clickCount:1})
  await cdp('Input.dispatchMouseEvent',{type:'mouseReleased',...playBounds,button:'left',clickCount:1})
  let played=false
  for(let i=0;i<700;i++){played=await evaluate('window.__speechPlayed===true');if(played)break;await pause(200)}
  if(!played)throw Error('真实千问合成没有在浏览器播放：'+await evaluate('document.body.innerText'))
  const report={passed:true,recognized,before,after,realOfflineAsr:true,realQwenTtsPlayback:played,javaAuthorization:'隔离替身，未调用业务API',screenshot:join(folder,'语音确认.png')}
  await writeFile(join(folder,'检查.json'),JSON.stringify(report,null,2));console.log(JSON.stringify(report,null,2))
} finally {ws?.close();chrome?.kill();for(const worker of workers.values())worker.kill();await server.close()}
