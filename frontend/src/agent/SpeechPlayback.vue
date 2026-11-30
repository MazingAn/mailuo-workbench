<script setup lang="ts">
import SpeechControls from './SpeechControls.vue'
import SpeechNotice from './SpeechNotice.vue'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { streamSpeech, updateSpeechText, cancelSpeech, waitForSpeechOutput, speechOutputRoute, type SpeechRoute } from '../application/speech'
import { claimSpeechPlayback, speechChunks } from '../application/speech-playback'
import { SpeechAudio, type PlaybackState } from '../application/speech-audio'
import { errorMessage } from '../api/workstation'
import { loadCurrentSpeechVoice } from '../application/speech-voice'
const props=defineProps<{text:string;disabled?:boolean;draftId?:string;contextKey?:string;previewSpeaker?:string}>()
const phase=ref<'idle'|'warming'|'recovering'|'generating'|'buffering'|'playing'|'paused'|'stopping'|'finished'>('idle'),error=ref('')
const plain=computed(()=>speechChunks(props.text).join(''))

let player:SpeechAudio|undefined,job:{id:string;route:SpeechRoute;preview:boolean}|undefined,version=0,release:(()=>void)|undefined
async function expectedVoice(){return props.previewSpeaker?{id:`qwen3-${props.previewSpeaker}-preview-v1`}:loadCurrentSpeechVoice()}
function observe(state:PlaybackState){
  if(phase.value==='paused'||phase.value==='stopping')return
  phase.value=state.state
  window.dispatchEvent(new CustomEvent('mailuo-speech-state',{detail:{...state,...player?.snapshot()}}))
}
function pause(){player?.pause();if(phase.value!=='idle'&&phase.value!=='finished')phase.value='paused'}
function isPaused(){return phase.value==='paused'}
async function stop(){
  const token=++version,active=job;phase.value='stopping';player?.pause()
  try{
    if(active)await cancelSpeech(active.id,active.route,active.preview)
    if(token!==version)return
    job=undefined;await player?.close();player=undefined;release?.();release=undefined;phase.value='idle'
  }catch(failure){if(token===version){phase.value='paused';error.value='停止尚未确认：'+errorMessage(failure)}throw failure}
}
function reset(){error.value='';void stop().catch(()=>{})}
watch(()=>[props.contextKey,props.draftId,props.text,props.previewSpeaker,speechOutputRoute.value],reset)
onBeforeUnmount(reset)
async function ready(token:number,route:SpeechRoute){
  await waitForSpeechOutput(route,()=>token===version,state=>{if(token===version&&phase.value!=='paused')phase.value=state})
}
async function play(){
  if(phase.value==='stopping'||!plain.value)return
  if(['playing','buffering','generating','warming','recovering'].includes(phase.value)){pause();return}
  if(player){
    const token=version,voice=await expectedVoice()
    if(token!==version)return
    if(player.snapshot().voiceProfile!==voice.id){await stop();await play();return}
    release=await claimSpeechPlayback(stop,pause)
    const restart=phase.value==='finished';phase.value='buffering'
    if(restart)await player.restart();else await player.resume()
    return
  }
  const token=++version,route=props.previewSpeaker?'server':speechOutputRoute.value,preview=!!props.previewSpeaker
  error.value='';phase.value='generating'
  const opening=SpeechAudio.create(observe)
  try{
    release=await claimSpeechPlayback(stop,pause)
    const opened=await opening
    if(token!==version){await opened.close();return}
    player=opened;if(isPaused())player.pause()
    await ready(token,route)
    if(token!==version)return
    job={id:crypto.randomUUID(),route,preview}
    let frameError:unknown,finishing:Promise<unknown>|undefined
    const text=plain.value,id=job.id
    const final=await streamSpeech(plain.value,job.id,route,frame=>{
      if(token!==version||frameError)return
      if(frame.ready){if(!preview)finishing=updateSpeechText(text,id,route,true).catch(failure=>{frameError=failure;void cancelSpeech(id,route).catch(()=>{})});return}
      try{player?.append(frame)}catch(failure){frameError=failure;player?.finishPartial();void cancelSpeech(id,route,preview).catch(()=>{})}
    },!preview,()=>token===version,props.previewSpeaker)
    await finishing
    if(token!==version)return
    job=undefined
    if(frameError)throw frameError
    if(final.error||final.cancelled)throw new Error(final.error||'朗读已停止')
    if(final.generationSessions!==1||final.textComplete!==true||final.textCharacters!==Array.from(text).length)throw new Error('连续朗读正文未传输完整')
    player?.append(final)
  }catch(failure){
    const opened=await opening.catch(()=>undefined)
    if(token!==version){if(opened&&opened!==player)await opened.close();return}
    error.value=errorMessage(failure);job=undefined
    if(player?.snapshot().samples){player.finishPartial();if(!isPaused())phase.value='buffering'}
    else{await opened?.close();player=undefined;phase.value='idle';release?.();release=undefined}
  }
}
async function restart(){if(!player)return;const token=version,voice=await expectedVoice();if(token!==version)return;if(player.snapshot().voiceProfile!==voice.id){await stop();await play();return}release=await claimSpeechPlayback(stop,pause);phase.value='buffering';await player.restart()}
async function retry(){await stop();error.value='';await play()}
function toggle(){void(error.value?retry():play()).catch(failure=>error.value=errorMessage(failure))}
function stopPlayback(){void stop().then(()=>{error.value=''}).catch(()=>{})}
function replay(){void restart().catch(failure=>error.value=errorMessage(failure))}
</script>
<template><div class="speech-playback">
  <SpeechControls :phase="error?'error':phase" :disabled="phase==='stopping'||(disabled&&phase==='idle')" :idle-label="previewSpeaker?'试听所选音色':props.text.length>5000?'朗读前5000字':'朗读'" @toggle="toggle" @stop="stopPlayback" @replay="replay" />
  <p v-if="phase==='recovering'&&!error" class="speech-recovery-note" role="status">正在恢复语音服务，首次恢复需加载模型，可随时停止等待。</p>
  <SpeechNotice v-if="error" title="朗读未完成" :message="error"><span>文字回复已保留，可重试朗读。</span></SpeechNotice>
</div></template>
<style scoped>.speech-playback{max-width:100%;font-size:12px}.speech-recovery-note{margin:5px 0;color:var(--muted);font-size:11px;line-height:1.6}</style>
