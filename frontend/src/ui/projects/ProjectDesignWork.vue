<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElAlert, ElButton } from 'element-plus'
import { designWork } from '../../application/project-design'
import { viewer } from '../../application/session'
import type { DesignView, WorkProposal, DesignDocument } from '../../api/project-design'
import { errorMessage } from '../../api/workstation'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import ProjectDictation from './ProjectDictation.vue'
import { projectActions } from '../../application/projects'
import { designPackages, readProjectSource } from '../../application/project-intake'
import type { ProjectMaterial } from '../../api/projects'
import DesignWorkflowLab from './DesignWorkflowLab.vue'
import { confirmAction } from '../primitives/confirm-action'

const props = defineProps<{ projectId: string; active: boolean; initialTask?: string; showTools?:boolean; initialMode: 'architect'|'developer' }>()
const view = ref<DesignView>(), title = ref(''), body = ref(''), baseVersion = ref(0)
const original = ref({title:'',body:''}), mode = ref(props.initialMode)
const lab = ref<InstanceType<typeof DesignWorkflowLab>>()
const advanced=ref(!!props.showTools)
const taskDetail = ref<HTMLElement>(), workTools = ref<HTMLElement>()
const sources = ref<ProjectMaterial[]>([]), choosing = ref(false), voiceBusy = ref(false)
const ordinarySource = (doc:ProjectMaterial) => !doc.tags.some(tag=>['财务','FINANCE'].includes(tag.trim().toUpperCase()))
async function chooseSource() {
  await run(async()=>{sources.value=(await projectActions.materials(props.projectId)).filter(ordinarySource); choosing.value=true})
}
async function insertSource(id:string) {
  await run(async()=>{
    const doc=await projectActions.material(props.projectId,id)
    if (!ordinarySource(doc)) throw new Error('该资料已变更分类，请重新选择')
    let excerpt=doc.excerpt
    if (!excerpt.trim() && /\.xlsx$/i.test(doc.filename)) {
      const bytes=await projectActions.downloadMaterial(props.projectId,id)
      excerpt=(await readProjectSource(new File([bytes],doc.filename))).text
    }
    if (!excerpt.trim()) throw new Error('这份原件没有可提取的正文，请选择其他资料或语音补充')
    const next=[body.value,excerpt].filter(Boolean).join('\n\n')
    if(next.length>60000) throw new Error('合并后超过设计正文长度，请分份整理')
    title.value ||= doc.title.replace(/\.[^.]+$/,'').slice(0,160)
    body.value=next; choosing.value=false
    notice.value=doc.extractionNote || '已填入原文，可编辑后保存'
  })
}
const selected = ref(''), evidence = ref(''), conclusion = ref(''), oldDoc = ref<DesignDocument>()
const busy = ref(false), error = ref(''), notice = ref(''), errorPanel = ref<HTMLElement>()
type Candidate = WorkProposal & {ownerId:string}
const proposals = ref<Candidate[]>([]), issues = ref<string[]>([]), breakdownVersion = ref(0), candidateSnapshot = ref('')
const docDirty = computed(() => title.value !== original.value.title || body.value !== original.value.body)
const candidateEdits = () => JSON.stringify(proposals.value.filter(row=>!row.existingTaskId).map(({sourceKey,title,guidance,criterion,ownerId})=>[sourceKey,title,guidance,criterion,ownerId]))
const current = computed(() => view.value?.tasks.find(task=>task.id===selected.value))
const taskById = computed(() => new Map(view.value?.tasks.map(task => [task.id,task] as const)))
const parent = computed(() => current.value?.parentTaskId ? taskById.value.get(current.value.parentTaskId) : undefined)
const children = computed(() => view.value?.tasks.filter(task => task.parentTaskId === selected.value) ?? [])
const statuses = { IN_PROGRESS:'办理中', IN_REVIEW:'待检查', RETURNED:'待补充', PASSED:'检查通过' }
const events = { CONFIRMED:'创建任务', SUBMITTED:'提交检查', RETURNED:'退回补充', PASSED:'检查通过' }
const person = (id:string) => view.value?.participantChoices.find(p=>p.id===id)?.name || (id===viewer.value?.employeeId?'我':id)
let alive = true
onBeforeUnmount(()=>{alive=false})
async function run(job:()=>Promise<void>) {
  if(busy.value) return
  busy.value=true; error.value=''; notice.value=''
  try { await job() } catch(e) {
    if(alive) {
      error.value=errorMessage(e); await nextTick()
      errorPanel.value?.focus()
    }
  }
  finally { if(alive) busy.value=false }
}
function resetEditor(v:DesignView) {
  title.value=v.document?.title || ''; body.value=v.document?.body || ''; baseVersion.value=v.document?.version || 0
  original.value={title:title.value,body:body.value}
}
function resetCandidates() { proposals.value=[]; issues.value=[]; breakdownVersion.value=0; candidateSnapshot.value='' }
async function open() {
  await run(async()=>{ const v=await designWork.open(props.projectId); if(!alive)return
    view.value=v; resetEditor(v); resetCandidates(); selected.value=props.initialTask || ''; oldDoc.value=undefined
    if(selected.value)await focusTask()
  })
}
watch(()=>props.active,active=>{if(active && !view.value)void open()},{immediate:true})
watch(()=>props.initialMode,value=>{mode.value=value})
watch(()=>props.initialTask,value=>{selected.value=value || ''; oldDoc.value=undefined; if(value)void focusTask()})
async function focusTask() {
  await nextTick()
  taskDetail.value?.focus({preventScroll:true})
  taskDetail.value?.scrollIntoView({block:'start'})
}
async function discard(message:string) {
  try { await confirmAction(message,'放弃未保存的修改',{ type:'warning' }); return true } catch { return false }
}
async function leave() {
  if(busy.value || voiceBusy.value)return false
  const localLab = lab.value
  if(docDirty.value || localLab?.hasChanges || evidence.value.trim() || conclusion.value.trim() || (candidateSnapshot.value && candidateEdits()!==candidateSnapshot.value)) {
    if(!await discard('设计正文、拆解草稿或办理意见仍有修改。离开会放弃这些修改。'))return false
    if(view.value)resetEditor(view.value)
    localLab?.discard?.(); resetCandidates(); evidence.value=''; conclusion.value=''
  }
  return true
}
defineExpose({leave})
async function persistDesign(text=body.value) {
  const saved=await designWork.save(props.projectId,baseVersion.value,title.value,text)
  if (!alive) return
  view.value=saved; resetEditor(saved); resetCandidates()
  notice.value='已保存设计文档 V'+baseVersion.value
}
async function save() {await run(()=>persistDesign())}
async function breakdown(saveFirst = false) {
  await run(async()=>{
    if (saveFirst && docDirty.value) await persistDesign()
    if (!alive) return
    let data=await designWork.breakdown(props.projectId)
    if (!alive) return
    if (data.documentVersion!==baseVersion.value) throw new Error('其他人已更新文档，请重新读取后拆解')
    if (saveFirst && !data.items.length && !data.issues.length) {
      const rows=await designPackages(body.value)
      if (!alive) return
      if (!rows.length) throw new Error('设计正文已保存。还缺能对应到交付物的实施或检查依据，可口述补充后重试')
      const next=[body.value,...rows].join('\n\n')
      if (next.length>60000) throw new Error('设计正文已保存。拆解后超过长度限制，请分份整理')
      await persistDesign(next)
      if (!alive) return
      data=await designWork.breakdown(props.projectId)
      if (!alive) return
      if (data.documentVersion!==baseVersion.value) throw new Error('设计版本已变更，请重新读取交付项')
    }
    proposals.value=data.items.map(item=>({...item,ownerId:viewer.value?.employeeId || ''}))
    breakdownVersion.value=data.documentVersion; issues.value=data.issues; candidateSnapshot.value=candidateEdits()
  })
}
async function confirm(row:Candidate) {
  await run(async()=>{ const v=await designWork.confirm(props.projectId,{documentVersion:breakdownVersion.value,sourceKey:row.sourceKey,title:row.title,guidance:row.guidance,criterion:row.criterion,ownerId:row.ownerId,
      ...(row.parentTaskId ? {parentTaskId: row.parentTaskId} : {})}); if(!alive)return
    const task=v.tasks.find(t=>t.sourceKey===row.sourceKey)
    if(!task)throw new Error('工作站未返回该交付项的任务记录。')
    const originalRows=JSON.parse(candidateSnapshot.value || '[]') as string[][]
    view.value=v; row.existingTaskId=task.id; candidateSnapshot.value=JSON.stringify(originalRows.filter(fields=>fields[0]!==row.sourceKey))
    notice.value='已创建任务，已列入'+person(task.ownerId)+'的待办。'
  })
}
async function selectTask(id:string) {
  if(selected.value===id){await focusTask();return}
  if((evidence.value || conclusion.value) && !await discard('切换任务会放弃当前填写的办理意见。'))return
  evidence.value=''; conclusion.value=''; oldDoc.value=undefined; selected.value=id; await focusTask()
}
async function useAssignment() {
  if(!current.value || !lab.value)return
  if(lab.value.useAssignment(current.value)){mode.value='developer';advanced.value=true}
  await nextTick()
  workTools.value?.scrollIntoView({block:'start'})
}
async function reload() { if(await leave())await open() }
async function submit(passed?:boolean) {
  const t=current.value
  if(!t)return
  await run(async()=>{const v=passed===undefined
    ? await designWork.submit(props.projectId,t.id,t.version,evidence.value)
    : await designWork.review(props.projectId,t.id,t.version,passed,conclusion.value)
    if(!alive)return
    view.value=v; evidence.value=''; conclusion.value=''; notice.value=passed===undefined?'已提交检查':passed?'已检查通过':'已退回补充'
  })
}
async function source(version:number) {
  const taskId=selected.value
  await run(async()=>{const d=await designWork.source(props.projectId,version); if(alive && selected.value===taskId)oldDoc.value=d})
}
</script>
<template>
<section class="design-work" aria-label="项目设计与任务" :aria-busy="busy">
  <div v-if="error" ref="errorPanel" tabindex="-1"><ElAlert type="error" :closable="false" :title="error"><ElButton size="small" @click="reload">重新读取</ElButton></ElAlert></div>
  <p v-if="notice" role="status" class="design-notice">{{notice}}</p>
  <template v-if="view">
    <header class="design-head"><div><h3>技术设计文档</h3><span>{{baseVersion?'已保存 V'+baseVersion:'尚未建立设计文档'}}{{docDirty?' · 有未保存修改':''}}</span></div>
      <div v-if="view.canManage" class="design-modes" aria-label="设计工具"><button type="button" :aria-pressed="mode==='architect'" @click="mode='architect';advanced=true">架构师</button><button type="button" :aria-pressed="mode==='developer'" @click="mode='developer';advanced=true">程序员</button></div>
    </header>
    <fieldset v-if="view.canManage" :disabled="busy" class="design-editor">
      <div class="design-buttons">
        <ElButton @click="chooseSource">从项目资料填入</ElButton>
        <ProjectDictation :context-key="projectId+'/design'" :context="body" :disabled="busy"
          @busy="voiceBusy=$event" @text="value=>{body=[body,value].filter(Boolean).join('\n\n')}" />
      </div>
      <div v-if="choosing"><span v-if="!sources.length">当前没有可填入的项目资料</span>
        <ElButton v-for="doc in sources" :key="doc.id" text @click="insertSource(doc.id)">{{doc.filename}}</ElButton>
        <ElButton text @click="choosing=false">收起</ElButton></div>
      <label>文档标题<input v-model="title" maxlength="160" aria-label="文档标题" placeholder="为这份设计命名"></label>
      <label>设计正文<textarea v-model="body" maxlength="60000" rows="7" aria-label="设计正文" placeholder="写下需求来源、业务流程、参与人、数据怎么流转，以及失败时怎么处理。"></textarea></label>
      <details ref="workTools" :open="advanced" @toggle="advanced=($event.target as HTMLDetailsElement).open"><summary>{{mode==='architect'?'流程建模与仿真':'领域拆解工具'}}</summary><DesignWorkflowLab ref="lab" :body="body" :editable="!busy" :mode="mode" @update-body="body=$event" /></details>
      <div class="design-buttons">
        <ElButton type="primary" :disabled="busy || voiceBusy || !title.trim() || !body.trim()" @click="breakdown(true)">保存并拆解</ElButton>
        <ElButton :disabled="busy || voiceBusy || !docDirty || !title.trim() || !body.trim()" @click="save">保存设计文档</ElButton>
        <ElButton v-if="baseVersion && !docDirty" text :disabled="busy || voiceBusy" @click="breakdown()">按设计拆解</ElButton>
      </div>
    </fieldset>
    <template v-else><MessageMarkdown v-if="view.document" :text="view.document.body"/><p v-else>项目负责人尚未保存设计文档。</p></template>
    <section v-if="breakdownVersion" aria-label="待确认交付项" class="design-section">
      <h3>待确认交付项 <small>源自 V{{breakdownVersion}}</small></h3>
      <p v-if="!proposals.length">请补充这项工作要交付什么、怎样实施、由什么结果判断完成，再选择“保存并拆解”。</p>
      <p v-for="issue in issues" :key="issue">{{issue}}</p>
      <article v-for="row in proposals" :key="row.sourceKey">
        <h4>{{row.sourceTitle}}</h4>
        <p v-if="row.parentTaskId">父任务 · {{taskById.get(row.parentTaskId)?.title || row.parentTaskId}}</p>
        <p v-if="row.existingTaskId">已创建任务</p>
        <fieldset v-else :disabled="busy || docDirty" class="design-editor">
          <label>任务名称<input v-model="row.title" maxlength="160"></label>
          <label>实施指导<textarea v-model="row.guidance" maxlength="3000" rows="2"></textarea></label>
          <label>可核查结果<textarea v-model="row.criterion" maxlength="3000" rows="2"></textarea></label>
          <label>负责人<select v-model="row.ownerId"><option v-for="p in view.participantChoices" :key="p.id" :value="p.id">{{p.name}}</option></select></label>
          <div><ElButton :disabled="busy || docDirty || !row.ownerId || !row.title.trim() || !row.guidance.trim() || !row.criterion.trim()" @click="confirm(row)">确认创建任务</ElButton></div>
        </fieldset>
      </article>
    </section>
    <section class="design-section" aria-label="研发任务"><h3>研发任务 <small>{{view.tasks.length}} 项</small></h3>
      <p v-if="!view.tasks.length">确认交付项后，可在这里查看执行依据和检查结果。</p>
      <div v-for="task in view.tasks" :key="task.id" class="design-task"><div><strong>{{task.title}}</strong><small>{{person(task.ownerId)}} · {{statuses[task.status]}} · 设计 V{{task.documentVersion}}</small></div>
        <ElButton size="small" :disabled="busy" @click="selectTask(task.id)">办理任务</ElButton></div>
      <p v-if="selected && !current">当前项目中找不到指定任务，或你尚无权查看。</p>
      <article v-if="current" ref="taskDetail" tabindex="-1" class="design-detail"><h4>{{current.title}}</h4>
        <dl><dt>实施指导</dt><dd>{{current.guidance}}</dd><dt>可核查结果</dt><dd>{{current.criterion}}</dd></dl>
        <section v-if="current.parentTaskId" aria-label="父任务">
          <h5>父任务</h5><p>{{parent?.title || current.parentTaskId}}</p>
          <ElButton v-if="parent" size="small" :disabled="busy" @click="selectTask(parent.id)">查看父任务</ElButton>
          <ElButton v-if="current.parentDocumentVersion != null" size="small" :disabled="busy" @click="source(current.parentDocumentVersion)">查看父任务原文 V{{current.parentDocumentVersion}}</ElButton>
        </section>
        <section v-if="children.length" aria-label="子任务">
          <h5>子任务 · {{children.length}} 项</h5>
          <ul><li v-for="child in children" :key="child.id">
            <ElButton link type="primary" :disabled="busy" @click="selectTask(child.id)">{{child.title}}</ElButton>
            <small>{{statuses[child.status]}}</small>
          </li></ul>
        </section>
        <ElButton size="small" :disabled="busy" @click="source(current.documentVersion)">查看设计原文 V{{current.documentVersion}}</ElButton>
        <ElButton v-if="view.canManage && current.canSubmit" size="small" :disabled="busy" @click="useAssignment">从此任务开始领域拆解</ElButton>
        <details v-if="oldDoc" open><summary>{{oldDoc.title}} · V{{oldDoc.version}}</summary><MessageMarkdown :text="oldDoc.body"/></details>
        <ol><li v-for="(e,index) in current.history" :key="index"><b>{{events[e.action]}}</b> · {{person(e.actorId)}} · {{new Date(e.at).toLocaleString('zh-CN')}}<p v-if="e.text">{{e.text}}</p></li></ol>
        <div v-if="current.canSubmit" class="design-editor"><label>执行依据<textarea v-model="evidence" maxlength="3000" rows="3" placeholder="写下实际结果、复现步骤和可核对的材料位置。"></textarea></label>
          <div><ElButton type="primary" :disabled="busy || !evidence.trim()" @click="submit()">提交检查</ElButton></div></div>
        <div v-if="current.canReview" class="design-editor"><label>检查结论<textarea v-model="conclusion" maxlength="3000" rows="3" placeholder="对照检查要求，写下核对结果或需补充的证据。"></textarea></label>
          <div class="design-buttons"><ElButton :disabled="busy || !conclusion.trim()" @click="submit(false)">退回补充</ElButton><ElButton type="primary" :disabled="busy || !conclusion.trim()" @click="submit(true)">检查通过</ElButton></div></div>
      </article>
    </section>
  </template>
  <p v-else-if="busy" role="status">正在读取项目设计…</p>
</section>
</template>
<style scoped>
.design-work{max-width:980px;margin:0 auto;padding:12px 4px 28px;color:var(--mw-ink,#26332e)}
.design-head,.design-task,.design-buttons,.design-modes{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.design-head,.design-task{justify-content:space-between}
.design-work h3,.design-work h4{margin:0 0 6px}.design-work small,.design-head span,.design-work dt{font-size:13px;color:var(--mw-secondary,#52655d)}
.design-modes{gap:2px;background:#f1f3f1;border-radius:6px;padding:3px}.design-modes button{padding:5px 12px;border-radius:4px;color:inherit}.design-modes [aria-pressed=true]{background:white;box-shadow:0 1px 4px #253b3226;font-weight:650}
.design-editor{display:grid;gap:12px;margin:14px 0;padding:0;border:0;min-width:0}
.design-editor label{display:grid;gap:5px;font-weight:600;font-size:14px}
.design-editor input,.design-editor textarea,.design-editor select{font:inherit;font-weight:400;color:inherit;background:white;padding:8px 10px;border:1px solid #bdc9c2;border-radius:5px;max-width:100%;width:100%;box-sizing:border-box}
.design-editor textarea{resize:vertical;line-height:1.55}.design-editor select{max-width:320px}
.design-section{border-top:1px solid var(--mw-line,#d9dfda);margin-top:22px;padding-top:16px}
.design-section article{padding:14px 0;border-bottom:1px solid #e0e5e0}.design-task{padding:10px 0;border-bottom:1px solid #e4e8e4}.design-task small{display:block;margin-top:4px}
.design-detail dd,.design-detail li p{margin:4px 0 10px;white-space:pre-wrap;overflow-wrap:anywhere}.design-detail li{margin-bottom:7px}.design-notice{color:#27664c}
</style>

