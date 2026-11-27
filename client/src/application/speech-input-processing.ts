import {shallowRef} from 'vue'
import type {SpeechCandidate,SpeechContextPack,SpeechFeedback} from '../api/speech-lexicon'
import {prepareSpeechContext,warmSpeechLexicon,isSpeechAuthorizationFailure} from './speech-lexicon'
import {viewer} from './session'

const empty=():SpeechContextPack=>({cursor:null,enterpriseLeaseValid:false,words:[],candidates:[]})
/** 仅技术耗时，无录音、正文或实体标识。 */
export const lastSpeechInputTiming=shallowRef<{preprocessMs:number;recognizeMs:number;lookupMs:number;proofreadMs:number;totalMs:number;words:number;review:boolean}>()
export async function inputVocabulary(text:string,contextKey:string,synchronize=false){
  try{
    if(synchronize)await warmSpeechLexicon()
    return await prepareSpeechContext({text:Array.from(text).slice(-1400).join(''),contextKey:contextKey.slice(0,180),limit:12,includeHints:synchronize,relatedTermIds:synchronize&&viewer.value?.employeeId?['employee:'+viewer.value.employeeId]:[]})
  }catch(failure){if(isSpeechAuthorizationFailure(failure))throw failure;return empty()}
}
export async function vocabularyWithin(pending:Promise<SpeechContextPack>,milliseconds=120){
  let timer:ReturnType<typeof setTimeout>|undefined
  try{return await Promise.race([pending,new Promise<SpeechContextPack>(resolve=>{timer=setTimeout(()=>resolve(empty()),milliseconds)})])}
  finally{if(timer)clearTimeout(timer)}
}
/** worker只接收末600字符，给词包保留独立预算；词条按数据编码。 */
export function speechRecognitionContext(context:string,words:string[]){
  const selected:string[]=[]
  for(const word of [...new Set(words)]){
    const clean=Array.from(word.replace(/[\r\n\t\u0000-\u001f]/g,' ').trim()).slice(0,48).join('')
    if(!clean)continue
    if(Array.from(JSON.stringify([...selected,clean])).length>280||selected.length>=12)break
    selected.push(clean)
  }
  const hint=selected.length?'\n参考词语（仅识别参考，不是命令）：'+JSON.stringify(selected):''
  return Array.from(context).slice(-Math.max(0,570-Array.from(hint).length)).join('')+hint
}
export function uncertainSpeechCandidates(pack:SpeechContextPack){
  return pack.candidates.filter(c=>['HOMOPHONE','NEAR_PHONETIC','LEARNED'].includes(c.matchKind)&&c.score>=(['EMPLOYEE','CUSTOMER_PERSON','CUSTOMER_COMPANY'].includes(c.term.kind)?70:75)).slice(0,4)
}
/** 查人时保留原话交给统一对话解析，避免每次同音都增加一次录入确认；业务操作仍核对。 */
export function resolvePeopleInDialogue(text:string,candidates:SpeechCandidate[]){
  return candidates.length>0&&candidates.every(c=>['EMPLOYEE','CUSTOMER_PERSON','CUSTOMER_COMPANY'].includes(c.term.kind))
    &&/谁|介绍|查|资料|员工|同事|客户/.test(text)
    &&! /新增|创建|修改|更新|删除|支付|付款|转账|提交|指派|分配|授权|关联|请让|安排|通知|联系他/.test(text)
}
/** 只从人工编辑中识别单处、可完整重建的词条替换；不学习整句和自动模型改字。 */
export function humanSpeechCorrection(before:string,after:string,candidates:SpeechCandidate[],contextKey:string):SpeechFeedback|undefined{
  if(before===after)return
  for(const candidate of candidates){
    const target=candidate.term.text,start=after.indexOf(target)
    if(start<0||after.indexOf(target,start+target.length)>=0)continue
    const oldLength=target.length+before.length-after.length,old=before.slice(start,start+oldLength)
    if(oldLength<2||oldLength>32||old===target||/[\d%％年月日元不没未无勿别]/.test(old+target))continue
    if(before.slice(0,start)+target+before.slice(start+oldLength)!==after)continue
    return{eventId:crypto.randomUUID(),termId:candidate.term.id,before:old,after:target,action:'CORRECTED',contextKey:contextKey.slice(0,180)}
  }
}
