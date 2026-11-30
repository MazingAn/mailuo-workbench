'use strict';
// 仅发送虚构短句；凭据从本机被忽略的配置读取，令牌不落盘、不输出。
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const root=path.resolve(__dirname,'../..'),base='http://127.0.0.1:8080/api/v1';
async function run(){
 const config=fs.readFileSync(path.join(root,'backend/src/main/resources/application.properties'),'utf8');
 const setting=name=>config.split(/\r?\n/).find(line=>line.startsWith(name+'='))?.slice(name.length+1).trim();
 const anonymous=await fetch(base+'/speech/proofread',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({text:'检查项目'})});assert.equal(anonymous.status,401);
 const login=await fetch(base+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:setting('mailuo.admin.username'),password:setting('mailuo.admin.password')})});assert.equal(login.status,200);const session=await login.json();
 const headers={'Content-Type':'application/json',Authorization:'Bearer '+session.accessToken};
 const started=performance.now();const response=await fetch(base+'/speech/proofread',{method:'POST',headers,body:JSON.stringify({text:'语音测试质宝金5%没有付请只复述本句'})});
 const value=await response.json();assert.equal(response.status,200,JSON.stringify(value));assert.equal(value.status,'checked');assert.match(value.text,/5%/);assert.match(value.text,/没有/);
 const report={at:new Date().toISOString(),anonymousStatus:anonymous.status,realDefaultModel:true,input:'语音测试质宝金5%没有付请只复述本句',response:value,elapsedMs:Math.round(performance.now()-started),cacheControl:response.headers.get('cache-control')};
 fs.writeFileSync(path.join(root,'acceptance/项目协作/2026-11-26/真实语音纠正.json'),JSON.stringify(report,null,2));console.log(JSON.stringify(report,null,2));
 const health=await fetch(base+'/speech',{method:'POST',headers,body:JSON.stringify({operation:'warmup'})});console.log('ASR预热状态：'+health.status);
}
run().catch(error=>{console.error(error.message);process.exitCode=1});
