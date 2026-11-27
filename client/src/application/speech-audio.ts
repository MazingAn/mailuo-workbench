import type { SpeechFrame } from '../api/speech'

export type PlaybackState={state:'playing'|'paused'|'buffering'|'warming'|'recovering'|'finished';positionMs:number;bufferMs:number;underruns:number}
/** 一条回复一个AudioWorklet。主线程缓存PCM，重听不请求模型。 */
export class SpeechAudio {
  private frames:Float32Array[]=[]
  private rate=0
  private profile=''
  private count=0
  private sequence=0
  private done=false
  private partial=false
  private node?:AudioWorkletNode
  private closed=false
  private paused=false
  constructor(private context:AudioContext,private report:(state:PlaybackState)=>void){}
  static async create(report:(state:PlaybackState)=>void,prepared?:AudioContext){
    const context=prepared??new AudioContext()
    // 在点击手势内恢复音频权限，随后网络等待不会丢失播放授权。
    const resume=context.resume()
    const player=new SpeechAudio(context,report)
    try{
      await Promise.all([resume,context.audioWorklet.addModule('/speech-playback.worklet.js')])
      player.node=new AudioWorkletNode(context,'mailuo-speech-playback',{numberOfInputs:0,numberOfOutputs:1,outputChannelCount:[1]})
      player.node.port.onmessage=({data}:MessageEvent<PlaybackState>)=>{if(!player.closed&&!player.paused)report(data)}
      player.node.connect(context.destination)
      return player
    }catch(failure){await context.close();throw failure}
  }
  append(frame:SpeechFrame){
    if(this.closed||this.done||this.partial)return
    if(frame.error)throw new Error(frame.error)
    if(frame.done){
      if(frame.cancelled)throw new Error('朗读已停止')
      if(frame.frames!==this.sequence||frame.samples!==this.count||!this.count)throw new Error('朗读音频不完整，已收到的音频可重听')
      this.done=true;this.node?.port.postMessage({type:'done'});return
    }
    if(frame.sequence!==this.sequence||!frame.pcm||!frame.sampleRate||!frame.voiceProfile)throw new Error('朗读音频顺序无效')
    if(this.rate&&(this.rate!==frame.sampleRate||this.profile!==frame.voiceProfile))throw new Error('朗读声音配置发生变化，已停止接收')
    this.rate=frame.sampleRate;this.profile=frame.voiceProfile
    const binary=atob(frame.pcm)
    if(binary.length%2)throw new Error('朗读音频采样无效')
    const samples=new Float32Array(binary.length/2)
    for(let i=0;i<samples.length;i++){const v=binary.charCodeAt(i*2)|(binary.charCodeAt(i*2+1)<<8);samples[i]=(v>32767?v-65536:v)/32768}
    if(this.count+samples.length>this.rate*1200)throw new Error('本次朗读超过20分钟，请分段朗读')
    this.frames.push(samples);this.count+=samples.length;this.sequence++
    this.enqueue(samples)
  }
  private enqueue(samples:Float32Array){const copy=samples.slice();this.node?.port.postMessage({type:'append',rate:this.rate,samples:copy},[copy.buffer])}
  pause(){this.paused=true;this.node?.port.postMessage({type:'pause'})}
  async resume(){this.paused=false;await this.context.resume();this.node?.port.postMessage({type:'resume'})}
  async restart(){
    this.node?.port.postMessage({type:'reset'})
    for(const frame of this.frames)this.enqueue(frame)
    if(this.done||this.partial)this.node?.port.postMessage({type:'done'})
    await this.resume()
  }
  /** 失败后仍允许听完已经收到的音频，不会假装全文完成。 */
  finishPartial(){this.partial=true;this.node?.port.postMessage({type:'done'})}
  snapshot(){return {frames:this.sequence,samples:this.count,complete:this.done,voiceProfile:this.profile,sampleRate:this.rate}}
  async close(){if(this.closed)return;this.closed=true;this.node?.disconnect();this.frames=[];await this.context.close()}
}
