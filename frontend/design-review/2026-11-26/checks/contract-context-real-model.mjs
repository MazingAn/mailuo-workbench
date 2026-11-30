// 实际 DSH 工具循环 + 正式 Java 模型网关；仅合成合同资料和临时 DSH 记忆，不写业务记录。
import assert from 'node:assert/strict'
import {spawn,spawnSync} from 'node:child_process'
import {mkdtemp,readFile,writeFile} from 'node:fs/promises'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {createInterface} from 'node:readline'
const config=await readFile('E:/mailuo-workbench/backend/src/main/resources/application.properties','utf8'),property=n=>config.split(/\r?\n/).find(l=>l.startsWith(n+'='))?.slice(n.length+1).trim(),base='http://127.0.0.1:8080/api/v1'
const report={realJava:true,realCompanyModel:true,realDsh:true,syntheticContract:true,productionBusinessWrites:false,checks:[]}
let token,child
const post=async(path,body)=>{const r=await fetch(base+path,{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify(body),signal:AbortSignal.timeout(120000)});assert.equal(r.status,200,path+' HTTP '+r.status);return r.json()}
try{
 const logged=await post('/auth/login',{username:property('mailuo.admin.username'),password:property('mailuo.admin.password')});token=logged.accessToken
 const modelResponse=await fetch(base+'/me/models/default',{headers:{Authorization:'Bearer '+token}});assert.equal(modelResponse.status,200);const model=await modelResponse.json()
 const folder=await mkdtemp(join(tmpdir(),'mailuo-contract-context-')),bundle=join(folder,'harness.mjs');const build=spawnSync(process.execPath,['agent/build-contract-intake.mjs',bundle],{encoding:'utf8',windowsHide:true,timeout:30000});assert.equal(build.status,0)
 child=spawn(process.execPath,[bundle],{windowsHide:true,stdio:['pipe','pipe','pipe']});const lines=createInterface({input:child.stdout})[Symbol.asyncIterator](),send=value=>child.stdin.write(JSON.stringify(value)+'\n'),receive=async()=>{let timer;try{return JSON.parse((await Promise.race([lines.next(),new Promise((_,reject)=>timer=setTimeout(()=>reject(Error('DSH响应超时')),120000))])).value)}finally{clearTimeout(timer)}}
 const common={type:'chat',root:join(folder,'memory'),session:'current-material-regression',model:model.id}
 send({...common,input:JSON.stringify({question:'合同金额多少？',readOnly:true,allowActualForms:true,contract:{title:'隔离开发合同',amount:null}})});assert.equal((await receive()).type,'conversation-model');send({type:'model-result',text:JSON.stringify({answer:'本轮没有提供金额。',changes:[],actions:[]})});assert.equal((await receive()).type,'turn')
 const facts={title:'隔离开发合同',number:'QA-CONTEXT',amount:'123456.78',currency:'CNY',amountSource:'第二条',summary:'开发虚拟演练与评估信息系统',technicalExcerpt:'建设场景编辑、虚拟训练和训练效果评估功能',technicalSource:'第三条',revision:2,payments:[],milestones:[]}
 send({...common,input:JSON.stringify({question:'请按本轮最新资料回答：合同造价是多少、主要做什么？金额保留原始数字，不用万元。只读，不修改。',readOnly:true,allowActualForms:true,contract:facts,references:[],resourceContext:{resources:[]}})})
 let answer,turn,steps=0
 while(steps++<7){const frame=await receive();if(frame.type==='turn'){turn=frame.turn;answer=turn.answer;break}assert.equal(frame.type,'conversation-model');const body={model:model.id,messages:frame.messages,stream:false};/* 基础网关不开放工具；本例验证最终文字与上下文，工具循环由独立DSH回归验证。 */const response=await post('/model/chat/completions',body),choice=response.choices[0];assert.notEqual(choice.finish_reason,'length');send({type:'model-result',text:choice.message.content||'',toolCalls:choice.message.tool_calls||[]})}
 assert.ok(answer,'缺少最终答复');assert.match(answer.replaceAll(',',''),/123456\.78/);assert.match(answer,/虚拟|演练|评估/);assert.doesNotMatch(answer,/没有录入|没有提供|未登记/);assert.deepEqual(turn.actions,[]);report.answer=answer;report.steps=steps;report.checks.push('真实公司模型在旧历史“未提供金额”后采用本轮新金额和摘要，准确回答造价及工作范围，未提出修改');report.passed=true;console.log(JSON.stringify({passed:true,steps,answer}))
}catch(error){report.error=error.stack;throw error}finally{child?.stdin.end();child?.kill();if(token)await fetch(base+'/auth/logout',{method:'POST',headers:{Authorization:'Bearer '+token}}).catch(()=>{});await writeFile(new URL('../contract-context-real-model-results.json',import.meta.url),JSON.stringify(report,null,2))}
