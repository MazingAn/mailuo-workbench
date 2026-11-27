import {ref} from 'vue'
import {SpeechAudio,type PlaybackState} from './speech-audio'
import {claimSpeechPlayback} from './speech-playback'
import {cancelSpeech,streamSpeech,speechOutputRoute,waitForSpeechOutput,updateSpeechText,type SpeechRoute} from './speech'
import type {SpeechFrame} from '../api/speech'

export const replyAutoRead=ref(true)
let prepared:AudioContext|undefined,expiry:ReturnType<typeof setTimeout>|undefined
/** 在发送点击手势内预备输出，语音识别的异步等待不会丢失播放授权。 */
export function primeReplyAudio(){
  if(!replyAutoRead.value||prepared)return
  prepared=new AudioContext();void prepared.resume().catch(()=>{})
  expiry=setTimeout(()=>{void prepared?.close();prepared=undefined},60_000)
}
function takePrepared(){if(expiry)clearTimeout(expiry);expiry=undefined;const context=prepared;prepared=undefined;return context}

export function spokenText(text:string){
  return Array.from(text.replace(/```[\s\S]*?(?:```|$)/g,'').replace(/!\[[^\]]*\]\([^)]*\)/g,'').replace(/\[([^\]]+)\]\([^)]*\)/g,'$1')
    .replace(/\[[^\]]*$/g,'').replace(/^[\s]*[#>]+\s*/gm,'').replace(/[*_`]/g,'').trim()).slice(0,5000).join('')
}
export function nextSpeechUnit(text:string,complete=false){
  const candidates=[...text.matchAll(/[。！？!?；;\n]/g)].map(match=>match.index!+1)
  const end=candidates.find(end=>end>=8&&end<=180)
  if(end)return end
  if(text.length>=120){const prefix=text.slice(0,120),comma=Math.max(prefix.lastIndexOf('，'),prefix.lastIndexOf(','),prefix.lastIndexOf(' '));return comma>=24?comma+1:120}
  return complete?text.length:0
}

/** 一条回复一个模型生成任务；后续正文持续追加，不在句号处重启声线。 */
export class ReplySpeaker {
  get voiceProfile(){return this.player?.snapshot().voiceProfile}
  private player?:SpeechAudio
  private opening:Promise<void>
  private ready?:Promise<void>
  private running=false
  private source=''
  private cursor=0
  private ended=false
  private stopped=false
  private paused=false
  private stopping?:Promise<void>
  private latest:PlaybackState={state:'buffering',positionMs:0,bufferMs:0,underruns:0}
  private job?:string
  private release?:()=>void
  private route:SpeechRoute=speechOutputRoute.value
  private streamReady=false
  private updating=false
  private sentText=''
  private sentFinal=false
  constructor(private report:(state:PlaybackState)=>void,private failed:(failure:unknown)=>void,private stoppedNotify?:()=>void){
    const opening=SpeechAudio.create(state=>{this.latest=state;if(!this.stopped)this.report(state)},takePrepared())
    this.opening=(async()=>{
      const player=await opening
      if(this.stopped){await player.close();return}
      this.player=player;if(this.paused)player.pause()
      this.release=await claimSpeechPlayback(()=>this.stop(),()=>this.pause())
      if(this.stopped){this.release?.();await player.close()}
    })()
    void this.opening.catch(failure=>{if(!this.stopped){this.failed(failure);void this.stop().catch(()=>{})}})
  }
  feed(text:string,complete=false){
    if(this.stopped||this.ended)return
    const plain=spokenText(text)
    if(complete&&!plain){this.report({state:'finished',positionMs:0,bufferMs:0,underruns:0});void this.stop().catch(()=>{});return}
    if(this.cursor&&plain.slice(0,this.cursor)!==this.source.slice(0,this.cursor)){
      this.failed(new Error('最终答复已更新，请使用回复下方的朗读重听最终版本'));void this.stop().catch(()=>{});return
    }
    this.source=plain;this.ended=complete
    while(this.cursor<plain.length){const length=nextSpeechUnit(plain.slice(this.cursor),complete);if(!length)break;this.cursor+=length}
    if(!this.running&&this.cursor)void this.pump()
    if(this.streamReady)void this.pumpText()
  }
  private async pumpText(){
    if(this.updating||this.stopped||!this.streamReady||!this.job)return
    this.updating=true
    try{
      while(!this.stopped){
        const text=this.source.slice(0,this.cursor),complete=this.ended
        if(text===this.sentText&&(!complete||this.sentFinal))break
        const accepted=await updateSpeechText(text,this.job!,this.route,complete)
        if(!accepted.accepted)throw new Error('连续朗读未接受后续正文')
        this.sentText=text;this.sentFinal=complete
        if(complete)break
      }
    }catch(failure){if(!this.stopped){this.failed(failure);void this.stop().catch(()=>{})}}
    finally{this.updating=false}
  }
  private async pump(){
    if(this.running||this.stopped)return
    this.running=true
    try{
      await this.opening
      await(this.ready??=waitForSpeechOutput(this.route,()=>!this.stopped,state=>{if(!this.stopped)this.report({...this.latest,state})}))
      if(this.stopped)return
      const player=this.player!,id=crypto.randomUUID();this.job=id
      this.sentText=this.source.slice(0,this.cursor)
      let frameError:unknown
      const completion=await streamSpeech(this.sentText,id,this.route,frame=>{
        if(this.stopped||frameError)return
        if(frame.ready){this.streamReady=true;void this.pumpText();return}
        try{player.append(frame)}catch(failure){frameError=failure;void cancelSpeech(id,this.route).catch(()=>{})}
      },true,()=>!this.stopped)
      this.job=undefined
      if(this.stopped)return
      if(frameError)throw frameError
      if(completion.error||completion.cancelled)throw new Error(completion.error||'连续朗读已中断')
      if(!this.ended||completion.generationSessions!==1||completion.textComplete!==true||completion.textCharacters!==Array.from(this.source).length)throw new Error('连续朗读正文未传输完整')
      player.append(completion)
    }catch(failure){if(!this.stopped){this.failed(failure);this.player?.finishPartial()}}
  }
  pause(){if(this.stopped||this.latest.state==='finished')return;this.paused=true;this.player?.pause();this.report({...this.latest,state:'paused'})}
  async resume(){this.paused=false;await this.opening;await this.player?.resume()}
  async restart(){await this.opening;this.paused=false;await this.player?.restart()}
  async stop(){
    if(this.stopping)return this.stopping
    this.stopped=true;this.stoppedNotify?.();this.player?.pause()
    this.stopping=(async()=>{if(this.job){await cancelSpeech(this.job,this.route);this.job=undefined}await this.player?.close();this.release?.();this.release=undefined})().finally(()=>{this.stopping=undefined})
    return this.stopping
  }
}
