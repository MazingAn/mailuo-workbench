import {createReplyProjection} from './dsh-transcript.mjs'
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import type {ReplyEvent} from '../api/reply-stream'
import {ReplySpeaker,replyAutoRead} from './reply-speech'
import {viewer} from './session'
import {errorMessage} from '../api/workstation'
import {loadCurrentSpeechVoice} from './speech-voice'

export function useReplyStream(){
  const text=ref(''),phase=ref<ReplyEvent['phase']>('preparing'),active=ref(false),audioState=ref(''),audioError=ref(''),paused=ref(false)
  let speaker:ReplySpeaker|undefined,sequence=0,token=0,readThisReply=false,restartAfterReset=false
  const status=computed(()=>phase.value==='preparing'?'正在准备上下文…':phase.value==='thinking'?'模型正在思考…':phase.value==='tools'?'正在查阅资料…':phase.value==='complete'?'回复已完成':'正在回复…')
  function startSpeaker(){audioState.value='buffering';audioError.value='';const current=token;speaker=new ReplySpeaker(state=>{if(current===token){audioState.value=state.state;if(state.state==='paused')paused.value=true}},failure=>{if(current===token){audioError.value=errorMessage(failure);audioState.value='stopped';paused.value=false}},()=>{if(current===token){audioState.value='stopped';paused.value=false}})}
  let projection = createReplyProjection()
  function begin(){
    projection = createReplyProjection()
    const previous=speaker;speaker=undefined;void previous?.stop().catch(()=>{});token++;text.value='';phase.value='preparing';active.value=true;sequence=0;audioError.value='';audioState.value='';paused.value=false
    readThisReply=replyAutoRead.value;restartAfterReset=false;if(readThisReply)startSpeaker()
  }
  function receive(event:ReplyEvent){
    if(!active.value)return
    if(event.sequence!==sequence++){fail();throw new Error('对话片段顺序错误，请重试')}
    phase.value=event.phase
    if(event.kind==='delta'){text.value=projection.delta(event.text);if(restartAfterReset){restartAfterReset=false;startSpeaker()}speaker?.feed(text.value)}
    if(event.kind==='reset'){projection=createReplyProjection();text.value=projection.delta(event.text);void speaker?.stop().catch(()=>{});speaker=undefined;audioState.value='';paused.value=false;restartAfterReset=readThisReply}
  }
  function complete(finalText:string){if(restartAfterReset&&finalText.trim()){restartAfterReset=false;startSpeaker()}text.value=projection.complete(finalText);phase.value='complete';active.value=false;if(speaker&&Array.from(finalText).length>5000)audioError.value='本条回复较长，自动朗读覆盖前5000字，完整正文已保留';speaker?.feed(finalText,true)}
  function fail(){readThisReply=false;restartAfterReset=false;active.value=false;audioState.value='stopped';paused.value=false;void speaker?.stop().catch(()=>{});speaker=undefined}
  function toggleAudio(){if(!speaker)return;if(paused.value){paused.value=false;void speaker.resume().catch(failure=>audioError.value=errorMessage(failure))}else{paused.value=true;speaker.pause()}}
  function stopAudio(){readThisReply=false;restartAfterReset=false;void speaker?.stop().catch(failure=>audioError.value=errorMessage(failure));speaker=undefined;audioState.value='stopped';paused.value=false}
  function replayAudio(){
    const current=token
    void(async()=>{
      const voice=await loadCurrentSpeechVoice()
      if(current!==token||!speaker)return
      if(speaker.voiceProfile!==voice.id){await speaker.stop();if(current!==token)return;startSpeaker();speaker?.feed(text.value,true)}
      else await speaker.restart()
      paused.value=false
    })().catch(failure=>audioError.value=errorMessage(failure))
  }
  watch(()=>viewer.value?.employeeId,()=>{fail();text.value=''})
  watch(replyAutoRead,value=>{if(!value)stopAudio()})
  onBeforeUnmount(()=>{token++;fail()})
  return {text,phase,active,status,audioState,audioError,paused,begin,receive,complete,fail,toggleAudio,stopAudio,replayAudio}
}
