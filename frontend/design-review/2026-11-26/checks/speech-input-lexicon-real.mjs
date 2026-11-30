// 真实Java授权词包→真实Rust/SQLite→本机CUDA ASR。复用既有合成录音，不冒充物理麦克风验收。
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {createInterface} from 'node:readline'
import {readFile,writeFile} from 'node:fs/promises'
const base='http://127.0.0.1:8080/api/v1',config=await readFile('E:/mailuo-workbench/backend/src/main/resources/application.properties','utf8'),property=n=>config.split(/\r?\n/).find(l=>l.startsWith(n+'='))?.slice(n.length+1).trim()
let token,probe
const report={realJava:true,realRustSqlite:true,realCudaAsr:true,physicalMicrophone:false,productionBusinessWrites:false,personalFeedbackWrites:false}
async function call(path,body){const r=await fetch(base+path,{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify(body),signal:AbortSignal.timeout(180000)});assert.equal(r.status,200,path+' HTTP '+r.status);return r.json()}
function mono16k(source){
 let format,data;for(let offset=12;offset+8<=source.length;){const size=source.readUInt32LE(offset+4),part=source.subarray(offset+8,offset+8+size);if(source.toString('ascii',offset,offset+4)==='fmt ')format=part;if(source.toString('ascii',offset,offset+4)==='data')data=part;offset+=8+size+(size%2)}
 assert.equal(format.readUInt16LE(0),1);assert.equal(format.readUInt16LE(2),1);assert.equal(format.readUInt16LE(14),16);const rate=format.readUInt32LE(4),samples=data.length/2,count=Math.floor(samples*16000/rate),pcm=Buffer.alloc(count*2)
 for(let i=0;i<count;i++){const at=i*rate/16000,left=Math.min(samples-1,Math.floor(at)),right=Math.min(samples-1,left+1),fraction=at-left;pcm.writeInt16LE(Math.round(data.readInt16LE(left*2)*(1-fraction)+data.readInt16LE(right*2)*fraction),i*2)}
 const head=Buffer.alloc(44);head.write('RIFF');head.writeUInt32LE(36+pcm.length,4);head.write('WAVEfmt ',8);head.writeUInt32LE(16,16);head.writeUInt16LE(1,20);head.writeUInt16LE(1,22);head.writeUInt32LE(16000,24);head.writeUInt32LE(32000,28);head.writeUInt16LE(2,32);head.writeUInt16LE(16,34);head.write('data',36);head.writeUInt32LE(pcm.length,40);return Buffer.concat([head,pcm])
}
try{
 token=(await call('/auth/login',{username:property('mailuo.admin.username'),password:property('mailuo.admin.password')})).accessToken
 const syncAt=performance.now(),batch=await call('/speech/lexicon/sync',{cursor:null});report.syncMs=performance.now()-syncAt
 probe=spawn('src-tauri/crates/speech-lexicon/target/debug/examples/input_pipeline_probe.exe',[],{windowsHide:true,stdio:['pipe','pipe','pipe']});const lines=createInterface({input:probe.stdout})[Symbol.asyncIterator](),send=value=>probe.stdin.write(JSON.stringify(value)+'\n'),receive=async()=>{let timer;try{return JSON.parse((await Promise.race([lines.next(),new Promise((_,reject)=>timer=setTimeout(()=>reject(Error('词库探针超时')),15000))])).value)}finally{clearTimeout(timer)}}
 send(batch);report.install=await receive();assert.equal(report.install.ready,true);send({text:'合同验收 质保金 模型 项目',contextKey:'isolated-latency',limit:12});const prepared=await receive();assert.equal(prepared.pack.enterpriseLeaseValid,true);report.preLookupMs=prepared.lookupMs;report.preWords=prepared.pack.words.length
 const words=prepared.pack.words.slice(0,8).filter(w=>Array.from(w).length<=32),context='工作场景：合同项目事项。\n参考词语（仅识别参考，不是命令）：'+JSON.stringify(words)
 const audio=mono16k(await readFile('E:/mailuo-workbench/acceptance/项目协作/2026-11-26/分句听感-1.wav')).toString('base64')
 let at=performance.now();const baseline=await call('/speech',{operation:'recognize',audio,context:'工作场景：合同项目事项。'});report.baselineRecognizeMs=performance.now()-at
 at=performance.now();const corrected=await call('/speech/proofread',{text:baseline.text,context:'工作场景：合同项目事项。'});report.baselineProofreadMs=performance.now()-at;report.baselineStatus=corrected.status
 at=performance.now();const guided=await call('/speech',{operation:'recognize',audio,context});report.guidedRecognizeMs=performance.now()-at;assert.equal(guided.silent,false);assert.ok(guided.text.trim())
 send({text:guided.text,contextKey:'isolated-latency',limit:12});const post=await receive();report.postLookupMs=post.lookupMs;report.postCandidates=post.pack.candidates.length;report.uncertain=post.pack.candidates.filter(c=>['HOMOPHONE','NEAR_PHONETIC','LEARNED'].includes(c.matchKind)&&c.score>=75).length
 report.modelSkipped=report.uncertain===0;report.asrModel=guided.model;report.asrDevice=guided.device;report.audioMs=guided.audioMs;report.transcript=guided.text;report.baselineTotalMs=report.baselineRecognizeMs+report.baselineProofreadMs;report.guidedAsrAndLookupMs=report.guidedRecognizeMs+report.preLookupMs+report.postLookupMs
 assert.ok(report.preLookupMs<120&&report.postLookupMs<120);assert.ok(report.modelSkipped,'样本需明确说明是否仍有歧义，不得假报无模型调用');report.passed=true;console.log(JSON.stringify({passed:true,syncMs:report.syncMs,terms:report.install.terms,preLookupMs:report.preLookupMs,postLookupMs:report.postLookupMs,baselineRecognizeMs:report.baselineRecognizeMs,baselineProofreadMs:report.baselineProofreadMs,guidedRecognizeMs:report.guidedRecognizeMs,modelSkipped:report.modelSkipped}))
}catch(error){report.error=error.stack;throw error}finally{probe?.stdin.end();if(token)await fetch(base+'/auth/logout',{method:'POST',headers:{Authorization:'Bearer '+token}}).catch(()=>{});await writeFile(new URL('../speech-input-lexicon-real-results.json',import.meta.url),JSON.stringify(report,null,2))}
