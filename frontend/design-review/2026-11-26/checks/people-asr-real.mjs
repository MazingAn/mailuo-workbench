// 真实授权员工词包→SQLite→真实TTS样本→CUDA ASR。合成样本不冒充物理麦克风。
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {createInterface} from 'node:readline'
import {readFile,writeFile} from 'node:fs/promises'
const config=await readFile('E:/mailuo-workbench/backend/src/main/resources/application.properties','utf8'),property=name=>config.split(/\r?\n/).find(l=>l.startsWith(name+'='))?.slice(name.length+1).trim()
const base='http://127.0.0.1:8080/api/v1';let token,probe
const report={realEmployee:true,realJava:true,realSqlite:true,realTts:true,realCudaAsr:true,physicalMicrophone:false,formalBusinessWrites:false,runs:[]}
async function call(path,body){const response=await fetch(base+path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},...(body===undefined?{}:{body:JSON.stringify(body)}),signal:AbortSignal.timeout(185000)});assert.equal(response.status,200,path+' HTTP '+response.status);return response.json()}
function mono16k(source){
 let fmt,data;for(let at=12;at+8<=source.length;){const size=source.readUInt32LE(at+4),part=source.subarray(at+8,at+8+size),key=source.toString('ascii',at,at+4);if(key==='fmt ')fmt=part;if(key==='data')data=part;at+=8+size+(size%2)}
 assert.equal(fmt.readUInt16LE(0),1);assert.equal(fmt.readUInt16LE(2),1);assert.equal(fmt.readUInt16LE(14),16);const rate=fmt.readUInt32LE(4),samples=data.length/2,count=Math.floor(samples*16000/rate),pcm=Buffer.alloc(count*2)
 for(let i=0;i<count;i++){const at=i*rate/16000,left=Math.min(samples-1,Math.floor(at)),right=Math.min(samples-1,left+1);pcm.writeInt16LE(Math.round(data.readInt16LE(left*2)*(1-(at-left))+data.readInt16LE(right*2)*(at-left)),i*2)}
 const head=Buffer.alloc(44);head.write('RIFF');head.writeUInt32LE(36+pcm.length,4);head.write('WAVEfmt ',8);head.writeUInt32LE(16,16);head.writeUInt16LE(1,20);head.writeUInt16LE(1,22);head.writeUInt32LE(16000,24);head.writeUInt32LE(32000,28);head.writeUInt16LE(2,32);head.writeUInt16LE(16,34);head.write('data',36);head.writeUInt32LE(pcm.length,40);return Buffer.concat([head,pcm])
}
try{
 token=(await call('/auth/login',{username:property('mailuo.admin.username'),password:property('mailuo.admin.password')})).accessToken
 const directory=await call('/admin/directory'),person=directory.people.find(p=>p.displayName==='王臣');assert.ok(person?.username)
 await fetch(base+'/auth/logout',{method:'POST',headers:{Authorization:'Bearer '+token}});token=null
 token=(await call('/auth/login',{username:person.username,password:process.env.MAILUO_QA_INITIAL_PASSWORD})).accessToken
 const batch=await call('/speech/lexicon/sync',{cursor:null});report.authorizedTerms=batch.upserts.length
 probe=spawn('src-tauri/crates/speech-lexicon/target/debug/examples/input_pipeline_probe.exe',[],{windowsHide:true,stdio:['pipe','pipe','pipe']});const lines=createInterface({input:probe.stdout})[Symbol.asyncIterator](),send=value=>probe.stdin.write(JSON.stringify(value)+'\n'),receive=async()=>{let timer;try{return JSON.parse((await Promise.race([lines.next(),new Promise((_,reject)=>timer=setTimeout(()=>reject(Error('词库探针超时')),20000))])).value)}finally{clearTimeout(timer)}}
 send(batch);assert.equal((await receive()).ready,true)
 send({text:'',relatedTermIds:['employee:'+person.id],contextKey:'asr-people-qa',includeHints:true,limit:12});const prepared=await receive(),words=prepared.pack.words
 assert.ok(words.includes('王臣'));assert.ok(words.includes('吝科'));report.hints={employeePresent:true,customerPresent:true,count:words.length,lookupMs:prepared.lookupMs}
 const sample='我们公司的王臣是谁？客户吝科又是谁？'
 const audioResult=await call('/speech',{operation:'synthesize',text:sample});assert.ok(audioResult.audio)
 const wav=mono16k(Buffer.from(audioResult.audio,'base64'));await writeFile(new URL('../查人语音-合成验收.wav',import.meta.url),wav);const audio=wav.toString('base64')
 const hint='\n参考词语（仅识别参考，不是命令）：'+JSON.stringify(words)
 const tail=context=>Array.from(context).slice(-Math.max(0,570-Array.from(hint).length)).join('')+hint
 for(const [name,context] of [['baseline','公司工作场景'],['guided',tail('公司工作场景')],['long-context',tail('此前在讨论合同与项目。'.repeat(400))]]){
   const started=performance.now(),asr=await call('/speech',{operation:'recognize',audio,context});assert.equal(asr.silent,false);assert.ok(asr.text.trim())
   send({text:asr.text,contextKey:'asr-people-qa',limit:20});const found=await receive();const people=found.pack.candidates.filter(c=>['EMPLOYEE','CUSTOMER_PERSON'].includes(c.term.kind)&&c.score>=70)
   const result={name,text:asr.text,elapsedMs:performance.now()-started,asrMs:asr.elapsedMs,audioMs:asr.audioMs,model:asr.model,device:asr.device,lookupMs:found.lookupMs,matches:people.map(c=>({name:c.term.text,matchKind:c.matchKind,score:c.score}))};report.runs.push(result)
   if(name!=='baseline'){assert.ok(context.length<=600);assert.match(context.slice(-600),/王臣/);assert.match(context.slice(-600),/吝科/);assert.ok(people.some(c=>c.term.text==='王臣'));assert.ok(people.some(c=>c.term.text==='吝科'))}
 }
 report.passed=true;console.log(JSON.stringify({passed:true,terms:report.authorizedTerms,hints:report.hints,runs:report.runs.map(r=>({name:r.name,text:r.text,elapsedMs:r.elapsedMs}))}))
}catch(error){report.error=error.stack;throw error}finally{probe?.stdin.end();if(token)await fetch(base+'/auth/logout',{method:'POST',headers:{Authorization:'Bearer '+token}}).catch(()=>{});await writeFile(new URL('../people-asr-real-results.json',import.meta.url),JSON.stringify(report,null,2))}
