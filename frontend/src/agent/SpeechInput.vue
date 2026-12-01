<script setup lang="ts">
import {Mic,LoaderCircle} from 'lucide-vue-next'
import SpeechNotice from './SpeechNotice.vue'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { encodeSpeechWav, recognizeSpeech, proofreadSpeech } from '../application/speech'
import { errorMessage } from '../api/workstation'
import { pauseSpeechPlayback } from '../application/speech-playback'
import type { Recognition } from '../api/speech'
import type {SpeechCandidate,SpeechContextPack} from '../api/speech-lexicon'
import {recordHumanSpeechFeedback,undoHumanSpeechFeedback,isSpeechAuthorizationFailure} from '../application/speech-lexicon'
import {inputVocabulary,vocabularyWithin,speechRecognitionContext,uncertainSpeechCandidates,resolvePeopleInDialogue,humanSpeechCorrection,lastSpeechInputTiming} from '../application/speech-input-processing'

const props = defineProps<{ disabled?: boolean; contextKey?: string; draftId?: string; context?:string; formInput?:boolean }>()
const emit = defineEmits<{ submit: [text: string]; insert: [text: string]; busy: [active: boolean] }>()
const active=ref(false), recording=ref(false), finishing=ref(false), recognizing=ref(false), proofreading=ref(false), preparing=ref(false)
const seconds=ref(0), error=ref(''), audio=ref(''), result=ref<Recognition>()
const checking=ref(false),reviewing=ref(false),reviewText=ref(''),remember=ref(true),candidates=ref<SpeechCandidate[]>([])
const learningNotice=ref(''),feedbackEvent=ref(''),undoing=ref(false)
const levels=ref<number[]>(Array(56).fill(0))
const processing=computed(()=>preparing.value||finishing.value||recognizing.value||proofreading.value||checking.value)
const canSend=computed(()=>active.value&&!processing.value&&(recording.value||!!audio.value||!!result.value?.text))
const status=computed(()=>preparing.value?'正在打开麦克风':finishing.value?'正在结束录音':recognizing.value?'正在识别语音':proofreading.value?'正在核对术语':checking.value?'正在核对专名':reviewing.value?'请核对姓名或术语':recording.value?'正在聆听':error.value?(audio.value||result.value?.text?'录音已保留':'语音输入'):'录音已就绪')
const duration=computed(()=>Math.floor(seconds.value/60).toString().padStart(2,'0')+':'+(seconds.value%60).toString().padStart(2,'0'))
let context: AudioContext|undefined, stream: MediaStream|undefined, node: AudioWorkletNode|undefined
let frames: Float32Array[]=[], timer: ReturnType<typeof setInterval>|undefined, request=0, lastLevelAt=0,utteranceContext=''
let lexiconPreparation:Promise<SpeechContextPack>|undefined,utteranceKey=''

function release() {
  if(timer)clearInterval(timer);timer=undefined
  stream?.getTracks().forEach(track=>track.stop());stream=undefined
  node?.disconnect();node=undefined;void context?.close();context=undefined;recording.value=false
}
function cancel(){
  request++;release();frames=[];audio.value='';result.value=undefined;error.value='';levels.value=Array(56).fill(0)
  active.value=false;preparing.value=false;finishing.value=false;recognizing.value=false;proofreading.value=false;emit('busy',false)
  checking.value=false;reviewing.value=false;reviewText.value='';candidates.value=[];lexiconPreparation=undefined
}
watch(()=>[props.contextKey,props.draftId],cancel)
watch(()=>props.disabled,value=>{if(value)cancel()})
onBeforeUnmount(cancel)

async function start(){
  if(props.disabled||active.value)return
  // 先暂停扬声器播放，避免把助手的朗读重新采进麦克风。
  pauseSpeechPlayback()
  const token=++request
  learningNotice.value='';feedbackEvent.value=''
  utteranceContext=(props.context||'').slice(-3000)
  utteranceKey=props.contextKey||props.draftId||'ordinary-new'
  lexiconPreparation=inputVocabulary(utteranceContext,utteranceKey,true)
  void lexiconPreparation.catch(()=>{})
  active.value=true;preparing.value=true;error.value='';result.value=undefined;audio.value='';seconds.value=0
  levels.value=Array(56).fill(0);lastLevelAt=0;emit('busy',true)
  try{
    context=new AudioContext()
    const workletReady=context.audioWorklet.addModule('/speech-capture.worklet.js');void workletReady.catch(()=>{})
    const captured=await navigator.mediaDevices.getUserMedia({audio:{channelCount:1,echoCancellation:true,noiseSuppression:true}})
    if(token!==request){captured.getTracks().forEach(track=>track.stop());return}
    stream=captured;await workletReady
    if(token!==request||!context)return
    frames=[];node=new AudioWorkletNode(context,'mailuo-speech-capture')
    node.port.onmessage=event=>{
      if(token!==request||!event.data.frame)return
      const frame=event.data.frame as Float32Array;frames.push(frame)
      // 从真实采样计算音量，20Hz更新波纹；静音保持平线。
      const now=performance.now()
      if(now-lastLevelAt>=50){
        let sum=0;for(const sample of frame)sum+=sample*sample
        const level=Math.min(1,Math.sqrt(sum/Math.max(1,frame.length))*7)
        levels.value=[...levels.value.slice(1),level];lastLevelAt=now
      }
    }
    const silence=context.createGain();silence.gain.value=0
    context.createMediaStreamSource(captured).connect(node).connect(silence).connect(context.destination)
    await context.resume()
    if(token!==request)return
    recording.value=true;timer=setInterval(()=>{seconds.value++;if(seconds.value>=40)void finishRecording()},1000)
  }catch(failure){
    if(token!==request)return
    release();emit('busy',false)
    error.value=failure instanceof DOMException&&failure.name==='NotAllowedError'?'请允许客户端使用麦克风。':'无法打开麦克风，请检查输入设备。'
  }finally{if(token===request)preparing.value=false}
}

async function finishRecording(){
  if(!recording.value||!context||finishing.value)return
  const token=request,rate=context.sampleRate
  recording.value=false;finishing.value=true
  if(timer)clearInterval(timer);timer=undefined
  try{
    if(node){
      const captured=node
      await new Promise<void>(resolve=>{
        const previous=captured.port.onmessage,fallback=setTimeout(resolve,200)
        captured.port.onmessage=event=>{if(event.data.stopped){clearTimeout(fallback);resolve()}else previous?.call(captured.port,event)}
        captured.port.postMessage('stop')
      })
    }
    if(token!==request)return
    audio.value=encodeSpeechWav(frames,rate);release();frames=[]
  }catch(failure){if(token===request){release();error.value=errorMessage(failure);emit('busy',false)}}
  finally{if(token===request)finishing.value=false}
}

async function send(){
  if(props.disabled||!canSend.value)return
  if(reviewing.value){await confirmReview();return}
  const token=request
  if(recording.value)await finishRecording()
  if(token!==request||props.disabled||!audio.value)return
  error.value='';emit('busy',true)
  checking.value=true
  const started=performance.now(),timing={preprocessMs:0,recognizeMs:0,lookupMs:0,proofreadMs:0,totalMs:0,words:0,review:false}
  try{
    const preparedAt=performance.now(),pack=await vocabularyWithin(lexiconPreparation||inputVocabulary(utteranceContext,utteranceKey))
    if(token!==request||props.disabled)return
    timing.preprocessMs=performance.now()-preparedAt;timing.words=pack.words.length
    if(!result.value?.text){
      recognizing.value=true;checking.value=false
      const asrAt=performance.now(),value=await recognizeSpeech(audio.value,speechRecognitionContext(utteranceContext,pack.words))
      if(token!==request)return
      timing.recognizeMs=performance.now()-asrAt
      recognizing.value=false
      if(value.silent||!value.text.trim()){audio.value='';error.value='没有识别到有效语音，请重新录音。';return}
      result.value=value
    }
    let text=result.value.text
    checking.value=true
    const lookupAt=performance.now(),recognizedPack=await vocabularyWithin(inputVocabulary(text,utteranceKey))
    if(token!==request||props.disabled)return
    timing.lookupMs=performance.now()-lookupAt;checking.value=false
    const uncertain=uncertainSpeechCandidates(recognizedPack)
    const peopleQuestion=resolvePeopleInDialogue(text,uncertain)
    if(!peopleQuestion&&(uncertain.some(c=>['EMPLOYEE','CUSTOMER_PERSON','CUSTOMER_COMPANY'].includes(c.term.kind))||uncertain.length>1)){
      candidates.value=recognizedPack.candidates.filter(c=>c.score>=70).slice(0,4);reviewText.value=text;remember.value=true;reviewing.value=true
      timing.review=true;timing.totalMs=performance.now()-started;lastSpeechInputTiming.value=timing;return
    }
    if(uncertain.length&&!peopleQuestion){
      proofreading.value=true;const proofAt=performance.now()
      try {
        const revised=await proofreadSpeech(text,speechRecognitionContext(utteranceContext,recognizedPack.words))
        if(revised.status==='checked' && revised.text.trim())text=revised.text
      } catch(failure) {
        // 校对是可选优化，不阻断原话发送，也不能绕过会话或权限失效。
        if(isSpeechAuthorizationFailure(failure))throw failure
      }finally{timing.proofreadMs=performance.now()-proofAt}
    }
    if(token!==request||props.disabled)return
    timing.totalMs=performance.now()-started;lastSpeechInputTiming.value=timing
    cancel();emit('submit',text)
  }catch(failure){if(token===request)error.value=errorMessage(failure)}
  finally{if(token===request){recognizing.value=false;proofreading.value=false;checking.value=false;emit('busy',reviewing.value)}}
}
async function confirmReview(original=false){
  if(processing.value||props.disabled||!result.value?.text)return
  const token=request,text=original?result.value.text:reviewText.value.trim();if(!text)return
  let event='',notice='';checking.value=true;emit('busy',true)
  try{
    const feedback=!original&&remember.value?humanSpeechCorrection(result.value.text,text,candidates.value,utteranceKey):undefined
    if(feedback){try{await recordHumanSpeechFeedback(feedback);event=feedback.eventId;notice='已记住本次人工改字，仅用于本人的候选排序。'}catch(failure){if(isSpeechAuthorizationFailure(failure))throw failure;notice='文字照常发送，本次个人纠错未保存。'}}
    if(token!==request||props.disabled)return
    cancel();feedbackEvent.value=event;learningNotice.value=notice;emit('submit',text)
  }catch(failure){if(token===request)error.value=errorMessage(failure)}
  finally{if(token===request){checking.value=false;emit('busy',reviewing.value)}}
}
async function undoCorrection(){const id=feedbackEvent.value;if(!id||undoing.value)return;undoing.value=true;try{await undoHumanSpeechFeedback(id);if(feedbackEvent.value===id){feedbackEvent.value='';learningNotice.value='本次个人纠错已撤销。'}}catch(failure){learningNotice.value='未能撤销：'+errorMessage(failure)}finally{undoing.value=false}}
async function recordAgain(){cancel();await start()}
function insert(){if(result.value?.text){const text=result.value.text;cancel();emit('insert',text)}}
defineExpose({active,recording,processing,canSend,start,send,cancel})
</script>

<template>
  <section v-show="active" class="speech-input" :class="{'is-recording':recording,'is-processing':processing,'has-error':!!error}" aria-label="语音输入区" :aria-busy="processing">
    <div class="speech-caption" role="status" aria-live="polite">
      <span class="speech-status"><span class="speech-state-icon"><LoaderCircle v-if="processing" :size="15" class="speech-input-spinner" aria-hidden="true" /><Mic v-else :size="15" aria-hidden="true" /></span>{{status}}</span>
      <time v-if="!preparing && !recognizing && !proofreading">{{duration}}</time>
    </div>
    <div v-if="!reviewing" class="speech-waveform" aria-hidden="true"><i v-for="(level,index) in levels" :key="index" :style="{height:(3+level*33)+'px'}" /></div>
    <div v-if="reviewing" class="speech-review">
      <p>可能涉及：<span v-for="candidate in candidates" :key="candidate.term.id">{{candidate.term.text}}</span>。请核对文字，系统不会自动替换姓名。</p>
      <textarea v-model="reviewText" aria-label="核对语音文字" rows="3" :disabled="processing" />
      <label><input v-model="remember" type="checkbox" :disabled="processing">记住这处人工改字，仅本人使用</label>
      <div><button type="button" :disabled="processing||!reviewText.trim()" @click="confirmReview()">{{formInput?'确认文字并填入':'确认文字并发送'}}</button><button type="button" :disabled="processing" @click="confirmReview(true)">{{formInput?'填入原话':'保留原话发送'}}</button></div>
    </div>
    <p v-if="recording" class="speech-hint">{{formInput?'说完点击完成录入':'说完点击右侧发送'}}</p>
    <p v-else-if="!processing && !error && !reviewing" class="speech-hint">{{formInput?'已达40秒，点击完成录入':'已达40秒，点击发送'}}</p>
    <p v-else-if="processing" class="speech-hint">可随时取消本次语音</p>
    <SpeechNotice v-if="error" :title="formInput ? '语音未能填入' : '语音未能发送'" :message="error">
      <button v-if="canSend" type="button" @click="send">{{formInput?'重试录入':'重试发送'}}</button><button v-else type="button" @click="recordAgain">重新录音</button>
      <template v-if="result?.text"><button type="button" @click="insert">转为文字编辑</button><div class="speech-transcript"><span>已识别文字</span><p>{{result.text}}</p></div></template>
    </SpeechNotice>
  </section>
  <p v-if="learningNotice" class="speech-learning" role="status">{{learningNotice}}<button v-if="feedbackEvent" type="button" :disabled="undoing" @click="undoCorrection">撤销本次纠错</button></p>
</template>
<style scoped>
.speech-input{min-height:108px;padding:11px 12px 9px;border:1px solid color-mix(in srgb,var(--brand) 11%,var(--line));border-radius:10px;background:linear-gradient(135deg,var(--brand-soft),var(--surface));font-size:12px;line-height:1.5}
.speech-caption{display:flex;align-items:center;justify-content:space-between;gap:10px;min-height:26px;color:var(--muted)}
.speech-status{display:inline-flex;align-items:center;gap:8px;color:var(--text);font-weight:550}.speech-state-icon{display:grid;place-items:center;width:25px;height:25px;border-radius:7px;background:var(--surface);color:var(--brand)}
.speech-caption time{font-variant-numeric:tabular-nums;font-size:11px;letter-spacing:.5px;padding:3px 7px;border:1px solid var(--line);border-radius:5px;background:var(--surface)}
.speech-waveform{display:flex;align-items:center;justify-content:center;gap:clamp(2px,.5vw,5px);height:43px;overflow:hidden;color:var(--brand);margin:3px 0 1px}
.speech-waveform i{display:block;flex:0 1 4px;min-width:2px;border-radius:4px;background:currentColor;transition:height 65ms linear;opacity:.75}
.speech-hint{margin:0;text-align:center;font-size:11px;color:var(--muted)}
.is-processing .speech-waveform{opacity:.35}.has-error .speech-waveform{display:none}.has-error{background:var(--surface-quiet)}
.speech-transcript{flex-basis:100%;max-height:100px;overflow:auto;margin-top:3px;padding:8px 9px;border-radius:5px;background:var(--surface);white-space:pre-wrap;color:var(--text)}.speech-transcript span{display:block;font-size:10px;color:var(--muted);margin-bottom:3px}.speech-transcript p{margin:0;font-size:12px;font-weight:400}
.speech-input-spinner{animation:speech-input-spin 1.1s linear infinite}@keyframes speech-input-spin{to{transform:rotate(360deg)}}
.speech-review{display:grid;gap:8px}.speech-review p{margin:0;color:var(--muted);font-size:12px}.speech-review p span{display:inline-block;margin:2px 3px;padding:1px 5px;background:var(--surface);border:1px solid var(--line);border-radius:4px;color:var(--text)}.speech-review textarea{width:100%;box-sizing:border-box;padding:8px;border:1px solid var(--line);border-radius:6px;background:var(--surface);color:var(--text);font:inherit;resize:vertical}.speech-review label{display:flex;align-items:center;gap:5px;font-size:11px;color:var(--muted)}.speech-review>div{display:flex;gap:10px;flex-wrap:wrap}.speech-review button,.speech-learning button{border:1px solid var(--line);border-radius:5px;padding:5px 8px;background:var(--surface);color:var(--brand);font:inherit;cursor:pointer}.speech-learning{margin:4px 0;color:var(--muted);font-size:11px}.speech-learning button{margin-left:8px}
@media(prefers-reduced-motion:reduce){.speech-waveform i{transition:none}.speech-input-spinner{animation:none}}
</style>
