<script setup lang="ts">
import { computed,onMounted,onBeforeUnmount,ref,shallowRef,watch } from 'vue'
import { RouterLink,onBeforeRouteLeave,onBeforeRouteUpdate,useRoute,useRouter } from 'vue-router'
import { ElButton,ElInput } from 'element-plus'
import { Archive,ArrowLeft,CalendarDays,CheckCheck,ClipboardList,FileText,Inbox,ListTodo,RefreshCw,Search,Trash2 } from 'lucide-vue-next'
import type { ContractTaskSummary,InterviewTaskSource,TaskOperation,WorkTask } from '../api/work-tasks'
import { errorMessage } from '../api/workstation'
import { deadline,deadlineLabel,governanceInboxRow,shanghaiDate,isReminder,laneOf,lanes,statusText,taskActions,taskPriority,type Lane } from '../application/work-tasks'
import { governanceTaskLocation } from '../application/project-governance'
import { viewer } from '../application/session'
import { isMeetingTask, meetings } from '../application/meetings'
import type { MeetingTaskSource } from '../api/meetings'
import TaskActions from './tasks/TaskActions.vue'
import ContractFollowUpDrawer from './contract-intake/ContractFollowUpDrawer.vue'
import { confirmAction } from './primitives/confirm-action'
import './tasks/inbox.css'

const props=defineProps<{taskId?:string}>(),route=useRoute(),router=useRouter()
const tasks=shallowRef<WorkTask[]>([]),detail=shallowRef<WorkTask>(),summaries=shallowRef<Record<string,ContractTaskSummary>>({})
const interviews=shallowRef<Record<string,InterviewTaskSource>>({})
const sourceMeeting=shallowRef<MeetingTaskSource>()
const busy=ref(false),changing=ref(''),error=ref(''),summaryError=ref(''),contract=ref('')
const now=ref(Date.now()),limit=ref(40)
const me=computed(()=>viewer.value?.employeeId??'')
const activeLane=computed<Lane>(()=>lanes.find(l=>l.id===route.query.view)?.id??'pending')
const search=computed({
 get:()=>typeof route.query.q==='string'?route.query.q:'',
 set:(q:string)=>{void router.replace({query:{...route.query,q:q||undefined}})}
})
const detailLane=computed(()=>detail.value?laneOf(detail.value,me.value):activeLane.value)
const kind=(t:WorkTask)=>t.governance?'项目工作任务':t.projectId?'研发任务':isReminder(t)?'合同履约':isMeetingTask(t.id)?'会议待办':interviews.value[t.id]?'客户访谈':t.sopId?'流程任务':t.creatorId===me.value?'本人创建':'分派待办'
const asTime=(v:string)=>new Intl.DateTimeFormat('zh-CN',{dateStyle:'medium',timeStyle:'short',timeZone:'Asia/Shanghai',hour12:false}).format(new Date(v))
const groupLabels=['已逾期','今天截止','后续到期','未设期限']
const icons={pending:Inbox,history:CheckCheck,archived:Archive,trash:Trash2}
const counts=computed(()=>{
 const totals:Record<Lane,number>={pending:0,history:0,archived:0,trash:0}
 for(const t of tasks.value)totals[laneOf(t,me.value)]++
 return totals
})
const ordered=computed(()=>{
 const lane=activeLane.value,q=search.value.trim().toLocaleLowerCase()
 return tasks.value.filter(t=>laneOf(t,me.value)===lane).map(t=>{
   const summary=summaries.value[t.id]
   return {t,summary,priority:taskPriority(t,now.value,summary),due:deadline(t,summary)?.at??Infinity}
 }).filter(({t,summary})=>!q||[t.title,t.governance?.projectName,summary?.contractTitle,summary?.nodeLabel,interviews.value[t.id]?.customerName,interviews.value[t.id]?.subject,kind(t),statusText(t)].some(v=>v?.toLocaleLowerCase().includes(q)))
   .sort((a,b)=>(lane==='pending'?(a.priority-b.priority || a.due-b.due):0)||b.t.updatedAt.localeCompare(a.t.updatedAt)||a.t.id.localeCompare(b.t.id))
})
const groups=computed(()=>{
 const visible=ordered.value.slice(0,limit.value)
 const lane=activeLane.value
 const labels=lane==='pending'?groupLabels:lane==='history'?['已办结','已过期','已移交']:[lanes.find(l=>l.id===lane)!.label]
 const groupOf=(row:typeof visible[number])=>lane==='pending'?row.priority:lane==='history'?(row.t.ownerId!==me.value?2:row.t.status==='EXPIRED'?1:0):0
 return labels.map((label,id)=>({label,priority:lane==='pending'?id:-1,rows:visible.filter(row=>groupOf(row)===id),
   count:ordered.value.filter(row=>groupOf(row)===id).length})).filter(g=>g.rows.length)
})
const organizing=ref(false),picked=shallowRef<Map<string,WorkTask>>(new Map())
type ArchiveFailure = {id:string;title:string;reason:string}
const batchResult=shallowRef<{saved:number;failures:ArchiveFailure[]}>()
const singleResult=ref('')
const onPage=computed(()=>ordered.value.slice(0,limit.value).map(row=>row.t).filter(t=>t.ownerId===me.value && !t.projectId))
function mayNavigate(){
 return changing.value!=='batch' || !viewer.value
}
onBeforeRouteLeave(mayNavigate)
onBeforeRouteUpdate(mayNavigate)
function clearReceipts(){singleResult.value='';batchResult.value=undefined}
function startSelection(){clearReceipts();organizing.value=true}
function endSelection(){organizing.value=false;picked.value=new Map();clearReceipts()}
function pick(t:WorkTask,checked:boolean){
 const next=new Map(picked.value)
 if(checked)next.set(t.id,t);else next.delete(t.id)
 picked.value=next
}
async function archiveSelected(){
 if(changing.value || !picked.value.size)return
 const batch=[...picked.value.values()],actor=me.value
 const failures:ArchiveFailure[]=[]
 let saved=0
 changing.value='batch';clearReceipts()
 try{
   for(const t of batch){
     if(actor!==me.value)return
     try{const result=await taskActions.change(t,'archive');if(result.id!==t.id || result.filing!=='ARCHIVED')throw new Error('未收到归档回执');saved++}
     catch(e){failures.push({id:t.id,title:t.title,reason:errorMessage(e)})}
   }
   if(actor!==me.value)return
   await load()
   if(actor!==me.value)return
   if(failures.length){
     const remaining=new Set(failures.map(t=>t.id))
     picked.value=new Map(onPage.value.filter(t=>remaining.has(t.id)).map(t=>[t.id,t]))
     if(!picked.value.size)endSelection()
   }else endSelection()
   batchResult.value={saved,failures}
 }finally{changing.value=''}
}
const heading=computed(()=>props.taskId?'待办详情':'我的待办')
function goLane(view:Lane){void router.replace({name:'my-tasks',query:{view:view==='pending'?undefined:view}})}
function backLocation(){const view=detailLane.value;return {name:'my-tasks',query:{view:view==='pending'?undefined:view,q:search.value||undefined}}}
let serial=0,scope='',timer:ReturnType<typeof setInterval>|undefined
async function load(){
 const seq=++serial,key=me.value+'/'+(props.taskId||''),id=props.taskId
 clearReceipts()
 if(scope!==key){tasks.value=[];detail.value=undefined;summaries.value={};contract.value='';scope=key}
 error.value='';summaryError.value='';summaries.value={};interviews.value={};busy.value=true
 sourceMeeting.value=undefined
 try{
   if(!me.value)return
   if(id){
     const t=await taskActions.detail(id);if(seq!==serial)return
     if(t.id!==id)throw new Error('工作站返回的待办与当前记录不一致')
     detail.value=t
   }else{
     const data=await taskActions.mine();if(seq!==serial)return
     tasks.value=[...data.active,...data.history,...(data.governanceTasks || []).map(governanceInboxRow)]
   }
   const rows=detail.value?[detail.value]:tasks.value
   async function readSources<T extends {taskId:string}>(ids:string[],readBatch:(batch:string[])=>Promise<T[]>){
     const found:Record<string,T>={}
     for(let i=0;i<ids.length;i+=100){
       for(const s of await readBatch(ids.slice(i,i+100)))found[s.taskId]=s
       if(seq!==serial)return
     }
     return found
   }
   const [contracts,visits,meeting]=await Promise.allSettled([
     readSources(rows.filter(isReminder).map(t=>t.id),taskActions.summaries),
     readSources(rows.filter(t=>!isReminder(t)&&!isMeetingTask(t.id)&&!t.sopId&&!t.projectId).map(t=>t.id),taskActions.interviews),
     id && isMeetingTask(id)?meetings.taskSource(id):Promise.resolve(undefined)
   ])
   if(seq!==serial)return
   if(contracts.status==='fulfilled')summaries.value=contracts.value??{}
   if(visits.status==='fulfilled')interviews.value=visits.value??{}
   if(meeting.status==='fulfilled')sourceMeeting.value=meeting.value
   const failures=[contracts,visits,meeting].filter(r=>r.status==='rejected')
   if(failures.length)summaryError.value='部分事项来源暂时无法读取。'+errorMessage(failures[0].reason)
 }catch(e){if(seq===serial){detail.value=undefined;tasks.value=[];summaries.value={};error.value=errorMessage(e)}}
 finally{if(seq===serial)busy.value=false}
}
watch([()=>props.taskId,viewer],()=>void load(),{immediate:true})
watch([activeLane,search,()=>props.taskId,me],()=>{limit.value=40;endSelection()})
onMounted(()=>{timer=setInterval(()=>{now.value=Date.now()},30000)})
onBeforeUnmount(()=>{serial++;clearInterval(timer)})
const success:Record<TaskOperation,string>={complete:'已办结',expire:'已标为过期',reopen:'已转回待处理',archive:'已归档',delete:'已移入回收站',restore:'已恢复'}
async function change(t:WorkTask,op:TaskOperation){
 if(changing.value || t.ownerId!==me.value)return
 const origin=route.fullPath, actor=me.value
 const sameView=()=>route.fullPath===origin && actor===me.value
 clearReceipts()
 const prompt=op==='delete'?{title:'删除这条待办？',message:'移入回收站后可以恢复。',button:'移入回收站'}
   :isReminder(t) && (op==='expire'||op==='complete')?{title:op==='expire'?'将这条提醒标为过期？':'办结这条合同提醒？',message:'此操作只处理待办提醒。实际交付、收付款及验收日期仍需在合同节点登记。',button:op==='expire'?'标为过期':'办结提醒'}:null
 changing.value=t.id
 try{
   if(prompt){
     const summary=summaries.value[t.id],visit=interviews.value[t.id]
     const subject=summary?[summary.contractTitle,summary.nodeLabel,t.title].join(' · '):visit?visit.customerName+' · '+t.title:t.title
     try{await confirmAction(subject+'。'+prompt.message,prompt.title,{confirmButtonText:prompt.button,cancelButtonText:'取消',type:'warning'})}
     catch{return}
   }
   const result=await taskActions.change(t,op)
   if(result.id!==t.id)throw new Error('工作站返回的待办编号不符，请刷新核对')
   if(sameView()){
     await load()
     if(sameView())singleResult.value=success[op]+' · '+t.title
   }
 }catch(e){
   if(!sameView())return
   const message=errorMessage(e)
   await load()
   if(sameView())error.value=message
 }finally{changing.value=''}
}
</script>

<template>
<section class="task-inbox admin-theme" :aria-label="heading">
  <header class="inbox-heading">
    <div class="inbox-heading-title"><span class="inbox-mark"><ListTodo :size="21"/></span>
      <h1>{{heading}}</h1></div>
    <div class="inbox-tools">
      <RouterLink v-if="taskId" class="inbox-back" :to="backLocation()"><ArrowLeft :size="15"/>返回我的待办</RouterLink>
      <ElButton v-if="!taskId && (activeLane==='pending'||activeLane==='history') && onPage.length>1 && !organizing" :disabled="busy||!!changing" @click="startSelection">批量归档</ElButton>
      <ElButton class="inbox-refresh" :icon="RefreshCw" :disabled="!!changing" :loading="busy" @click="load">刷新</ElButton>
    </div>
  </header>

  <div v-if="changing==='batch' || singleResult" class="inbox-batch-receipt" :class="{'is-working':changing==='batch'}"
    role="status" aria-label="待办操作状态" aria-live="polite" aria-atomic="true">{{ changing==='batch' ? '正在归档所选待办，请稍候' : singleResult }}</div>
  <div v-if="error || summaryError" class="inbox-alert" role="alert">{{error||summaryError}} <ElButton link :disabled="busy" @click="load">重新读取</ElButton></div>
  <section v-if="taskId" class="task-detail" aria-label="待办事项">
    <p v-if="!detail && busy" role="status">正在读取待办…</p>
    <article v-if="detail" class="task-detail-card">
      <div class="task-detail-top"><span class="task-kind"><component :is="isReminder(detail)?FileText:ClipboardList" :size="15"/>{{kind(detail)}}</span>
        <span class="task-state">{{detail.filing==='ARCHIVED'?'已归档 · ':detail.filing==='DELETED'?'回收站 · ':''}}{{statusText(detail)}}</span></div>
      <h2>{{detail.title}}</h2>
      <RouterLink v-if="sourceMeeting" class="inbox-origin" :to="{name:'meeting-detail',params:{id:sourceMeeting.meetingId}}"><CalendarDays :size="15"/>来源会议 · {{sourceMeeting.topic}}</RouterLink>
      <p v-if="summaries[detail.id]" class="task-context">{{summaries[detail.id].contractTitle}} · {{summaries[detail.id].nodeLabel}}</p>
      <RouterLink v-if="interviews[detail.id]" class="inbox-origin" :to="{name:'crm-interview-detail',params:{personId:interviews[detail.id].customerId,interviewId:interviews[detail.id].interviewId},query:{fromTask:detail.id,taskView:route.query.view,taskSearch:route.query.q}}"><FileText :size="15"/>查看访谈 · {{interviews[detail.id].customerName}} · {{interviews[detail.id].subject}}</RouterLink>
      <dl><dt>{{!detail.dueAt && summaries[detail.id]?.plannedOn?'节点计划日期':'截止时间'}}</dt>
        <dd><time :datetime="detail.dueAt??summaries[detail.id]?.plannedOn??undefined">{{detail.dueAt?(isMeetingTask(detail.id)?shanghaiDate.format(new Date(detail.dueAt)):asTime(detail.dueAt)):summaries[detail.id]?.plannedOn||'未设期限'}}</time></dd>
        <dt>负责人</dt><dd>{{detail.ownerId===me?viewer?.displayName:detail.ownerId}}</dd>
        <dt>创建时间</dt><dd>{{asTime(detail.createdAt)}}</dd>
        <template v-if="detail.completedAt"><dt>办结时间</dt><dd>{{asTime(detail.completedAt)}}</dd></template>
      </dl>
      <TaskActions v-if="detail.ownerId===me" :task="detail" :busy="busy||!!changing" :can-open-contract="!!summaries[detail.id]" @inspect="contract=detail.id" @change="change(detail!,$event)"/>
    </article>
  </section>
  <template v-else>
    <div class="inbox-controls">
      <nav aria-label="待办分类" class="inbox-tabs">
        <button v-for="l in lanes" :key="l.id" :disabled="changing==='batch'" :aria-current="activeLane===l.id?'page':undefined" @click="goLane(l.id)">{{l.label}}<span>{{counts[l.id]}}</span></button>
      </nav>
      <ElInput v-model="search" :disabled="changing==='batch'" clearable :prefix-icon="Search" aria-label="搜索待办" placeholder="搜索事项、客户或合同"/>
    </div>
    <div v-if="organizing" class="inbox-selection">
      <label><input type="checkbox" aria-label="选择本页" :disabled="!!changing" :checked="!!onPage.length && picked.size===onPage.length"
        @change="picked=($event.target as HTMLInputElement).checked?new Map(onPage.map(t=>[t.id,t])):new Map()"/>选择本页</label>
      <span>已选 {{picked.size}} 项</span>
      <ElButton size="small" type="primary" :loading="changing==='batch'" :disabled="!picked.size" @click="archiveSelected">归档所选</ElButton>
      <ElButton size="small" :disabled="!!changing" @click="endSelection">取消</ElButton>
    </div>
    <section v-if="batchResult" class="inbox-batch-receipt" :class="{ 'has-failures':batchResult.failures.length }"
      :role="batchResult.failures.length ? 'alert' : 'status'" aria-label="批量归档结果" aria-atomic="true">
      <strong>已归档 {{ batchResult.saved }} 项<span v-if="batchResult.failures.length">，{{ batchResult.failures.length }} 项未归档</span></strong>
      <ul v-if="batchResult.failures.length"><li v-for="item in batchResult.failures" :key="item.id"><b>{{ item.title }}</b> · {{ item.reason }}</li></ul>
    </section>
    <div class="inbox-scroll" :aria-busy="busy">
      <div v-if="!ordered.length" class="inbox-empty" role="status">
        <span><component :is="search?Search:icons[activeLane]" :size="24"/></span>
        <h2>{{busy?'正在读取待办…':search?'没有匹配的事项':({pending:'没有待处理事项',history:'暂无已处理事项',archived:'暂无归档事项',trash:'回收站为空'}[activeLane])}}</h2>
        <ElButton v-if="search" link @click="search=''">清除搜索</ElButton>
      </div>
      <section v-for="g in groups" v-else :key="g.label" class="inbox-group" :data-priority="g.priority" :aria-label="g.label">
        <h2><i></i>{{g.label}} <span>{{g.count}}</span></h2>
        <article v-for="{t,summary} in g.rows" :key="t.id" class="inbox-row" :aria-label="t.title">
          <label v-if="organizing" class="task-checkbox"><input type="checkbox" :aria-label="'选择 '+t.title" :checked="picked.has(t.id)" :disabled="!!changing||t.ownerId!==me||!!t.projectId" @change="pick(t,($event.target as HTMLInputElement).checked)"/></label>
          <span v-else class="task-symbol"><component :is="isReminder(t)?FileText:t.status==='COMPLETED'?CheckCheck:ClipboardList" :size="18"/></span>
          <div class="task-copy">
            <RouterLink v-if="t.governance" class="task-title" :to="governanceTaskLocation(t.governance.projectId,t.governance.itemId)">{{t.title}}</RouterLink>
            <RouterLink v-else-if="t.ownerId===me" class="task-title" :to="{name:'my-task-detail',params:{taskId:t.id},query:route.query}">{{t.title}}</RouterLink>
            <strong v-else class="task-title">{{t.title}}</strong>
            <p><span>{{kind(t)}}</span><template v-if="summary"><i>·</i>{{summary.contractTitle}}<i>·</i>{{summary.nodeLabel}}</template><template v-else-if="interviews[t.id]"><i>·</i>{{interviews[t.id].customerName}}<i>·</i>{{interviews[t.id].subject}}</template>
              <template v-if="t.governance"><i>·</i>{{t.governance.projectName}}<i>·</i>{{statusText(t)}}</template>
              <template v-else-if="activeLane!=='pending'"><i>·</i>{{t.ownerId!==me?'已移交':statusText(t)}}</template>
            </p>
          </div>
          <time v-if="deadlineLabel(t,summary,now)" class="task-due" :datetime="t.dueAt??summary?.plannedOn??undefined">
            <CalendarDays :size="13"/>{{deadlineLabel(t,summary)}}</time>
          <TaskActions v-if="t.ownerId===me && !organizing" :task="t" :busy="busy||!!changing" :can-open-contract="!!summary" @inspect="contract=t.id" @change="change(t,$event)"/>
        </article>
      </section>
      <ElButton v-if="ordered.length>limit" class="inbox-more-results" @click="limit+=40">继续显示（剩余 {{ordered.length-limit}} 项）</ElButton>
    </div>
  </template>
  <ContractFollowUpDrawer v-if="contract" :task-id="contract" @close="contract=''" @changed="load"/>
</section>
</template>
<style scoped>
.inbox-batch-receipt { max-height: min(28vh, 190px); flex: none; overflow: auto; overflow-wrap: anywhere; padding: 9px 12px; border: 1px solid var(--el-color-success-light-7); border-radius: 7px; background: var(--el-color-success-light-9); color: var(--el-color-success-dark-2); font-size: 13px; }
.inbox-batch-receipt.has-failures { color: var(--el-color-warning-dark-2); border-color: var(--el-color-warning-light-7); background: var(--el-color-warning-light-9); }
.inbox-batch-receipt.is-working { color: var(--brand); border-color: var(--el-color-primary-light-7); background: var(--brand-soft); }
.inbox-batch-receipt ul { margin: 4px 0 0; padding-inline-start: 1.4em; color: var(--text); }
.inbox-batch-receipt li { line-height: 1.6; }
</style>
