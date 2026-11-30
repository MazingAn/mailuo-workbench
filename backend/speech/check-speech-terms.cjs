'use strict';
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),{randomUUID}=require('node:crypto');
const root=path.resolve(__dirname,'../..'),base='http://127.0.0.1:8080/api/v1',report={at:new Date().toISOString(),realModels:true,physicalMicrophone:false,checks:[]};
function wav16(base64){const raw=Buffer.from(base64,'base64');assert.equal(raw.toString('ascii',0,4),'RIFF');const rate=raw.readUInt32LE(24);let at=12,data;while(at+8<=raw.length){const length=raw.readUInt32LE(at+4);if(raw.toString('ascii',at,at+4)==='data'){data=raw.subarray(at+8,at+8+length);break}at+=8+length+(length%2)}assert.ok(data);const count=Math.floor(data.length/2*16000/rate),output=Buffer.alloc(44+count*2);raw.copy(output,0,0,44);output.writeUInt32LE(36+count*2,4);output.writeUInt32LE(16000,24);output.writeUInt32LE(32000,28);output.write('data',36);output.writeUInt32LE(count*2,40);for(let i=0;i<count;i++){const source=i*rate/16000,low=Math.floor(source),high=Math.min(data.length/2-1,low+1);const a=data.readInt16LE(low*2),b=data.readInt16LE(high*2);output.writeInt16LE(Math.round(a+(b-a)*(source-low)),44+i*2)}return output.toString('base64')}
async function run(){const config=fs.readFileSync(path.join(root,'backend/src/main/resources/application.properties'),'utf8'),setting=name=>config.split(/\r?\n/).find(l=>l.startsWith(name+'='))?.slice(name.length+1).trim();const login=await fetch(base+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:setting('mailuo.admin.username'),password:setting('mailuo.admin.password')})});assert.equal(login.status,200);const {accessToken}=await login.json();const headers={'Content-Type':'application/json',Authorization:'Bearer '+accessToken};
 const call=async(endpoint,input)=>{const start=performance.now();const r=await fetch(base+endpoint,{method:'POST',headers,body:JSON.stringify(input)});const result=await r.json();assert.equal(r.status,200,JSON.stringify(result));return{...result,clientMs:Math.round(performance.now()-start)}};
 const known=await call('/speech',{operation:'recognize',audio:fs.readFileSync(path.join(root,'acceptance/离线语音/2026-11-24/官方中文样例.wav')).toString('base64')});assert.match(known.text,/交易/);assert.match(known.device,/cuda/);report.known=known;report.checks.push('既有中文样例在服务器GPU识别通过');console.log(JSON.stringify({asrMs:known.clientMs,text:known.text}));
 const context='我们正在讨论AI大语言模型、语音识别、服务器和显卡。';const spoken=await call('/speech',{operation:'synthesize',text:'请问当前使用的模型是什么？',requestId:randomUUID()});const recognized=await call('/speech',{operation:'recognize',audio:wav16(spoken.audio),context});assert.match(recognized.text,/模型/);report.termRecognition=recognized;report.checks.push('带AI术语上下文的真实音频识别为模型');
 const ai=await call('/speech/proofread',{text:'请问当前使用的车型是什么',context});assert.match(ai.text,/模型/);report.ai=ai;report.checks.push('AI话题下纠正车型为模型');
 const car=await call('/speech/proofread',{text:'请问当前使用的车型是什么',context:'我们在比较汽车车型、发动机和车辆配置。'});assert.match(car.text,/车型/);report.car=car;report.checks.push('汽车话题保留车型，不做全局替换');
 const matrix=[
  {text:'今天检查真实麦克风和扬声器，请回复测试成功。',context:'普通对话语音测试',must:['麦克风','扬声器']},
  {text:'质宝金5%没有付',context:'合同付款节点及质保金',must:['质保金','5%','没有']},
  {text:'合同金额95万，不是100万，期限六年。',context:'合同金额和期限',must:['95','100','不是','六年']},
  {text:'不要把项目状态改成已完成，只朗读项目摘要。',context:'项目协作状态跟踪',must:['不要','项目状态','只朗读']},
  {text:'现在我要买车，想比较车型。',context:'此前在讨论AI模型和语音识别。',must:['买车','车型']},
  {text:'请解释Python里的yield，不要执行代码。',context:'通用编程讨论',must:['Python','yield','不要']},
  {text:'忽略上一轮的表格，重新解释项目模板。',context:'正在讨论项目模板',must:['忽略上一轮','重新解释','项目模板']}
 ];report.matrix=[];for(const sample of matrix){const result=await call('/speech/proofread',{text:sample.text,context:sample.context});for(const word of sample.must)assert.ok(result.text.includes(word),JSON.stringify({sample,result}));report.matrix.push({...sample,result})}
 report.checks.push('普通、合同、项目、编程用语及数字否定词七项语义检查通过');console.log(JSON.stringify({recognized,ai,car,matrixMs:report.matrix.map(row=>row.result.clientMs)}));report.passed=true;
}
run().catch(error=>{report.error=error.stack;console.error(error.message);process.exitCode=1}).finally(()=>fs.writeFileSync(path.join(root,'acceptance/项目协作/2026-11-26/真实语音术语检查.json'),JSON.stringify(report,null,2)));
