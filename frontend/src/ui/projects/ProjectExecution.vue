<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { ElAlert, ElButton, ElCheckbox, ElDatePicker, ElInput, ElInputNumber, ElMessage, ElOption, ElSelect } from 'element-plus'
import { BookOpen, Check, ChevronRight, ClipboardCheck, Play, Pencil, Plus } from 'lucide-vue-next'
import type { ExecutionStep, ExecutionView, PersonOption, ProjectContractSummary, StageSourceRef } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { openBusinessConversation } from '../../application/business-conversation'
import { viewer } from '../../application/session'
import { errorMessage, WorkstationError } from '../../api/workstation'
import AdminDialog from '../primitives/AdminDialog.vue'
import { confirmAction } from '../primitives/confirm-action'
import StageResults from './StageResults.vue'
import { stageResultKind } from '../../application/stage-results'
import StageExecutionFacts from './StageExecutionFacts.vue'
import StageQuestionLaunch from './StageQuestionLaunch.vue'
import AdminDrawer from '../primitives/AdminDrawer.vue'
import type { GovernanceKind, GovernanceView } from '../../api/project-governance'
import { governanceStatus } from '../../application/project-governance'
import { stagePercent } from '../../application/project-stage-facts'
import { projectMilestone } from '../../application/project-milestone'

const props = defineProps<{projectId:string; organizationId:string; templateId:string; active:boolean; initialStage?:string; projectName?:string; contracts?:ProjectContractSummary[]; governance?:GovernanceView; governanceError?:string}>()
const route = useRoute(), router = useRouter()
const emit = defineEmits<{plan:[value:ExecutionView | undefined]; 'governance-new':[kind:GovernanceKind,stageId:string]; 'governance-open':[id:string,mode?:'upload']; 'governance-refresh':[]; contracts:[]}>()
const labels = { TODO:'待开始', IN_PROGRESS:'进行中', BLOCKED:'受阻', DONE:'已完成', SKIPPED:'已跳过' }
const view = shallowRef<ExecutionView>(), owners = shallowRef<PersonOption[]>([])
watch(view, value => emit('plan',value), {flush:'sync'})
const selected = ref(''), loading = ref(false), error = ref(''), editingError = ref('')
const form = ref<ExecutionStep>(), historical = ref(false), saving = ref(false), conflict = ref(false), original = ref('')
const dialog = computed(() => !!form.value)
const dirty = computed(() => !!form.value && original.value !== JSON.stringify([form.value, historical.value]))
const steps = computed(() => view.value?.plan.steps ?? [])
const current = computed(() => steps.value.find(step => step.id === selected.value))
const resultKind = computed(() => current.value && stageResultKind(props.templateId,current.value))
const resultLabel = computed(() => resultKind.value === 'iteration' ? '迭代任务' : resultKind.value === 'requirements' ? '需求原文' : '方案与原型原文')
const checklist = ref(false), results = ref(false), navigating = ref(false)
const stageItems = computed(() => props.governance?.items.filter(item => item.stageId === selected.value) ?? [])
const phaseGuide = computed(() => view.value?.phaseGuides[selected.value])
watch([selected,()=>props.active,()=>props.projectId,viewer],() => { checklist.value = false; results.value = false })
function createItem(kind:GovernanceKind) { checklist.value=false; emit('governance-new',kind,selected.value) }
function openItem(id:string,mode?:'upload') { checklist.value=false; emit('governance-open',id,mode) }
const ownerName = computed(() => owners.value.find(person => person.id === current.value?.ownerId)?.name
  || (viewer.value?.employeeId === current.value?.ownerId ? viewer.value?.displayName : current.value?.ownerId))
let generation = 0
function setSelected(preferred?:string) {
  selected.value = preferred ?? (view.value && projectMilestone(view.value).defaultId) ?? ''
}
function selectStage(id:string) {
  selected.value = id
  if (route.query.stage !== id) void router.replace({name:'project-detail', params:{id:props.projectId}, query:{...route.query,step:'execution',stage:id}})
}
async function load() {
  const token = ++generation
  form.value = undefined; view.value = undefined; owners.value = []; error.value = ''; saving.value = false
  loading.value = !!viewer.value
  if (!viewer.value) return
  try {
    const result = await projectActions.execution(props.projectId)
    if (token !== generation) return
    view.value = result; setSelected(props.initialStage); loading.value = false
    if (result.canManage) {
      const people = await projectActions.owners(props.organizationId)
      if (token === generation) owners.value = people
    }
  } catch (e) { if (token === generation) error.value = errorMessage(e) }
  finally { if (token === generation) loading.value = false }
}
watch([()=>props.projectId, ()=>viewer.value], load, {immediate:true})
watch(()=>props.initialStage, stage => setSelected(stage))
onBeforeUnmount(()=>{ generation++ })
function edit(add = false) {
  if (!view.value?.canManage || saving.value) return
  const base = add ? {id:'action-'+crypto.randomUUID(),title:'',guidance:null,state:'TODO' as const,
    ownerId:current.value?.ownerId || viewer.value?.employeeId || '',plannedOn:null,completedOn:null,evidence:null,note:null} : current.value
  if (!base) return
  historical.value = view.value.plan.historical
  form.value = {...base}; original.value = JSON.stringify([form.value,historical.value])
  editingError.value = ''; conflict.value = false
}
async function leave() {
  if (!viewer.value) return true
  if (saving.value) return false
  if (!dirty.value) return true
  try { await confirmAction('这次阶段修改尚未保存。', '放弃修改？', {confirmButtonText:'放弃修改',cancelButtonText:'继续编辑'}); return true }
  catch { return false }
}
async function dismiss() { if (await leave()) form.value = undefined }
onBeforeRouteLeave(leave)
onBeforeRouteUpdate(async (to,from) => {
  if (to.fullPath !== from.fullPath && form.value) {
    if (!await leave()) return false
    form.value = undefined
  }
})
async function save() {
  const plan = view.value?.plan, entry = form.value, token = generation
  if (!plan || !view.value?.canManage || !entry || !dirty.value || saving.value || conflict.value) return
  if (!entry.title.trim() || !entry.ownerId) { editingError.value = '请填写阶段名称并选择负责人'; return }
  if (['IN_PROGRESS','BLOCKED'].includes(entry.state) && entry.progressPercent != null && stagePercent(entry) == null) { editingError.value = '进行中或受阻的阶段进度须为 0 至 99 的整数'; return }
  const patch = {...entry, progressPercent:stagePercent(entry), completedOn:entry.state === 'DONE' ? entry.completedOn : null}
  const updated = plan.steps.some(s => s.id === entry.id) ? plan.steps.map(s => s.id === entry.id ? patch : s) : [...plan.steps,patch]
  saving.value = true; editingError.value = ''
  try {
    const result = await projectActions.saveExecution(props.projectId, {version:plan.version,historical:historical.value,steps:updated})
    if (token !== generation) return
    view.value = result; form.value = undefined; selectStage(entry.id); ElMessage.success('阶段已保存')
  } catch (e) {
    if (token !== generation) return
    if (e instanceof WorkstationError && [401,403,404].includes(e.status)) {
      view.value = undefined; form.value = undefined; error.value = errorMessage(e)
    } else {
      conflict.value = e instanceof WorkstationError && e.status === 409
      editingError.value = conflict.value ? '阶段已被其他人更新。请复制需要保留的内容，再载入最新记录。' : errorMessage(e)
    }
  } finally { if (token === generation) saving.value = false }
}
async function guide(question?:string, selectedSources?:StageSourceRef[]) {
  if (!current.value || navigating.value) return
  navigating.value=true
  try { await openBusinessConversation(router, {kind:'project-stage',projectId:props.projectId,stageId:current.value.id,question,selectedSources}) }
  catch (e) { error.value = errorMessage(e) }
  finally { navigating.value=false }
}
defineExpose({dirty,leave})
</script>
<template>
  <section class="project-execution" aria-label="项目执行进度">
    <p v-if="loading" role="status">正在读取项目阶段…</p>
    <ElAlert v-if="error" type="error" :closable="false" :title="error"><ElButton link @click="load">重试</ElButton></ElAlert>
    <template v-if="view">
      <aside class="stage-rail" aria-label="项目阶段">
        <header><strong>项目阶段</strong><span>{{steps.length}} 个阶段</span></header>
        <nav aria-label="选择项目阶段"><button v-for="(step,i) in steps" :key="step.id" :aria-current="selected===step.id?'step':undefined" @click="selectStage(step.id)">
          <span class="step-index">{{i+1}}</span><span class="step-label">{{step.title}}</span><ChevronRight class="step-chevron" aria-hidden="true"/>
          <small class="state" :data-state="step.state"><Check v-if="step.state==='DONE'" aria-hidden="true"/>{{labels[step.state]}}<span v-if="stagePercent(step)!=null">{{stagePercent(step)}}%</span></small>
          <span class="step-track" aria-hidden="true"><i v-if="stagePercent(step)!=null" :class="{done:step.state==='DONE'}" :style="{width:stagePercent(step)+'%'}"></i></span>
        </button></nav>
        <label class="stage-picker"><span>查看阶段</span><select aria-label="选择项目阶段" :value="selected" @change="selectStage(($event.target as HTMLSelectElement).value)">
          <option v-for="step in steps" :key="step.id" :value="step.id">{{step.title}} · {{labels[step.state]}}</option></select></label>
        <ElButton v-if="view.canManage" link :icon="Plus" @click="edit(true)">新增阶段</ElButton>
      </aside>
      <div v-if="current" class="stage-workspace">
        <section class="stage-body" :aria-label="current.title">
          <header class="stage-heading">
            <div class="stage-title"><h2>{{current.title}}</h2><span class="state stage-badge" :data-state="current.state">{{labels[current.state]}}</span></div>
            <div class="stage-progress">
              <span>阶段进度 <b>{{stagePercent(current)!=null ? stagePercent(current)+'%' : current.state==='SKIPPED' ? '已跳过' : '待登记'}}</b></span>
              <progress v-if="stagePercent(current)!=null" :value="stagePercent(current)!" max="100" aria-label="本阶段完成率"/>
              <button v-if="view.canManage && stagePercent(current)==null && current.state!=='SKIPPED'" class="small-link" @click="edit()">登记</button>
            </div>
            <p v-if="phaseGuide?.goal || current.guidance" class="stage-goal">{{phaseGuide?.goal || current.guidance}}</p>
          </header>
          <StageExecutionFacts v-if="active" :key="current.id" :project-id="projectId" :step="current" :contracts="contracts || []" :governance="governance" :governance-error="governanceError"
            @create="createItem('DELIVERABLE')" @create-record="createItem('COMMUNICATION')" @open="openItem" @refresh="emit('governance-refresh')" @contracts="emit('contracts')">
            <div class="stage-actions">
              <ElButton type="primary" :icon="Play" :loading="navigating" @click="guide()">带我办理这个阶段</ElButton>
              <ElButton :icon="ClipboardCheck" @click="checklist=true">查看办理清单</ElButton>
              <ElButton v-if="resultKind" link :icon="BookOpen" @click="results=true">{{resultLabel}}</ElButton>
            </div>
          </StageExecutionFacts>
        </section>
        <StageQuestionLaunch :project-id="projectId" :stage-id="current.id" :members="governance?.members || []" :busy="navigating" @ask="guide"/>
        <AdminDrawer v-model="checklist" title="阶段办理清单" size="min(540px,96vw)" destroy-on-close>
          <section v-if="checklist" class="stage-checklist">
            <h3>{{current.title}}</h3>
            <p v-if="ownerName || current.plannedOn">{{[ownerName && '负责人 '+ownerName,current.plannedOn && '计划 '+current.plannedOn].filter(Boolean).join(' · ')}}</p>
            <h4>已登记事项</h4>
            <p v-if="!governance">{{ governanceError || '正在读取…' }}</p><p v-else-if="!stageItems.length">本阶段尚未登记办理事项。</p>
            <ul v-else><li v-for="item in stageItems" :key="item.id"><button class="check-item" @click="openItem(item.id)"><span>{{item.title}}</span><small>{{governanceStatus(item.status)}}</small><ChevronRight/></button></li></ul>
            <template v-if="phaseGuide?.actions.length"><h4>模板建议步骤</h4><ol><li v-for="(action,index) in phaseGuide.actions" :key="index">{{action}}</li></ol></template>
            <template v-if="phaseGuide?.completion"><h4>完成条件</h4><p>{{phaseGuide.completion}}</p></template>
            <template v-if="current.evidence || current.note || current.completedOn"><h4>已保存的阶段记录</h4><p v-if="current.evidence">{{current.evidence}}</p><p v-if="current.note">{{current.note}}</p><p v-if="current.completedOn">完成于 {{current.completedOn}}</p></template>
          </section>
          <template #footer><ElButton v-if="view.canManage" :icon="Pencil" @click="checklist=false; edit()">编辑阶段</ElButton><ElButton v-if="governance?.canManage" type="primary" :icon="Plus" @click="createItem('TASK')">新增办理事项</ElButton></template>
        </AdminDrawer>
        <AdminDrawer v-if="resultKind" v-model="results" :title="resultLabel" size="min(880px,96vw)" destroy-on-close>
          <StageResults v-if="active && results" :key="projectId+'/'+current.id" :project-id="projectId" :step="current" :template-id="templateId"/>
        </AdminDrawer>
      </div>
      <p v-else role="status">当前计划中没有这个阶段，请从项目阶段中选择。</p>
    </template>
    <AdminDialog :model-value="dialog" :title="steps.some(s=>s.id===form?.id)?'编辑阶段':'新增项目阶段'" width="min(620px,96vw)" :before-close="dismiss" :close-on-click-modal="false">
      <div v-if="form" class="stage-form">
        <ElAlert v-if="editingError" class="full" :title="editingError" type="error" :closable="false"/>
        <label class="full">阶段名称<ElInput v-model="form.title" aria-label="阶段名称" maxlength="120" :disabled="saving"/></label>
        <label>阶段状态<ElSelect v-model="form.state" @change="form.progressPercent = null" aria-label="阶段执行状态" :disabled="saving"><ElOption v-for="(name,state) in labels" :key="state" :label="name" :value="state"/></ElSelect></label>
        <label>负责人<ElSelect v-model="form.ownerId" aria-label="阶段负责人" :disabled="saving" filterable><ElOption v-for="p in owners" :key="p.id" :value="p.id" :label="p.name"/><ElOption v-if="form.ownerId && !owners.some(p=>p.id===form?.ownerId)" :value="form.ownerId" :label="form.ownerId"/></ElSelect></label>
        <label v-if="form.state==='IN_PROGRESS' || form.state==='BLOCKED'">阶段进度（%）<ElInputNumber v-model="form.progressPercent" :min="0" :max="99" :precision="0" :disabled="saving" aria-label="阶段进度百分比" placeholder="待登记"/></label>
        <label>计划日期<ElDatePicker v-model="form.plannedOn" aria-label="阶段计划日期" type="date" value-format="YYYY-MM-DD" :disabled="saving"/></label>
        <label v-if="form.state==='DONE'">完成日期<ElDatePicker v-model="form.completedOn" aria-label="阶段实际完成日期" type="date" value-format="YYYY-MM-DD" :disabled="saving"/></label>
        <label class="full">成果与依据<ElInput v-model="form.evidence" aria-label="阶段完成依据" type="textarea" :rows="2" maxlength="3000" :disabled="saving"/></label>
        <label class="full">阶段说明<ElInput v-model="form.note" aria-label="阶段说明" type="textarea" :rows="2" maxlength="3000" :disabled="saving"/></label>
        <ElCheckbox v-model="historical" class="full" :disabled="saving">补录过往项目</ElCheckbox>
      </div>
      <template #footer><ElButton :disabled="saving" @click="dismiss">取消</ElButton>
        <ElButton v-if="conflict" @click="load">载入最新记录</ElButton>
        <ElButton v-else type="primary" :loading="saving" :disabled="!dirty" @click="save">保存阶段</ElButton></template>
    </AdminDialog>
  </section>
</template>
<style scoped>
.project-execution{height:100%;min-height:0;min-width:0;box-sizing:border-box;display:grid;grid-template-columns:clamp(204px,22%,305px) minmax(0,1fr);grid-template-rows:minmax(0,1fr);gap:clamp(12px,1.1vw,20px);padding:clamp(10px,1.25vw,21px) 0 10px}
.project-execution>:is(p,.el-alert){grid-column:1/-1;align-self:start}.project-execution:has(>.el-alert){grid-template-rows:auto minmax(0,1fr)}
.stage-rail,.stage-body{min-width:0;min-height:0;background:var(--surface);border:1px solid var(--line);border-radius:9px}
.stage-rail,.stage-workspace{display:flex;flex-direction:column;min-width:0;min-height:0}
.stage-rail{overflow:hidden}.stage-rail header{display:flex;align-items:center;justify-content:space-between;gap:8px;padding:15px 16px;border-bottom:1px solid var(--line);background:var(--surface-canvas)}.stage-rail header strong{font-size:clamp(16px,1.15vw,20px)}.stage-rail header span{font-size:13px;color:var(--muted)}
.stage-rail nav{min-height:0;overflow:auto;padding:2px;overscroll-behavior:contain}
.stage-rail nav button{width:100%;display:grid;grid-template-columns:31px minmax(0,1fr) 16px;align-items:center;gap:5px 12px;padding:clamp(10px,.9vw,16px) 12px;border:1px solid transparent;border-bottom-color:var(--line);border-radius:7px;background:transparent;color:var(--text);font:inherit;text-align:left;cursor:pointer}
.stage-rail nav button:hover{background:var(--surface-canvas)}.stage-rail nav button[aria-current]{border-color:var(--el-color-primary-light-3);background:var(--el-color-primary-light-9)}
.step-index{grid-row:1/3;align-self:start;display:grid;place-items:center;border-radius:6px;background:var(--surface-quiet);height:30px;font-size:16px}.step-label{font-weight:600;font-size:clamp(14px,1.07vw,18px);line-height:1.35;overflow-wrap:anywhere}
[aria-current] .step-index{background:var(--el-color-primary-light-8);color:var(--brand)}.step-chevron{grid-row:1/3;grid-column:3;color:var(--muted);width:16px;height:16px}[aria-current] .step-chevron{color:var(--brand)}
.step-track{grid-column:2/-1;background:var(--line);border-radius:4px;height:6px;overflow:hidden;margin-block:3px 0}.step-track i{display:block;height:100%;background:var(--brand);border-radius:inherit}.step-track .done{background:var(--success)}
.state{display:inline-flex;align-items:center;gap:6px;white-space:nowrap;font-size:13px;color:var(--muted)}.state:before{content:'';width:10px;height:10px;box-sizing:border-box;border-radius:50%;border:1px solid currentColor;flex:none}.state>span{margin-left:2px;padding-left:8px;border-left:1px solid var(--line)}.stage-rail .state{grid-column:2/-1;grid-row:2}.stage-rail .state>svg{width:12px;height:12px;color:var(--surface);background:var(--success);border-radius:50%;padding:1px}
.stage-rail .state[data-state=DONE]:before{display:none}.state[data-state=IN_PROGRESS]{color:var(--brand)}.state[data-state=IN_PROGRESS]:before{background:var(--brand);border-color:var(--brand)}.state[data-state=DONE]:before{background:var(--success);border-color:var(--success)}.state[data-state=BLOCKED]:before{background:var(--warning);border-color:var(--warning)}
.stage-rail>.el-button{margin:6px 14px;align-self:flex-start;color:var(--muted)}.stage-picker{display:none}
.stage-workspace{gap:clamp(10px,1.3vw,21px)}.stage-body{container:stage-pane / inline-size;flex:1;overflow:auto;overscroll-behavior:contain;padding:clamp(12px,1.1vw,20px) clamp(12px,1vw,18px) 8px}
.stage-heading{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:6px 10px}.stage-title{display:flex;align-items:center;flex-wrap:wrap;gap:8px 14px;min-width:0}.stage-title h2{font-size:clamp(19px,1.65vw,28px);line-height:1.35;font-weight:650;margin:0;overflow-wrap:anywhere}
.stage-badge{border-radius:99px;padding:2px 9px;background:var(--surface-quiet)}.stage-badge[data-state=IN_PROGRESS]{background:var(--brand-soft)}.stage-badge[data-state=DONE]{background:var(--el-color-success-light-9);color:var(--success)}
.stage-goal{grid-column:1/-1;font-size:clamp(13px,1vw,16px);color:var(--muted);line-height:1.55;margin:0}
.stage-progress{display:flex;align-items:center;gap:8px;font-size:13px;color:var(--muted);font-variant-numeric:tabular-nums}.stage-progress b{font-size:14px;font-weight:550;color:var(--text)}
.stage-progress progress{appearance:none;width:clamp(48px,9vw,150px);height:8px;border:0;border-radius:6px;overflow:hidden}.stage-progress progress::-webkit-progress-bar{background:var(--line)}.stage-progress progress::-webkit-progress-value{background:var(--brand);border-radius:6px}
.small-link{border:0;background:transparent;color:var(--brand);cursor:pointer;font:inherit}.stage-actions{display:flex;align-items:center;gap:7px 11px;flex-wrap:wrap;margin:clamp(12px,1.25vw,21px) 0}.stage-actions .el-button{margin:0;min-height:36px}
.stage-checklist h3{font-size:19px;margin:0 0 8px}.stage-checklist h4{font-size:15px;margin:20px 0 6px}.stage-checklist p,.stage-checklist li{font-size:14px;line-height:1.6;overflow-wrap:anywhere}.stage-checklist p{margin:3px 0;color:var(--muted);white-space:pre-line}.stage-checklist ul{padding:0;margin:0;list-style:none}.stage-checklist ol{padding-left:22px}.check-item{display:flex;align-items:center;gap:7px;border:0;border-bottom:1px solid var(--line);padding:9px 0;background:transparent;text-align:left;font:inherit;color:var(--text);width:100%;cursor:pointer}.check-item small{margin-left:auto;color:var(--muted);white-space:nowrap}.check-item svg{width:15px;height:15px;flex:none}
.stage-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.stage-form label{min-width:0;display:grid;gap:4px;font-size:13px}.stage-form .full{grid-column:1/-1}.stage-form :deep(.el-date-editor),.stage-form :deep(.el-input-number){width:100%}
@container stage-pane (max-width:700px){.stage-heading{grid-template-columns:minmax(0,1fr)}.stage-progress{grid-row:3}.stage-actions .el-button{min-height:32px}.stage-title h2{font-size:20px}}
@container project-workspace (max-width:920px){.project-execution{display:flex;flex-direction:column;gap:7px;padding:7px 0}.stage-rail{flex:none;flex-direction:row;align-items:center;gap:8px;padding:4px 8px}.stage-rail header,.stage-rail nav{display:none}.stage-picker{display:flex;align-items:center;gap:6px;min-width:0;flex:1;font-size:12px;color:var(--muted)}.stage-picker select{font:inherit;min-width:0;flex:1;font-size:14px;padding:4px;color:var(--text);border:1px solid var(--line);border-radius:5px;background:var(--surface)}.stage-rail>.el-button{margin:0}.stage-workspace{flex:1;gap:7px}.stage-body{padding:10px}.stage-actions{gap:5px}}
@media(max-height:610px){.project-execution{padding-block:4px}.stage-workspace{gap:5px}.stage-rail header{padding-block:8px}.stage-rail nav button{padding-block:7px}}
</style>
