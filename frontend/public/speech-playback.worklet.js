/* 单一音频时钟、保留播放位置；24k模型采样在此连续重采样到实际输出设备。 */
class SpeechPlaybackProcessor extends AudioWorkletProcessor {
  constructor() {
    super();this.queue=[];this.offset=0;this.available=0;this.fraction=0;this.rate=24000
    this.paused=false;this.done=false;this.waiting=true;this.finished=false;this.played=0;this.underruns=0;this.tick=0;this.started=false
    this.port.onmessage=({data})=>{
      if(data.type==='append'){this.rate=data.rate;this.queue.push(data.samples);this.available+=data.samples.length}
      if(data.type==='done')this.done=true
      if(data.type==='pause'){this.paused=true;this.report('paused')}
      if(data.type==='resume'){this.paused=false;this.finished=false}
      if(data.type==='reset'){this.queue=[];this.offset=0;this.available=0;this.fraction=0;this.done=false;this.waiting=true;this.finished=false;this.played=0;this.underruns=0;this.started=false}
    }
  }
  peek(ahead){let index=this.offset+ahead;for(const chunk of this.queue){if(index<chunk.length)return chunk[index];index-=chunk.length}return 0}
  consume(){this.offset++;this.available--;if(this.queue[0]&&this.offset>=this.queue[0].length){this.queue.shift();this.offset=0}}
  report(state){this.port.postMessage({state,positionMs:Math.round(this.played/this.rate*1000),bufferMs:Math.round(this.available/this.rate*1000),underruns:this.underruns})}
  process(_inputs,outputs){
    const output=outputs[0]?.[0];if(!output)return true
    output.fill(0)
    if(this.paused||this.finished)return true
    if(this.waiting){
      if(!this.done&&this.available<this.rate*0.6)return true
      this.waiting=false
      if(this.available){this.started=true;this.report('playing')}
    }
    for(let i=0;i<output.length;i++){
      if(this.available===0){
        if(this.done){this.finished=true;this.report('finished');return true}
        else{this.waiting=true;if(this.started)this.underruns++;this.report('buffering')}
        break
      }
      output[i]=this.peek(0)*(1-this.fraction)+this.peek(Math.min(1,this.available-1))*this.fraction
      this.fraction+=this.rate/sampleRate
      while(this.fraction>=1&&this.available>0){this.consume();this.played++;this.fraction--}
    }
    this.tick+=output.length
    if(this.tick>=sampleRate/4){this.tick=0;this.report(this.waiting?'buffering':'playing')}
    return true
  }
}
registerProcessor('mailuo-speech-playback',SpeechPlaybackProcessor)
