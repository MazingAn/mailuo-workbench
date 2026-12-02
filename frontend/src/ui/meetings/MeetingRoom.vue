<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, RouterLink } from 'vue-router'
import { ElButton } from 'element-plus'
import { FileText, Mic, Square, RefreshCw, Sparkles, ListChecks, Link2, ClipboardList, Pencil, CheckCircle2, Info, CalendarDays, MapPin, UsersRound, ArrowLeft, AudioLines, Plus } from 'lucide-vue-next'
import type { Insights, Meeting, MeetingAction, SpeakerGroup } from '../../api/meetings'
import { errorMessage } from '../../api/workstation'
import { displayTime, materialUrl, meetings, meetingStatus } from '../../application/meetings'
import { useMeetingRecorder } from '../../application/meeting-recorder'
import { personalMeetingReview } from '../../application/meeting-personal-review'
import { viewer } from '../../application/session'
import MeetingBudgetIndicator from './MeetingBudgetIndicator.vue'
import MeetingSpeakers from './MeetingSpeakers.vue'
import MeetingTranscript from './MeetingTranscript.vue'
import { confirmAction } from '../primitives/confirm-action'

const props=defineProps<{meeting:Meeting}>(), emit=defineEmits<{updated:[meeting:Meeting];refresh:[]}>()
const speaker=ref(''), note=ref(''), noteId=ref(crypto.randomUUID()), busy=ref(''), error=ref('')
const insights=ref<Insights>(), insightsBusy=ref(false), insightError=ref(''), actions=ref<MeetingAction[]>([])
const originals=ref<MeetingAction[]>([])
const people=computed(()=>props.meeting.participants??[])
const nameOf=(id:string|null)=>people.value.find(p=>p.id===id)?.name??(id===viewer.value?.employeeId?viewer.value.displayName:id||'待指定')
const attendees=computed(()=>[...new Set([props.meeting.hostId,...props.meeting.participantIds])])
const host=computed(()=>props.meeting.canConfirm??(props.meeting.hostId===viewer.value?.employeeId))
const live=computed(()=>['SCHEDULED','IN_PROGRESS'].includes(props.meeting.status))
const recorder=useMeetingRecorder(()=>props.meeting,value=>emit('updated',value))
const {recording,opening,stopping,processing,queued,queueFull,error:audioError,deviceNotice,active}=recorder
let alive=true, analysisRequested=false, timer:ReturnType<typeof setTimeout>|undefined
let initializedMinutes=''
const transcript=ref<InstanceType<typeof MeetingTranscript>>()
const editing=ref('')
const excluded=ref<string[]>([])
const chosen=computed(()=>actions.value.filter(a=>!excluded.value.includes(a.id)))
const incomplete = computed(()=>chosen.value.some(a=>!a.title.trim() || !a.ownerId))
function toggle(id:string){excluded.value=excluded.value.includes(id)?excluded.value.filter(v=>v!==id):[...excluded.value,id]}
function source(key:string){return props.meeting.minutes?.sources?.[key]}
function sourceTime(key:string){
  const seg=props.meeting.segments.find(s=>s.id===source(key))
  return seg?new Date(seg.recordedAt).toLocaleTimeString('zh-CN',{hour12:false}):''
}
const compactPanel=ref<'main'|'related'>('main')
const personalReview = computed(() => personalMeetingReview(props.meeting, viewer.value?.employeeId))
async function reveal(key:string){ await revealSegment(source(key)) }
async function revealSegment(id:string|undefined){
  if(!id)return
  compactPanel.value='related'
  await nextTick()
  await transcript.value?.reveal(id)
}
async function searchKeyword(word:string){
  compactPanel.value='main'
  await nextTick()
  transcript.value?.search(word)
}
watch(live,()=>{compactPanel.value='main'})
const hasDraftEdits = computed(()=>excluded.value.length>0 || JSON.stringify(originals.value)!==JSON.stringify(actions.value))
watch(()=>[props.meeting.minutes?.generatedAt, props.meeting.status] as const,()=>{
  const minutes=props.meeting.minutes
  const key=minutes?.generatedAt+':'+props.meeting.status
  if(minutes && initializedMinutes!==key){
    initializedMinutes=key;excluded.value=[]
    actions.value=minutes.actions.map(a=>({...a}));originals.value=minutes.actions.map(a=>({...a}))
  }
  if(!live.value && recording.value)void recorder.stop()
},{immediate:true})
watch([speaker,note],()=>{noteId.value=crypto.randomUUID()},{flush:'sync'})

const bindingKey=computed(()=>(props.meeting.speakerGroups??[]).map(g=>g.id+':'+g.revision).join('|'))
async function analyze(){
  if(!alive||!live.value||!props.meeting.segments.length)return
  if(insightsBusy.value){analysisRequested=true;return}
  insightsBusy.value=true;insightError.value='';analysisRequested=false
  const key=bindingKey.value
  try{const value=await meetings.insights(props.meeting.id);if(alive && key===bindingKey.value)insights.value=value}
  catch(failure){if(alive)insightError.value=errorMessage(failure)}
  finally{
    insightsBusy.value=false
    if(alive&&analysisRequested)scheduleAnalysis()
  }
}
function scheduleAnalysis(){
  if(!live.value||!props.meeting.segments.length||timer)return
  timer=setTimeout(()=>{timer=undefined;void analyze()},600)
}
watch(()=>props.meeting.segments.length,scheduleAnalysis,{immediate:true})
watch(bindingKey,()=>{insights.value=undefined;scheduleAnalysis()})
async function guard(){
  if(busy.value)return false
  if(!active.value&&!note.value.trim()&&(!host.value||props.meeting.status!=='DRAFT'||!hasDraftEdits.value))return true
  try{await confirmAction('离开将丢弃尚未保存的录音、现场记录或任务修改。','离开会议？',{confirmButtonText:'离开会议',cancelButtonText:'留在会议'});return true}
  catch{return false}
}
onBeforeRouteLeave(guard);onBeforeRouteUpdate((to,from)=>to.params.id===from.params.id||guard())
onBeforeUnmount(()=>{alive=false;if(timer)clearTimeout(timer)})
async function saveNote(){
  if(!note.value.trim()||busy.value||!live.value)return
  busy.value='note';error.value=''
  try{
    const result=await meetings.append(props.meeting.id,{id:noteId.value,text:note.value.trim(),speaker:speaker.value.trim()||'现场记录'})
    emit('updated',result);note.value=''
  }catch(failure){error.value=errorMessage(failure)}finally{busy.value=''}
}
async function finish(){
  if(busy.value||active.value||note.value.trim())return
  busy.value='minutes';error.value=''
  try{
    await confirmAction('结束后将根据已保存的发言生成纪要草稿，主持人确认后才会派发待办。','结束会议？',{confirmButtonText:'结束并生成纪要'})
    emit('updated',await meetings.minutes(props.meeting.id))
  }catch(failure){if(failure!=='cancel'&&failure!=='close')error.value=errorMessage(failure)}finally{busy.value=''}
}
async function bindSpeaker(group:SpeakerGroup,participantId:string|null) {
  if(busy.value)return
  const wasDraft=props.meeting.status==='DRAFT'
  busy.value='speaker';error.value=''
  try{
    if(wasDraft && hasDraftEdits.value)await confirmAction('将根据确认后的发言人重新生成纪要，当前任务编辑会被替换。','更新发言人？',{confirmButtonText:'更新并重新生成',cancelButtonText:'保留编辑'})
    const changed=await meetings.bindSpeaker(props.meeting.id,{speakerGroupId:group.id,participantId,expectedRevision:group.revision})
    emit('updated',changed)
    if(wasDraft && !changed.minutes){
      try{emit('updated',await meetings.minutes(changed.id))}
      catch(failure){error.value='姓名已保存，纪要需要重新生成。'+errorMessage(failure)}
    }
  }catch(failure){if(failure!=='cancel' && failure!=='close')error.value=errorMessage(failure)}
  finally{busy.value=''}
}
async function confirmMinutes(){
  if(busy.value)return
  if(chosen.value.some(a=>!a.title.trim()||!a.ownerId)){error.value='请给每项待办填写任务名称并指定责任人。';return}
  const selected=(props.meeting.status==='CONFIRMING'?actions.value:chosen.value).map(a=>({...a,title:a.title.trim(),dueOn:a.dueOn || null}))
  const reviewedVersion=props.meeting.version
  busy.value='confirm';error.value=''
  try{
    await confirmAction(selected.length?'将向指定责任人派发 '+selected.length+' 项系统待办。':'此纪要将以零项待办归档。','确认会议纪要？',{confirmButtonText:'确认纪要'})
    emit('updated',await meetings.confirm(props.meeting.id,selected,reviewedVersion))
  }catch(failure){if(failure!=='cancel'&&failure!=='close')error.value=errorMessage(failure)}
  finally{busy.value=''}
}
</script>
<template>
  <header class="meeting-row meeting-title">
    <div class="meeting-heading">
      <div class="meeting-heading-line"><h1>{{meeting.topic}}</h1><span class="meeting-status" :data-status="meeting.status">{{meetingStatus[meeting.status]}}</span></div>
      <div class="meeting-meta"><span><CalendarDays/> {{displayTime(meeting.startAt)}} — {{displayTime(meeting.endAt)}}</span><span><UsersRound/> {{attendees.length}} 位参会人</span><span v-if="meeting.location"><MapPin/> {{meeting.location}}</span><span>主持人 {{nameOf(meeting.hostId)}}</span></div>
    </div>
    <div class="meeting-controls meeting-title-actions">
      <RouterLink class="meeting-back" :to="{name:'meetings'}"><ArrowLeft/> 所有会议</RouterLink>
      <ElButton :icon="RefreshCw" aria-label="刷新会议" :disabled="!!busy" @click="emit('refresh')"/>
      <ElButton v-if="live && host" class="meeting-finish" :loading="busy==='minutes'" :disabled="!!busy || active || !!note.trim() || !meeting.segments.length" @click="finish">结束会议并生成纪要</ElButton>
      <RouterLink v-if="meeting.status==='CONFIRMED'" class="meeting-outline-link" :to="{name:'my-tasks'}"><ListChecks/> 查看待办</RouterLink>
    </div>
  </header>
  <p v-if="error" class="meeting-error" role="alert">{{error}}</p>
  <div v-if="live" class="meeting-capture-bar">
    <div class="meeting-record-state" role="status"><span class="meeting-status" :data-status="recording?'IN_PROGRESS':'idle'">{{recording?'正在转写':opening?'正在打开麦克风':stopping?'正在保存末段':'转写未开启'}}</span>
      <AudioLines aria-hidden="true"/><small>{{processing?'正在识别或保存 '+queued+' 段发言':'自动区分发言声音'}}</small></div>
    <div class="meeting-controls meeting-record-controls"><MeetingBudgetIndicator/>
      <ElButton v-if="!recording && !stopping" type="primary" :icon="Mic" :disabled="!!busy || !!audioError || queueFull" :loading="opening" @click="recorder.start">开始实时转写</ElButton>
      <ElButton v-else :icon="Square" :disabled="stopping" @click="recorder.stop">{{stopping ? '正在保存末段' : '暂停录音'}}</ElButton>
    </div>
    <p v-if="deviceNotice" class="meeting-muted" role="status">{{deviceNotice}}</p>
    <p v-if="audioError" class="meeting-error" role="alert">{{audioError}} · 待处理录音已保留 <ElButton size="small" :loading="processing" @click="recorder.retry">重试转写与保存</ElButton></p>
    <p v-if="host && (active || note.trim())" class="meeting-muted">结束会议前请先暂停录音并保存剩余记录</p>
  </div>
  <p v-else class="meeting-banner" :class="{dispatched:meeting.status==='CONFIRMED'}"><component :is="meeting.status==='CONFIRMED'?CheckCircle2:Info"/>{{meeting.status==='CONFIRMED'?'纪要已确认 · '+meeting.tasks.length+' 项系统待办已派发':'请核对发言人、决策和待办。选中的待办将在确认纪要后派发。'}}</p>
  <nav class="meeting-pane-switch" aria-label="会议工作区">
    <button :aria-pressed="compactPanel==='main'" @click="compactPanel='main'">{{live?'现场记录':meeting.status==='CONFIRMED'?'纪要与回执':'纪要核稿'}}</button>
    <button :aria-pressed="compactPanel==='related'" @click="compactPanel='related'">{{live?'速览与发言人':'原文与资料'}}</button>
  </nav>
  <div class="meeting-workspace" :class="{review:!live}" :data-panel="compactPanel">
    <div v-if="!live && meeting.minutes" class="meeting-stack meeting-review">
      <details v-if="meeting.status==='CONFIRMED' && (personalReview.mine.length || personalReview.mentions.length)" class="meeting-card meeting-card-body">
        <summary>与我有关 · {{personalReview.mine.length}} 项待办 · {{personalReview.mentions.length}} 段姓名提及</summary>
        <ul v-if="personalReview.mine.length">
          <li v-for="task in personalReview.mine" :key="task.taskId"><RouterLink :to="{name:'my-task-detail',params:{taskId:task.taskId}}">{{task.title}}</RouterLink> · {{task.dueOn || '未设截止日期'}}</li>
        </ul>
        <ul v-if="personalReview.mentions.length">
          <li v-for="segment in personalReview.mentions" :key="segment.id"><button type="button" class="source-link" @click="revealSegment(segment.id)">{{segment.text.slice(0,80)}}{{segment.text.length>80?'…':''}} · 查看原文</button></li>
        </ul>
      </details>
      <section class="meeting-card meeting-summary">
        <header class="meeting-panel-head"><h2><Sparkles/> 会议纪要</h2><small>{{meeting.status==='CONFIRMED'?'已确认':'AI 草稿'}}</small></header>
        <div class="meeting-card-body"><p class="meeting-prose">{{meeting.minutes.summary}}</p><h3>决策事项</h3>
          <ul v-if="meeting.minutes.decisions.length" class="meeting-decisions"><li v-for="(item,i) in meeting.minutes.decisions" :key="i"><CheckCircle2/><span>{{item}}</span><button v-if="source('decision:'+item)" class="source-link" aria-label="决策原文" @click="reveal('decision:'+item)"><Link2/> {{sourceTime('decision:'+item)}}</button></li></ul>
          <p v-else class="meeting-muted">未提取到决策事项</p>
        </div>
      </section>
      <section class="meeting-card meeting-actions">
        <template v-if="meeting.status!=='CONFIRMED'">
          <header class="meeting-panel-head"><h2><ListChecks/> 待办建议</h2><small class="meeting-count">已选 {{chosen.length}} / {{actions.length}} 项</small></header>
          <div class="meeting-action-list">
            <p v-if="!actions.length" class="meeting-card-body meeting-muted">本次纪要没有待派发的任务。</p>
            <div class="meeting-action" v-for="(action,i) in actions" :key="action.id">
              <input v-if="host && meeting.status==='DRAFT'" type="checkbox" :aria-label="'纳入任务 '+(i+1)" :checked="!excluded.includes(action.id)" @change="toggle(action.id)" :disabled="!!busy">
              <ListChecks v-else class="meeting-glyph"/>
              <div class="meeting-assignment"><strong>{{action.title}}</strong><small><span :class="{'meeting-unassigned':!action.ownerId}">{{nameOf(action.ownerId)}}</span> · {{action.dueOn || '未设截止日期'}}</small></div>
              <div class="meeting-controls"><button v-if="source(action.id)" class="source-link" aria-label="原文" @click="reveal(action.id)"><Link2/> {{sourceTime(action.id)}}</button>
                <button v-if="host && meeting.status==='DRAFT'" class="meeting-icon" :aria-label="'编辑任务 '+(i+1)" :aria-expanded="editing===action.id" @click="editing=editing===action.id?'':action.id"><Pencil :size="15"/></button></div>
              <div v-if="host && meeting.status==='DRAFT' && editing===action.id" class="meeting-editor"><label>任务 {{i+1}}<input v-model="action.title" :disabled="!!busy" :aria-label="'任务 '+(i+1)"></label>
                <label>责任人<select v-model="action.ownerId" :disabled="!!busy"><option :value="null">请选择</option><option v-for="id in attendees" :value="id" :key="id">{{nameOf(id)}}</option></select></label>
                <label>截止日期<input type="date" v-model="action.dueOn" max="9999-12-31" :disabled="!!busy"></label>
              </div>
            </div>
          </div>
          <footer class="meeting-action-footer">
            <small v-if="!host">等待主持人确认纪要</small><small v-else-if="incomplete">请补全已选待办的任务名称和责任人</small><small v-else>已选 {{chosen.length}} 项待办</small>
            <ElButton v-if="host && meeting.status==='DRAFT'" type="primary" :loading="busy==='confirm'" :disabled="!!busy || incomplete" @click="confirmMinutes">确认纪要并派发待办</ElButton>
            <ElButton v-if="host && meeting.status==='CONFIRMING'" :loading="busy==='confirm'" @click="confirmMinutes">继续派发待办</ElButton>
          </footer>
        </template>
        <template v-else>
          <header class="meeting-panel-head"><h2><ListChecks/> 已派发待办</h2><small class="meeting-count dispatched">{{meeting.tasks.length}} 项已派发</small></header>
          <div class="meeting-action-list"><p v-if="!meeting.tasks.length" class="meeting-card-body meeting-muted">本次会议没有派发待办。</p>
            <div v-for="task in meeting.tasks" :key="task.taskId" class="meeting-task"><CheckCircle2 class="meeting-glyph"/>
              <div class="meeting-assignment"><RouterLink v-if="task.ownerId===viewer?.employeeId" :to="{name:'my-task-detail',params:{taskId:task.taskId}}">{{task.title}}</RouterLink><strong v-else>{{task.title}}</strong>
                <small>{{nameOf(task.ownerId)}} · {{task.dueOn || '未设截止日期'}}</small><details class="meeting-receipt"><summary>任务编号</summary><code>{{task.taskId}}</code></details></div>
              <button v-if="source(task.actionId)" class="source-link" @click="reveal(task.actionId)"><Link2/> {{sourceTime(task.actionId) || '原文'}}</button>
            </div>
          </div>
        </template>
      </section>
    </div>
    <div class="meeting-reading-column">
      <MeetingTranscript ref="transcript" :meeting="meeting" :live="live" @updated="emit('updated',$event)">
        <div v-if="live" class="meeting-note">
          <select aria-label="补记人名" v-model="speaker" :disabled="!!busy || opening"><option value="">现场记录</option><option v-for="id in attendees" :key="id" :value="nameOf(id)">{{nameOf(id)}}</option></select>
          <textarea aria-label="补充现场记录" v-model="note" rows="1" maxlength="3500" :disabled="!!busy" placeholder="补充一条现场手记"/>
          <ElButton :icon="Plus" :disabled="!note.trim() || !!busy || active" :loading="busy==='note'" @click="saveNote">保存记录</ElButton>
        </div>
      </MeetingTranscript>
      <aside class="meeting-stack meeting-secondary">
        <section v-if="live" class="meeting-card meeting-insights">
          <header class="meeting-panel-head"><h2><Sparkles/> 现场重点</h2><ElButton :icon="RefreshCw" size="small" :disabled="!meeting.segments.length" :loading="insightsBusy" @click="analyze">刷新提取</ElButton></header>
          <div class="meeting-card-body"><p v-if="insightError" role="alert" class="meeting-error">{{insightError}}</p>
            <template v-if="insights"><h3>关键词</h3><div v-if="insights.keywords.length" class="meeting-tags"><button v-for="word in insights.keywords" :key="word" @click="searchKeyword(word)">{{word}}</button></div><p v-else class="meeting-muted">尚无关键词</p>
              <h3>待办承诺</h3><ul v-if="insights.commitments.length" class="meeting-promises"><li v-for="(promise,i) in insights.commitments" :key="i"><ListChecks/>{{promise}}</li></ul><p v-else class="meeting-muted">当前发言中尚无明确承诺</p></template>
            <p v-else-if="!insightError" class="meeting-muted" role="status">{{insightsBusy?'正在提取关键词与待办承诺…':'收到发言后提取关键词与待办承诺。'}}</p>
          </div>
        </section>
        <section class="meeting-card meeting-aside"><header class="meeting-panel-head"><h2><component :is="live?ClipboardList:FileText"/> {{live?'会议议程':'会议资料'}}</h2></header>
          <div class="meeting-card-body">
            <ol v-if="live && meeting.agenda.length" class="meeting-agenda"><li v-for="(item,i) in meeting.agenda" :key="i"><span>{{i+1}}</span>{{item}}</li></ol>
            <div v-if="meeting.materials.length" class="meeting-materials"><h3 v-if="live">会议资料</h3><template v-for="(doc,i) in meeting.materials" :key="i"><a v-if="materialUrl(doc.url)" :href="materialUrl(doc.url)" target="_blank" rel="noopener noreferrer"><Link2/> {{doc.title}}</a><span v-else>{{doc.title}}</span></template></div>
            <p v-else-if="!live" class="meeting-muted">本场会议没有附带资料</p>
            <details class="meeting-people"><summary>{{live?'参会人':'议程与参会人'}}（{{attendees.length}} 人）</summary>
              <ol v-if="!live && meeting.agenda.length" class="meeting-agenda"><li v-for="(item,i) in meeting.agenda" :key="i"><span>{{i+1}}</span>{{item}}</li></ol><p>{{attendees.map(nameOf).join('、')}}</p>
            </details>
          </div>
        </section>
        <MeetingSpeakers :meeting="meeting" :disabled="!!busy" @bind="bindSpeaker"/>
      </aside>
    </div>
  </div>
</template>
