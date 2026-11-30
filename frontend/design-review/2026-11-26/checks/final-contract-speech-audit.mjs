// 汇总现有验收证据与代码指纹；不把原生界面未验收自动改为通过。
import assert from 'node:assert/strict'
import {readFile,writeFile,stat,access} from 'node:fs/promises'
import {createHash} from 'node:crypto'
import {fileURLToPath,pathToFileURL} from 'node:url'
const front='E:/mailuo-workbench/frontend/',back='E:/mailuo-workbench/',evidence=front+'design-review/2026-11-26/'
const files=[
 ...['ContractFollowUpDrawer.vue','ContractFollowUpPage.vue','ContractDetailsDrawer.vue','ContractRecordDetail.vue','ContractIntakePage.vue','ContractFollowUpChat.vue','ContractAgentIntake.vue'].map(name=>front+'src/ui/contract-intake/'+name),
 ...['src/agent/SpeechInput.vue','src/agent/SpeechPlayback.vue','src/application/speech.ts','src/application/speech-lexicon.ts','src/application/speech-input-processing.ts','src/ui/App.vue','src/ui/SpeechConfigurationPage.vue','src-tauri/src/speech_commands.rs','src-tauri/src/speech_lexicon_commands.rs','src-tauri/src/contract_harness.rs','src-tauri/src/main.rs','agent/contract-follow-up-actions.mjs','agent/contract-tools.mjs','src-tauri/target/debug/mailuo-workbench-desktop.exe','dist/index.html'].map(path=>front+path),
 ...['ai/transcription/adapter/out/SpeechEngineRecovery.java','ai/transcription/adapter/out/LocalSpeechProcess.java','ai/transcription/adapter/out/LocalSpeechEngines.java','ai/transcription/adapter/out/SpeechProcessDiagnostics.java','ai/transcription/application/SpeechVoices.java','business/contracts/api/ContractFollowUp.java','business/contracts/application/ContractFollowUps.java','business/contracts/application/ContractIntakeAgent.java','bootstrap/http/SpeechStreamController.java','bootstrap/http/OperationAuditFilter.java','bootstrap/http/WorkstationErrors.java'].map(path=>back+'backend/src/main/java/mailuo/workbench/'+path)
]
const names=['contract-workflow-ui','contract-chat-form','contract-workflow-backend-ui','speech-preview-ui','reply-stream-ui','speech-direct-send','speech-recovery-preview-real','speech-native-preview-real','speech-preview-backend-ui','speech-input-lexicon-real','contract-context-real-model','reply-current-latency-real']
const result={at:new Date().toISOString(),workspace:back+'mailuo-workbench.code-workspace',goalComplete:false,nativeGuiVerified:false,physicalDevicesReverified:false,formalContractWrites:false,formalCompanyVoiceWrites:false,files:[],evidence:[],runtime:{},pending:[]}
let token
try{
 for(const path of files){const data=await readFile(path),info=await stat(path);result.files.push({path,sha256:createHash('sha256').update(data).digest('hex'),modifiedAt:info.mtime.toISOString()})}
 for(const name of names){const path=evidence+name+'-results.json',data=JSON.parse(await readFile(path,'utf8'));assert.equal(data.passed,true,name+'尚未通过');result.evidence.push({path,passed:true,checks:data.checks?.length,modifiedAt:(await stat(path)).mtime.toISOString(),physicalDevice:data.physicalDevice??data.physicalSpeaker??data.physicalMicrophone??false})}
 assert.equal(result.evidence.find(item=>item.path.includes('speech-direct-send-results')).checks,28)
 assert.equal(result.evidence.find(item=>item.path.includes('contract-workflow-ui-results')).checks,13)
 assert.equal(result.evidence.find(item=>item.path.includes('contract-workflow-backend-ui-results')).checks,8)
 const nativePath=evidence+'contract-native-gui-results.json',native=JSON.parse(await readFile(nativePath,'utf8'));assert.equal(native.contractCoreVerified,true);assert.equal(native.formalContractWrites,false);assert.equal(native.formalProjectWrites,false);assert.equal(native.formalCompanyVoiceWrites,false)
 result.nativeContractGuiVerified=true;result.physicalDevicesReverified=native.allPhysicalSpeechVerified;result.pending=native.pending;result.nativeEvidence={path:nativePath,checks:native.checks.length,modifiedAt:(await stat(nativePath)).mtime.toISOString()}
 const source=(await stat(front+'src/agent/SpeechInput.vue')).mtimeMs,compiled=(await stat(front+'dist/index.html')).mtimeMs;assert.ok(compiled>source,'前端生产构建早于录音组件修改')
 const config=await readFile(back+'backend/src/main/resources/application.properties','utf8'),property=name=>config.split(/\r?\n/).find(line=>line.startsWith(name+'='))?.slice(name.length+1).trim(),base='http://127.0.0.1:8080'
 const health=await fetch(base+'/actuator/health',{signal:AbortSignal.timeout(10000)});assert.equal(health.status,200);result.runtime.health=(await health.json()).status
 const login=await fetch(base+'/api/v1/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:property('mailuo.admin.username'),password:property('mailuo.admin.password')}),signal:AbortSignal.timeout(10000)});assert.equal(login.status,200);token=(await login.json()).accessToken
 const headers={'Content-Type':'application/json',Authorization:'Bearer '+token},statusResponse=await fetch(base+'/api/v1/speech',{method:'POST',headers,body:JSON.stringify({operation:'status'}),signal:AbortSignal.timeout(10000)});assert.equal(statusResponse.status,200);const status=await statusResponse.json()
 for(const key of ['recognition','synthesis']){const engine=status[key];result.runtime[key]={state:engine.state,processId:engine.processId,queued:engine.queued,device:engine.device,recovering:engine.recovering};assert.ok(['ready','busy'].includes(engine.state),key+'当前未就绪')}
 const voiceResponse=await fetch(base+'/api/v1/speech/voice',{headers,signal:AbortSignal.timeout(10000)});assert.equal(voiceResponse.status,200);const voice=await voiceResponse.json();result.runtime.companyVoice={id:voice.id,speaker:voice.speaker,version:voice.version}
 for(const path of [back+'docs/speech-lexicon.md',back+'acceptance/项目协作/2026-11-26/合同与语音收口验收.md',back+'acceptance/项目协作/2026-11-26/公司统一音色配置.md']){
  const text=await readFile(path,'utf8');for(const link of text.matchAll(/\]\(([^)]+)\)/g)){const target=link[1];if(!/^[a-z]+:|^#/.test(target))await access(fileURLToPath(new URL(target,pathToFileURL(path))))}
 }
 result.evidenceAuditPassed=true;console.log(JSON.stringify({reports:result.evidence.length,sourceFiles:result.files.length,health:result.runtime.health,asr:result.runtime.recognition.state,tts:result.runtime.synthesis.state,nativeContractGuiVerified:result.nativeContractGuiVerified,physicalDevicesReverified:result.physicalDevicesReverified,goalComplete:false}))
}catch(error){result.error=error.stack;throw error}
finally{
 if(token)await fetch('http://127.0.0.1:8080/api/v1/auth/logout',{method:'POST',headers:{Authorization:'Bearer '+token}}).catch(()=>{})
 await writeFile(back+'acceptance/项目协作/2026-11-26/合同与语音收口-代码核对.json',JSON.stringify(result,null,2))
}
