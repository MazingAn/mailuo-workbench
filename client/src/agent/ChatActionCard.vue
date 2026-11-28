<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'
import { RouterLink } from 'vue-router'
import { ElButton } from 'element-plus'
import { businessReceipt } from '../application/chat-actions'
import type { FixedActionDraft, ActionReceipt } from '../api/chat-actions'
import { errorMessage } from '../api/workstation'
const props=defineProps<{draft:FixedActionDraft;requestId:string}>()
const receipt=shallowRef<ActionReceipt|null>(null), busy=ref(false), checked=ref(false), error=ref(''), hint=ref('')
const el=ref<HTMLElement>()
const dateFormat=new Intl.DateTimeFormat('zh-CN',{dateStyle:'medium',timeStyle:'short',timeZone:'Asia/Shanghai',hour12:false})
async function run(confirm:boolean){
  if(busy.value)return
  if(confirm && (!checked.value || receipt.value))return
  busy.value=true;error.value='';hint.value=''
  try{
    receipt.value=await businessReceipt(props.draft,props.requestId,confirm)
    checked.value=true
  } catch(e){receipt.value=null;error.value=errorMessage(e);checked.value=false}
  finally{busy.value=false}
}
onMounted(()=>void run(false))
function focus(){el.value?.scrollIntoView({block:'nearest'});el.value?.focus({preventScroll:true})}
async function confirm(){
  focus()
  if(busy.value)return
  if(receipt.value){
    await run(false)
    if(receipt.value)hint.value='已核对原回执，此次确认沿用同一份记录。'
    return
  }
  if(!checked.value && !busy.value)await run(false)
  if(checked.value && !receipt.value)await run(true)
}
function review(){focus();hint.value='请核对下面各项。如要调整，请重新说明要办理的完整内容。'}
defineExpose({confirm,review})
</script>

<template>
  <section ref="el" tabindex="-1" class="action-card" :class="{saved:!!receipt}" :aria-label="draft.kind==='CRM_INTERVIEW'?'客户访谈办理':'项目阶段备注'" :aria-busy="busy">
    <header><strong>{{draft.kind==='CRM_INTERVIEW'?'客户访谈办理':'项目阶段备注'}}</strong>
      <span role="status">{{receipt?'已保存':busy?'正在核对':error?'需核对':checked?'待确认':'读取中'}}</span></header>
    <dl v-if="draft.kind==='CRM_INTERVIEW'">
      <dt>访谈记录</dt><dd><b>{{draft.fields.customerName}} · {{draft.fields.subject}}</b><p>{{draft.fields.outcome}}</p></dd>
      <dt>联系人</dt><dd><b>{{draft.fields.contactName}}</b> · {{draft.fields.companyName}}<p v-if="draft.fields.contactNotes">{{draft.fields.contactNotes}}</p><p v-if="draft.fields.contactPhone || draft.fields.contactEmail">{{[draft.fields.contactPhone,draft.fields.contactEmail].filter(Boolean).join(' · ')}}</p></dd>
      <dt>我的待办</dt><dd><b>{{draft.fields.taskTitle}}</b><p>截止 {{dateFormat.format(new Date(draft.fields.dueAt))}}（北京时间）</p></dd>
    </dl>
    <dl v-else><dt>项目阶段</dt><dd>{{draft.fields.projectName}} · {{draft.fields.stageTitle}}</dd>
      <dt>追加备注</dt><dd>{{draft.fields.note}}</dd></dl>
    <p v-if="error" role="alert">{{error}}</p><p v-if="hint" role="status">{{hint}}</p>
    <footer v-if="receipt?.kind==='CRM_INTERVIEW'">
      <RouterLink :to="{name:'crm-interview-detail',params:{personId:receipt.result.customerId,interviewId:receipt.result.interviewId}}">打开访谈记录</RouterLink>
      <RouterLink :to="{name:'crm-person',params:{personId:receipt.result.contactId}}">打开联系人</RouterLink>
      <RouterLink :to="{name:'my-task-detail',params:{taskId:receipt.result.taskId}}">打开待办</RouterLink>
    </footer>
    <footer v-else-if="receipt?.kind==='PROJECT_NOTE'"><RouterLink :to="{name:'project-detail',params:{id:receipt.result.projectId},query:{step:'execution',stage:receipt.result.stepId}}">打开阶段备注</RouterLink></footer>
    <footer v-else><ElButton v-if="error" @click="run(false)" :disabled="busy">重新核对回执</ElButton>
      <ElButton v-else type="primary" :loading="busy" :disabled="!checked" @click="confirm">确认办理</ElButton></footer>
  </section>
</template>
<style scoped>
.action-card{padding:14px 16px;background:var(--panel,#fff);border:1px solid var(--line,#d5d9d0);border-radius:10px;max-width:640px;overflow-wrap:anywhere}
.action-card header,.action-card footer{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
.action-card header span{color:var(--muted);font-size:12px}.saved header span{color:var(--el-color-success-dark-2)}
.action-card dl{margin:12px 0;display:grid;grid-template-columns:auto minmax(0,1fr);gap:10px 14px;line-height:1.55}
.action-card dt,.action-card dd p{color:var(--muted)}.action-card dd,.action-card p{margin:0}.action-card dd{white-space:pre-wrap}
.action-card footer{justify-content:flex-start;padding-top:9px;border-top:1px solid var(--line)}.action-card a{color:var(--el-color-primary);padding:4px 5px;text-underline-offset:3px}.action-card [role=alert]{color:var(--el-color-danger)}
</style>
