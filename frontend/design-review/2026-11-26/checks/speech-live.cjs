'use strict';
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),{randomBytes}=require('node:crypto');
const {native}=require('../../2026-11-25/checks/projects-live.cjs');
const {withIsolatedWorkbench}=require('E:/mailuo-workbench/dev/verify-sop.cjs');
const out=path.resolve(__dirname,'..'),report={checks:[],rounds:[],inputDevice:'已知官方中文 WAV 作为 WebView2 录音设备夹具；真实 Java / 千问离线引擎，不代表物理麦克风及扬声器听感验收'};
const sample='E:/mailuo-workbench/acceptance/离线语音/2026-11-24/官方中文样例.wav';
const fixture=process.env.MAILUO_QA_SPEECH_FIXTURE==='1';report.processingFixture=fixture;report.clientExecutable=process.env.MAILUO_UI_CLIENT||'workspace default debug';if(fixture)report.inputDevice='WebView2 WAV录音设备与Java语音协议夹具，用于界面状态、打包资源和CSP验证，不作模型精度结论';
process.env.MAILUO_UI_BROWSER_ARGUMENTS='--use-fake-ui-for-media-stream --use-fake-device-for-media-stream --use-file-for-fake-audio-capture='+sample;
function pass(text){report.checks.push(text);console.log('通过 '+text)}
async function run(){await withIsolatedWorkbench(async({request,login,admin,base,scratch})=>{
 try{
 const at=await login(admin),user={username:'speech-owner',password:randomBytes(24).toString('hex')};await request('/admin/accounts',{token:at,data:{...user,personId:user.username,displayName:'语音联调员工'}});const token=await login(user);
 const speech=async input=>{const response=await fetch(base+'/api/v1/speech',{method:'POST',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify(input),signal:AbortSignal.timeout(195000)});if(response.status!==200){report.speechError=await response.json();fs.writeFileSync(path.join(out,'speech-results.json'),JSON.stringify(report,null,2))}assert.equal(response.status,200,'语音服务 HTTP '+response.status);return response.json()};
 await request('/speech',{data:{operation:'health'},expected:[401]});await request('/speech',{token,data:{operation:'synthesize',text:'甲'.repeat(501)},expected:[400]});pass('无登录不能调用、朗读长度500字限制有效');
 const health=await speech({operation:'health'});report.health=health;pass('通用语音不依赖合同编号，认证普通员工可获取引擎状态');
 const audio=fs.readFileSync(sample);const recognized=await speech({operation:'recognize',audio:audio.toString('base64')});assert.ok(recognized.text?.length>5);report.knownSample={text:recognized.text,elapsedMs:recognized.elapsedMs,model:recognized.model};pass(fixture?'协议夹具识别响应':'真实服务器 ASR 识别已有中文样例');
 const tts=await speech({operation:'synthesize',text:'项目资料已经保存，请核对当前执行状态。'});const wav=Buffer.from(tts.audio,'base64');assert.equal(wav.subarray(0,4).toString(),'RIFF');assert.ok(wav.length>1000);fs.writeFileSync(path.join(out,fixture?'协议夹具音频.wav':'服务器朗读真实样例.wav'),wav);report.synthesis={...tts,audio:undefined,bytes:wav.length};pass(fixture?'协议夹具返回WAV':'真实服务器 TTS 返回完整 WAV 并保存可复核音频');
 await native(base,scratch,async page=>{let stage='登录';try{
   page.setDefaultTimeout(20000);await page.locator('#username').fill(user.username);await page.locator('#password').fill(user.password);await page.getByRole('button',{name:'登录',exact:true}).click();await page.locator('#workspace-navigation').waitFor();await page.getByRole('link',{name:'对话',exact:true}).click();await page.locator('.mw-composer textarea').waitFor();
   for(let round=1;round<=5;round++){
    stage='语音第'+round+'轮';const input=page.locator('.mw-composer textarea');
    await page.getByRole('button',{name:'语音输入',exact:true}).click();await page.getByRole('button',{name:'停止并识别',exact:true}).waitFor();await page.waitForTimeout(round===1?6000:4500);await page.getByRole('button',{name:'停止并识别',exact:true}).click();await page.getByRole('button',{name:'放入输入框',exact:true}).waitFor({timeout:195000});
    const text=await page.locator('.speech-transcript').innerText();assert.ok(text.length>1);const beforeInsert=await input.inputValue();await page.getByRole('button',{name:'放入输入框',exact:true}).click();await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));report.lastInsertion={round,beforeInsert,afterInsert:await input.inputValue(),text};(report.insertionTimeline??=[]).push(report.lastInsertion);assert.equal(await input.inputValue(),beforeInsert?beforeInsert+'\n'+text:text);assert.equal(await page.getByRole('button',{name:'发送',exact:true}).isEnabled(),true);
    await page.getByRole('button',{name:'朗读方式',exact:true}).click();await page.getByRole('menuitem',{name:/服务器朗读（默认）/}).waitFor();assert.match(await page.getByRole('menuitem',{name:/服务器朗读（默认）/}).innerText(),/✓/);await page.keyboard.press('Escape');
    if(round===2){await page.reload();await page.locator('.mw-composer textarea').waitFor();}
    if(round===3){await page.setViewportSize({width:800,height:800});assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));}
    await page.screenshot({path:path.join(out,'speech-round-'+round+'.png'),animations:'disabled',scale:'css'});report.rounds.push({round,recognized:text,check:round===1?'空普通对话无合同编号':round===2?'刷新后重建录音设备':round===3?'窄屏输入与服务器默认':round===4?'连续录音释放设备': '识别核对后插入且发送可用'});pass('真实录音链路第'+round+'轮：识别、核对、插入输入框');
   }
   stage='本机显卡能力';const capabilities=await page.evaluate(()=>window.__TAURI_INTERNALS__.invoke('speech_capabilities'));report.capabilities=capabilities;assert.equal(capabilities.defaultRoute,'server');pass('客户端默认服务器，显卡能力通过原生命令检测');
  }catch(error){report.failedStage=stage;await page.screenshot({path:path.join(out,'speech-failure.png')});report.pageText=(await page.locator('body').innerText()).slice(-10000);throw error}});
 report.finishedAt=new Date().toISOString();
 }catch(error){report.primaryError=error.stack;console.error(error.stack);throw error}
 },{javaEnv:{MAILUO_SPEECH_COMMAND:JSON.stringify(fixture?[process.execPath,'E:/mailuo-workbench/backend/speech/generic-speech-fixture.cjs']:['wsl.exe','--cd','/','-e','env','MAILUO_SPEECH_DEVICE=cpu','/mnt/e/AI/tools/mailuo-speech/venv/bin/python','-u','/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py']),MAILUO_SPEECH_TTS_COMMAND:JSON.stringify(fixture?[process.execPath,'E:/mailuo-workbench/backend/speech/generic-speech-fixture.cjs']:['wsl.exe','--cd','/','-e','env','MAILUO_SPEECH_DEVICE=auto','/mnt/e/AI/tools/mailuo-speech/tts-venv/bin/python','-u','/mnt/e/mailuo-workbench/backend/speech/qwen_worker.py'])}})}
run().catch(error=>{report.error=error.message;console.error(error.stack);process.exitCode=1}).finally(()=>fs.writeFileSync(path.join(out,fixture?'speech-fixture-results.json':'speech-results.json'),JSON.stringify(report,null,2)));
