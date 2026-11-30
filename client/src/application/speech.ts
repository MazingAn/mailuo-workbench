import { speechApi } from '../api/speech'
import { withSession,viewer } from './session'
import { ref,watch } from 'vue'
import type { Recognition, SpokenAudio } from '../api/speech'
import { loadCurrentSpeechVoice } from './speech-voice'
import {speechVoiceApi} from '../api/speech-voice'

export const speechOutputRoute = ref<'server' | 'local'>('server')
watch(()=>viewer.value?.employeeId,()=>{speechOutputRoute.value='server'})
export const localSpeechGpu = ref(false)
let capabilities: Promise<void> | undefined
export const loadSpeechCapabilities = () => capabilities ??= withSession(speechApi.capabilities).then(result => { localSpeechGpu.value = result.localGpu })
  .catch(failure => { capabilities = undefined; throw failure })
export const recognizeSpeech = (audio: string,context?:string) => withSession(() => speechApi.process<Recognition>('recognize', { audio,context }))
export const proofreadSpeech = (text: string,context?:string) => withSession(() => speechApi.proofreadText(text,context))
export type SpeechRoute = 'server'|'local'
export const synthesizeSpeech = (text: string, requestId?:string, route:SpeechRoute=speechOutputRoute.value) => withSession(() => speechApi.process<SpokenAudio>('synthesize', { text,requestId }, route))
export const cancelSpeech = (requestId:string,route:SpeechRoute,preview=false) => withSession(()=>preview?speechVoiceApi.cancelPreview(requestId):speechApi.process<{cancelled:boolean}>('cancel',{text:requestId},route))
/** 自动、手动及所有业务对话都经过此入口，声线不匹配时不能静默换声。 */
export async function streamSpeech(text:string,requestId:string,route:SpeechRoute,receive:Parameters<typeof speechApi.stream>[3],live=false,current:()=>boolean=()=>true,previewSpeaker?:string) {
  const expected=previewSpeaker?{id:`qwen3-${previewSpeaker}-preview-v1`}:await loadCurrentSpeechVoice()
  if(!current())throw new Error('本次朗读已取消')
  let mismatch:Error|undefined
  const result=await withSession(()=>speechApi.stream(text,requestId,route,frame=>{
    if(mismatch)return
    if((frame.ready || frame.pcm) && frame.voiceProfile!==expected.id){
      mismatch=new Error('朗读音色与公司配置不一致，已停止播放，请重新朗读')
      void cancelSpeech(requestId,route,!!previewSpeaker).catch(()=>{})
      return
    }
    receive(frame)
  },live,previewSpeaker))
  if(mismatch)throw mismatch
  if(!result.error && !result.cancelled && result.voiceProfile!==expected.id)throw new Error('朗读音色版本未确认，请重新朗读')
  return result
}
export const updateSpeechText=(text:string,requestId:string,route:SpeechRoute,complete=false)=>withSession(()=>speechApi.process<{accepted:boolean}>(complete?'finish-speech':'append-speech',{text,requestId},route))
export const speechStatus = (route:SpeechRoute) => withSession(()=>speechApi.process<{recognition:{state:string;configured:boolean};synthesis:{state:string;configured:boolean;recoveryReason?:string;recovering?:boolean}}>('status',{},route))
const recoveries=new Map<SpeechRoute,Promise<unknown>>()
function recoverSpeechOutput(route:SpeechRoute){
  let active=recoveries.get(route)
  if(!active){active=withSession(()=>speechApi.process('warmup-tts',{},route)).finally(()=>recoveries.delete(route));recoveries.set(route,active)}
  return active
}
let localPreparation:Promise<unknown>|undefined
watch(speechOutputRoute,route=>{if(route==='local'&&viewer.value){localPreparation=withSession(()=>speechApi.process('warmup-tts',{},'local'));void localPreparation.catch(()=>{localPreparation=undefined})}})
export async function prepareSpeechOutput(route:SpeechRoute){if(route==='local'&&localPreparation)await localPreparation}
export async function waitForSpeechOutput(route:SpeechRoute,current:()=>boolean=()=>true,onState?:(state:'warming'|'recovering')=>void){
  await prepareSpeechOutput(route)
  const deadline=Date.now()+180_000
  let startedRecovery=false,recoveryFailure:unknown
  while(current()){
    const status=await speechStatus(route)
    if(!status.synthesis.configured)throw new Error('服务器尚未配置朗读引擎')
    if(['ready','busy'].includes(status.synthesis.state))return
    onState?.(status.synthesis.state==='failed'||status.synthesis.recoveryReason==='failure'?'recovering':'warming')
    if(['idle','failed'].includes(status.synthesis.state)&&!startedRecovery){startedRecovery=true;void recoverSpeechOutput(route).catch(failure=>{recoveryFailure=failure})}
    if(recoveryFailure&&status.synthesis.state==='failed')throw recoveryFailure
    if(Date.now()>deadline)throw new Error('语音引擎预热超时，请检查服务器')
    await new Promise(resolve=>setTimeout(resolve,400))
  }
}

export const recognizeContractSpeech = (draftId: string, audio: string) => withSession(() => speechApi.recognize(draftId, audio))
export const synthesizeContractSpeech = (draftId: string, text: string) => withSession(() => speechApi.synthesize(draftId, text))
export const proofreadContractSpeech = (draftId: string, text: string, receiptId: string) => withSession(() => speechApi.proofread(draftId, text, receiptId))
export const prepareContractSpeech = (draftId: string) => withSession(() => speechApi.prepare(draftId))

/** 编码固定16kHz PCM，避免WebView编解码器与操作系统语音识别依赖。 */
export function encodeSpeechWav(frames: Float32Array[], inputRate: number): string {
  const size = frames.reduce((sum, frame) => sum + frame.length, 0)
  const joined = new Float32Array(size)
  let offset = 0
  for (const frame of frames) { joined.set(frame, offset); offset += frame.length }
  const length = Math.floor(size * 16000 / inputRate)
  const bytes = new Uint8Array(44 + length * 2), view = new DataView(bytes.buffer)
  const text = (at: number, value: string) => [...value].forEach((char, index) => view.setUint8(at + index, char.charCodeAt(0)))
  text(0, 'RIFF'); view.setUint32(4, 36 + length * 2, true); text(8, 'WAVE'); text(12, 'fmt ')
  view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 1, true)
  view.setUint32(24, 16000, true); view.setUint32(28, 32000, true); view.setUint16(32, 2, true); view.setUint16(34, 16, true)
  text(36, 'data'); view.setUint32(40, length * 2, true)
  // Box-filter downsampling avoids aliasing from simple point sampling.
  for (let i = 0; i < length; i++) {
    const start = Math.floor(i * inputRate / 16000), end = Math.min(size, Math.floor((i + 1) * inputRate / 16000))
    let sum = 0
    for (let j = start; j < end; j++) sum += joined[j] ?? 0
    const sample = Math.max(-1, Math.min(1, sum / Math.max(1, end - start)))
    view.setInt16(44 + i * 2, sample * (sample < 0 ? 32768 : 32767), true)
  }
  let binary = ''
  for (let i = 0; i < bytes.length; i += 8192) binary += String.fromCharCode(...bytes.subarray(i, i + 8192))
  return btoa(binary)
}
