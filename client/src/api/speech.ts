import { command } from './workstation'
import { Channel } from '@tauri-apps/api/core'
import type { SpeechVoice } from './speech-voice'

export interface Recognition {
  text: string
  model: string
  device: string
  elapsedMs: number
  inferenceMs: number
  audioMs: number
  silent: boolean
  receiptId?: string
  persistenceWarning?: string
  segments: { startMs: number; endMs: number; text: string; timing: 'utterance' }[]
}
export interface SpokenAudio { audio: string; model: string; device: string; elapsedMs: number; audioMs: number; sampleRate: number; cancelled?: boolean }
export interface ProofreadSpeech { text: string; changed: boolean; status: 'warming' | 'checked' | 'unavailable' | 'original'; model?: string | null }
export interface SpeechFrame { done: boolean; ready?:boolean; pcm?:string; sequence?:number; sampleRate?:number; voiceProfile?:string; voice?:SpeechVoice; samples?:number; frames?:number; cancelled?:boolean; error?:string; firstFrameMs?:number; inferenceMs?:number; audioMs?:number;generationSessions?:number;textComplete?:boolean;textCharacters?:number }
export const speechApi = {
  stream: async(text:string,requestId:string,route:'server'|'local',receive:(frame:SpeechFrame)=>void,live=false,previewSpeaker?:string)=>{
    let complete!:(frame:SpeechFrame)=>void
    const completed=new Promise<SpeechFrame>(resolve=>{complete=resolve})
    const channel=new Channel<SpeechFrame>();channel.onmessage=frame=>{if(frame.done)complete(frame);else receive(frame)}
    if(previewSpeaker)await command<SpeechFrame>('stream_speech_preview',{speaker:previewSpeaker,requestId,onFrame:channel})
    else await command<SpeechFrame>('stream_speech',{input:{operation:live?'synthesize-live':'synthesize-stream',text,requestId},route,onFrame:channel})
    let timer:ReturnType<typeof setTimeout>|undefined
    try{return await Promise.race([completed,new Promise<never>((_,reject)=>{timer=setTimeout(()=>reject(new Error('朗读末尾音频未传输完整')),10_000)})])}
    finally{if(timer)clearTimeout(timer)}
  },
  proofreadText: (text: string, context?:string) => command<ProofreadSpeech>('proofread_speech', { text,context }),
  capabilities: () => command<{ localGpu: boolean; defaultRoute: 'server' }>('speech_capabilities'),
  process: <T>(operation: string, input: { text?: string; audio?: string; requestId?: string; context?:string } = {}, route: 'server' | 'local' = 'server') =>
    command<T>('process_speech', { input: { operation, ...input }, route }),
  prepare: (draftId: string) => command<{ ready: boolean }>('process_contract_speech', { draftId, input: { operation: 'warmup' } }),
  recognize: (draftId: string, audio: string) => command<Recognition>('process_contract_speech', { draftId, input: { operation: 'recognize', audio } }),
  synthesize: (draftId: string, text: string) => command<SpokenAudio>('process_contract_speech', { draftId, input: { operation: 'synthesize', text } }),
  proofread: (draftId: string, text: string, receiptId: string) => command<ProofreadSpeech>('proofread_contract_speech', { draftId, text, receiptId }),
}
