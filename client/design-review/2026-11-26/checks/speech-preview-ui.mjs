// 真实Vue/AudioWorklet，受控设备和IPC；验证预览、取消与恢复交互，不冒充实体扬声器试听。
import assert from 'node:assert/strict'
import {createServer} from 'vite'
import {createRequire} from 'node:module'
import {homedir,tmpdir} from 'node:os'
import {join} from 'node:path'
import {writeFile} from 'node:fs/promises'
import {fileURLToPath} from 'node:url'
const {chromium}=createRequire(import.meta.url)(join(homedir(),'.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright'))
const source=`import{createApp,h}from'vue';import{createRouter,createMemoryHistory,RouterView}from'vue-router';import Page from'/src/ui/SpeechConfigurationPage.vue';import'/src/ui/theme.css';import'/src/ui/admin-theme.css';
const text='这是独立试听测试，选择的音色不用保存。';const current={id:'qwen3-vivian-workplace-v1',speaker:'vivian',label:'Vivian · 明亮女声',version:1,instruction:'style'};
window.__qa={calls:[],current,state:'ready',jobs:new Map(),fail:0};const pause=ms=>new Promise(r=>setTimeout(r,ms));const pcm=btoa(String.fromCharCode(...new Uint8Array(9600)));
window.__TAURI_INTERNALS__={transformCallback:()=>1,unregisterCallback:()=>{},invoke:async(name,args)=>{
 const q=__qa;q.calls.push({name,args});
 if(name==='process_speech'){if(args.input.operation==='status')return{synthesis:{state:q.state,configured:true}};if(args.input.operation==='warmup-tts')return new Promise(resolve=>q.resolveWarm=()=>{q.state='ready';resolve({ready:true})});throw Error('不应走普通语音提交：'+args.input.operation)};
 if(name==='stream_speech_preview'){
  if(q.previewDenied)throw{status:403,message:'当前没有语音配置权限'};
  const job={cancelled:false,release:undefined};q.jobs.set(args.requestId,job);const profile='qwen3-'+args.speaker+'-preview-v1';let frames=0;
  for(let i=0;i<3;i++){await pause(100);if(job.cancelled)break;args.onFrame.onmessage({done:false,pcm,sequence:i,sampleRate:24000,voiceProfile:profile});frames++;if(q.holdPreview&&frames===1)await new Promise(resolve=>job.release=resolve)}
  const done=job.cancelled?{done:true,cancelled:true}:{done:true,voiceProfile:profile,frames,samples:frames*4800,generationSessions:1,textComplete:true,textCharacters:[...text].length};args.onFrame.onmessage(done);q.jobs.delete(args.requestId);return done;
 }
 if(name==='speech_voice_configuration'){
  if(args.operation==='cancel-preview'){const job=q.jobs.get(args.input.requestId);if(job){job.cancelled=true;job.release?.()}return{cancelled:!!job}}
  if(args.operation==='settings')return{current:q.current,previewText:text,options:[{id:'vivian',label:'Vivian · 明亮女声',description:'清晰明亮'},{id:'serena',label:'Serena · 温和女声',description:'温和自然'},{id:'uncle_fu',label:'Uncle Fu · 稳重男声',description:'低沉稳重'}]};
  if(args.operation==='save'){if(q.fail)throw{status:q.fail,message:'音色配置未能保存'};return q.current={...current,speaker:args.input.speaker,label:'Uncle Fu · 稳重男声',id:'qwen3-uncle_fu-workplace-v2',version:2}}
  throw Error('试听不能读取或改写普通播放配置：'+args.operation)
 }
 throw Error(name)
}};
const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:Page},{path:'/models',name:'model-configuration',component:{render:()=>h('p','模型配置')}}]});createApp({render:()=>h(RouterView)}).use(router).mount('#test');`
const server=await createServer({root:process.cwd(),cacheDir:join(tmpdir(),'mailuo-preview-ui-qa'),server:{host:'127.0.0.1',port:58439,strictPort:true,hmr:false},plugins:[{name:'preview-fixture',resolveId:id=>id==='virtual:preview'?id:null,load:id=>id==='virtual:preview'?source:null,configureServer(s){s.middlewares.use('/__preview',(_req,res)=>{res.setHeader('Content-Type','text/html;charset=utf-8');res.end('<!doctype html><meta charset="UTF-8"><style>html,body,#test{height:100%;margin:0}</style><div id="test"></div><script type="module" src="/@id/virtual:preview"></script>')})}}]})
const report={physicalSpeaker:false,checks:[],errors:[]};let browser
try{
 await server.listen();browser=await chromium.launch({headless:true,executablePath:'C:/Program Files/Google/Chrome/Application/chrome.exe',args:['--mute-audio']});const page=await browser.newPage({viewport:{width:1100,height:850}});page.on('pageerror',e=>report.errors.push(e.message));
 const pass=t=>{report.checks.push(t);console.log(t)},reset=async()=>{await page.goto('http://127.0.0.1:58439/__preview');await page.locator('.speech-current strong').waitFor()},choose=async label=>{await page.locator('.speech-settings .el-select').click();await page.getByRole('option',{name:label,exact:true}).click()},start=()=>page.getByRole('button',{name:'试听所选音色',exact:true}).click(),writes=()=>page.evaluate(()=>__qa.calls.filter(c=>c.name==='speech_voice_configuration'&&c.args.operation==='save').length);
 await reset();await choose('Uncle Fu · 稳重男声');await start();await page.getByText('朗读完成',{exact:true}).waitFor();assert.equal(await page.evaluate(()=>__qa.calls.find(c=>c.name==='stream_speech_preview').args.speaker),'uncle_fu');assert.equal(await writes(),0);assert.equal(await page.locator('.speech-current strong').innerText(),'Vivian · 明亮女声');pass('选中未保存音色可试听，真实播放器收到所选声线，未调用公司保存接口');
 await page.screenshot({path:fileURLToPath(new URL('../独立试听-未保存音色.png',import.meta.url))});await choose('Serena · 温和女声');await page.evaluate(()=>__qa.holdPreview=true);await start();await page.waitForFunction(()=>__qa.jobs.size===1);await page.getByRole('button',{name:'暂停朗读',exact:true}).waitFor();await choose('Vivian · 明亮女声');await page.waitForFunction(()=>__qa.jobs.size===0);assert.ok(await page.evaluate(()=>__qa.calls.some(c=>c.name==='speech_voice_configuration'&&c.args.operation==='cancel-preview')));assert.equal(await writes(),0);pass('切换所选音色时取消旧预览，不混用旧声线缓存、不修改公司配置');
 await reset();await page.evaluate(()=>__qa.state='failed');await start();await page.getByText('正在恢复语音服务',{exact:true}).waitFor();await page.waitForFunction(()=>__qa.resolveWarm);assert.equal(await page.evaluate(()=>__qa.calls.filter(c=>c.name==='stream_speech_preview').length),0);await page.screenshot({path:fileURLToPath(new URL('../独立试听-自动恢复状态.png',import.meta.url))});await page.getByRole('button',{name:'停止朗读',exact:true}).click();await page.evaluate(()=>__qa.resolveWarm());await page.waitForTimeout(500);assert.equal(await page.evaluate(()=>__qa.calls.filter(c=>c.name==='stream_speech_preview').length),0);pass('失败后显示恢复状态，预热就绪前不提交试听；停止等待后不启动迟到任务');
 await start();await page.getByText('朗读完成',{exact:true}).waitFor();pass('后台恢复完成后可直接试听，不需要重新录入或保存音色');
 await reset();await page.evaluate(()=>__qa.previewDenied=true);await start();await page.getByRole('alert').waitFor();assert.match(await page.getByRole('alert').innerText(),/没有语音配置权限/);assert.equal(await writes(),0);pass('预览权限失败明确提示，不降级为员工普通朗读接口');
 await reset();await choose('Uncle Fu · 稳重男声');await page.getByRole('button',{name:'保存统一音色',exact:true}).click();await page.getByText('公司统一音色已保存，下次朗读生效。',{exact:true}).waitFor();assert.equal(await writes(),1);assert.match(await page.locator('.speech-current small').innerText(),/2/);pass('只有明确点击保存才修改公司生效音色和版本');
 await page.setViewportSize({width:390,height:800});report.overflow=await page.evaluate(()=>[...document.querySelectorAll('*')].map(el=>({tag:el.tagName,class:el.className,right:el.getBoundingClientRect().right,width:el.getBoundingClientRect().width})).filter(el=>el.width>0&&el.right>innerWidth+1).slice(0,8));if(report.overflow.length)console.log(JSON.stringify(report.overflow));await page.screenshot({path:fileURLToPath(new URL('../独立试听-窄屏.png',import.meta.url))});assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);pass('窄屏试听、恢复与保存操作无横向溢出');assert.deepEqual(report.errors,[]);report.passed=true;
}catch(error){report.error=error.stack;throw error}finally{await browser?.close();await server.close();await writeFile(new URL('../speech-preview-ui-results.json',import.meta.url),JSON.stringify(report,null,2))}
