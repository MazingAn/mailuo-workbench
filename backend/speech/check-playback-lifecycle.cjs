'use strict';
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),{randomUUID}=require('node:crypto');
const root=path.resolve(__dirname,'../..'),base='http://127.0.0.1:8080/api/v1',report={at:new Date().toISOString(),checks:[]};
async function run(){
 const config=fs.readFileSync(path.join(root,'backend/src/main/resources/application.properties'),'utf8');const setting=name=>config.split(/\r?\n/).find(l=>l.startsWith(name+'='))?.slice(name.length+1).trim();
 const login=await fetch(base+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:setting('mailuo.admin.username'),password:setting('mailuo.admin.password')})});assert.equal(login.status,200);const {accessToken}=await login.json();const headers={'Content-Type':'application/json',Authorization:'Bearer '+accessToken};
 const call=async input=>{const start=performance.now();const response=await fetch(base+'/speech',{method:'POST',headers,body:JSON.stringify(input)});const result=await response.json();assert.equal(response.status,200,JSON.stringify(result));return{...result,clientMs:Math.round(performance.now()-start)}};
 const start=performance.now();let status;
 let previous='';for(let i=0;i<240;i++){status=await call({operation:'status'});const state=status.recognition.state+'/'+status.synthesis.state;if(state!==previous){console.log('ASR/TTS状态：'+state);previous=state}if(state.includes('failed'))throw Error('语音预热失败：'+state);if(state==='ready/ready')break;await new Promise(r=>setTimeout(r,500))}
 assert.equal(status.synthesis.state,'ready');assert.equal(status.recognition.state,'ready');report.startup={status,waitMs:Math.round(performance.now()-start)};report.checks.push('首次业务调用前，ASR与TTS均已由服务启动预热就绪');console.log(report.checks.at(-1));
 const hot=await call({operation:'synthesize',text:'语音已就绪。',requestId:randomUUID()});assert.ok(hot.audio?.length>1000);assert.equal(hot.backend,'cuda-graph');report.hot={...hot,audio:undefined};report.checks.push('热态CUDA图TTS返回WAV');console.log(JSON.stringify(report.hot));
 const id=randomUUID();const pending=call({operation:'synthesize',text:'这是一段取消测试。'.repeat(8),requestId:id});await new Promise(r=>setTimeout(r,700));
 const stopped=await call({operation:'cancel',text:id});const cancelled=await pending;assert.equal(cancelled.cancelled,true);report.cancel={response:stopped,job:cancelled};report.checks.push('真实模型生成中可停止，原请求返回cancelled');console.log(JSON.stringify(report.cancel));
 const replay=await call({operation:'synthesize',text:'停止后可以继续朗读。',requestId:randomUUID()});assert.ok(replay.audio?.length>1000);assert.equal(typeof hot.workerPid,'number');assert.equal(replay.workerPid,hot.workerPid);report.replay={...replay,audio:undefined};report.after=await call({operation:'status'});assert.ok(report.after.synthesis.processId>0);assert.equal(report.after.synthesis.processId,status.synthesis.processId);fs.writeFileSync(path.join(root,'acceptance/项目协作/2026-11-26/停止后重新朗读.wav'),Buffer.from(replay.audio,'base64'));report.checks.push('停止后立即再次合成成功，同一模型进程常驻，无任务占用错误');console.log(JSON.stringify(report.replay));
 const early=randomUUID();await call({operation:'cancel',text:early});assert.equal((await call({operation:'synthesize',text:'不应启动',requestId:early})).cancelled,true);report.checks.push('取消先于合成请求到达时，迟到任务不会启动');
 report.passed=true;
}
run().catch(error=>{report.error=error.stack;console.error(error.message);process.exitCode=1}).finally(()=>fs.writeFileSync(path.join(root,'acceptance/项目协作/2026-11-26/真实朗读生命周期.json'),JSON.stringify(report,null,2)));
