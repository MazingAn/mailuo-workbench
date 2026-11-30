<script setup lang="ts">
import { computed, nextTick, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElDatePicker, ElInput, ElOption, ElSelect, ElProgress, ElTag, ElMessage } from 'element-plus'
import type { ExecutionStep, ExecutionView, PersonOption } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { viewer } from '../../application/session'
import { confirmAction } from '../primitives/confirm-action'
import { errorMessage, WorkstationError } from '../../api/workstation'
import ProjectExecutionGuide from './ProjectExecutionGuide.vue'
const props=defineProps<{projectId:string;organizationId:string;active:boolean;initialStage?:string}>()
const route = useRoute(), router = useRouter()
const view=shallowRef<ExecutionView>(),owners=shallowRef<PersonOption[]>([]),steps=ref<ExecutionStep[]>([]),historical=ref(false),selected=ref(''),loading=ref(false),saving=ref(false),error=ref(''),dirty=ref(false)
const labels={TODO:'待开始',IN_PROGRESS:'进行中',BLOCKED:'受阻',DONE:'已完成',SKIPPED:'已跳过'}
const states:Record<string,string>={NOT_STARTED:'尚未开始',IN_PROGRESS:'执行中',BLOCKED:'存在阻塞',COMPLETED:'执行完成'}
const current=computed(()=>steps.value.find(step=>step.id===selected.value))
const ownerName=computed(()=>owners.value.find(person=>person.id===current.value?.ownerId)?.name
  || (viewer.value?.employeeId===current.value?.ownerId ? viewer.value?.displayName : current.value?.ownerId) || '')
const recordHeading=ref<HTMLElement>()
const returnStage = new Map<string,string>()
function adoptDraft(id:string,patch:Partial<Pick<ExecutionStep,'evidence'|'note'>>){
  if(!view.value?.canManage || saving.value || current.value?.id!==id)return
  Object.assign(current.value,patch)
  dirty.value=true
  ElMessage.success('草稿已填入办理记录，请核对后保存执行进度')
  recordHeading.value?.focus()
}
let readGeneration = 0
function clearView() {
  view.value = undefined
  owners.value = []
  steps.value = []
  selected.value = ''
  dirty.value = false
}
function setView(value: ExecutionView, keepStage = '') {
  returnStage.clear()
  view.value = value
  steps.value = structuredClone(value.plan.steps)
  historical.value = value.plan.historical
  selected.value = value.plan.steps.find(step => step.id === keepStage)?.id || value.nextStepId || value.plan.steps.at(-1)?.id || ''
  dirty.value = false
}
async function openLinkedStage(id?: string) {
  if (!id || !view.value || !props.active) return
  if (!steps.value.some(step => step.id === id)) {
    selected.value = ''
    error.value = '当前执行计划中找不到回执对应的阶段，请重新核对项目'
    return
  }
  selected.value = id
  await nextTick()
  recordHeading.value?.focus()
}
watch(() => props.initialStage, id => { if (id !== selected.value) void openLinkedStage(id) })
function selectStage(id: string) {
  selected.value = id
  if (view.value?.plan.steps.some(step => step.id === id) && route.query.stage !== id)
    void router.replace({name:'project-detail', params:{id:props.projectId}, query:{...route.query, stage:id}})
}
async function load() {
  const generation = ++readGeneration
  clearView()
  error.value = ''
  loading.value = !!viewer.value
  if (!viewer.value) return
  try {
    const result = await projectActions.execution(props.projectId)
    if (generation !== readGeneration) return
    setView(result)
    await openLinkedStage(props.initialStage)
    if (result.canManage) {
      const people = await projectActions.owners(props.organizationId)
      if (generation === readGeneration) owners.value = people
    }
  } catch (failure) { if (generation === readGeneration) error.value = errorMessage(failure) }
  finally { if (generation === readGeneration) loading.value = false }
}
watch(() => JSON.stringify([props.projectId, viewer.value?.employeeId, [...(viewer.value?.permissions ?? [])].sort(), [...(viewer.value?.globalPermissions ?? [])].sort()]), load, { immediate: true })
async function save() {
  if (!view.value?.canManage || saving.value || !dirty.value) return
  const generation = readGeneration, stage = current.value
  const previous = view.value.plan.steps.find(item => item.id === stage?.id)
  const terminal = (state: ExecutionStep['state']) => state === 'DONE' || state === 'SKIPPED'
  const advance = stage && previous && terminal(stage.state) && !terminal(previous.state)
  saving.value = true
  error.value = ''
  try {
    const result = await projectActions.saveExecution(props.projectId, { version: view.value.plan.version, historical: historical.value, steps: steps.value })
    if (generation !== readGeneration) return
    setView(result, advance ? '' : stage?.id)
    if (route.query.stage && selected.value) selectStage(selected.value)
    ElMessage.success('执行进度已保存')
  } catch (failure) {
    if (generation === readGeneration) {
      if (failure instanceof WorkstationError && [401, 403, 404].includes(failure.status)) clearView()
      error.value = errorMessage(failure)
    }
  } finally { saving.value = false }
}
async function leave(){if(!viewer.value)return true;if(saving.value)return false;if(!dirty.value)return true;try{await confirmAction('执行进度尚未保存，离开后放弃本次修改。','离开执行引导',{confirmButtonText:'离开',cancelButtonText:'继续编辑'});return true}catch{return false}}
onBeforeRouteLeave(leave)
onBeforeRouteUpdate((to, from) => {
  // The execution editor stays mounted when only the visible project tab changes.
  if (to.name === from.name && to.params.id === from.params.id
      && to.query.archiveContract === from.query.archiveContract && to.query.section === from.query.section) return true
  return leave()
})
async function reload(){if(await leave())await load()}
function stateChanged(){if(current.value&&current.value.state!=='DONE')current.value.completedOn=null;dirty.value=true}
function add() {
  const id = 'action-' + crypto.randomUUID()
  returnStage.set(id, selected.value)
  steps.value.push({id, title:'新阶段', guidance:'填写本阶段要交付的结果和核对依据。', state:'TODO',
    ownerId:current.value?.ownerId || owners.value[0]?.id || '', plannedOn:null, completedOn:null, evidence:null, note:null})
  selected.value=id
  dirty.value=true
}
function discardNewStage() {
  const plan = view.value?.plan
  const id = selected.value
  if (!plan || !returnStage.has(id) || plan.steps.some(step=>step.id===id)) return
  steps.value=steps.value.filter(step=>step.id!==id)
  const previous=returnStage.get(id)
  returnStage.delete(id)
  selected.value=steps.value.find(step=>step.id===previous)?.id ?? steps.value[0]?.id ?? ''
  dirty.value=historical.value!==plan.historical || JSON.stringify(steps.value)!==JSON.stringify(plan.steps)
}
defineExpose({dirty,leave})
</script>
<template>
  <section class="project-execution" aria-label="项目执行引导">
    <p v-if="loading" role="status">正在读取执行计划…</p><ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <template v-if="view">
      <div class="execution-summary"><strong>项目进度 · {{states[view.state]}}</strong><ElProgress :percentage="view.progress" :stroke-width="6" /><ElCheckbox v-model="historical" :disabled="!view.canManage||saving" @change="dirty=true">补录过往项目</ElCheckbox></div>
      <div class="execution-layout">
        <nav class="execution-stage-list" aria-label="项目阶段">
          <header><strong>项目阶段</strong><small>{{ steps.length }} 个阶段</small></header>
          <ol class="execution-steps"><li v-for="(step,index) in steps" :key="step.id"><button type="button" :aria-current="selected===step.id?'step':undefined" @click="selectStage(step.id)">
            <span>{{index+1}}</span><strong>{{step.title}}</strong><small :data-state="step.state">{{labels[step.state]}}</small>
          </button></li></ol>
          <ElButton v-if="view.canManage" link :disabled="saving || loading" @click="add">新增项目阶段</ElButton>
        </nav>
        <div v-if="current" class="execution-detail">
          <ProjectExecutionGuide :key="readGeneration" :plan-version="view.plan.version" :step="current" :guide="view.phaseGuides?.[current.id]" :project-id="projectId" :owner="ownerName"
            :saved-stage="view.plan.steps.some(step=>step.id===current?.id)" :active="active" :can-edit="view.canManage" :saving="saving || loading" @adopt="adoptDraft">
            <template v-if="$slots.contracts" #contracts><slot name="contracts" /></template>
          </ProjectExecutionGuide>
          <section class="execution-editor" aria-label="阶段办理记录" @input="dirty=true">
          <h3 ref="recordHeading" tabindex="-1">办理记录</h3>
          <ElButton v-if="view.canManage && !view.plan.steps.some(step=>step.id===current?.id)" link :disabled="saving" @click="discardNewStage">撤销新增阶段</ElButton>
          <label>阶段名称<ElInput v-model="current.title" aria-label="阶段名称" :disabled="!view.canManage||saving" /></label>
          <label>执行状态<ElSelect v-model="current.state" aria-label="阶段执行状态" :disabled="!view.canManage||saving" @change="stateChanged"><ElOption v-for="(label,state) in labels" :key="state" :label="label" :value="state" /></ElSelect></label>
          <label>负责人<ElSelect v-model="current.ownerId" aria-label="阶段负责人" :disabled="!view.canManage||saving" @change="dirty=true"><ElOption v-for="person in owners" :key="person.id" :label="person.name" :value="person.id" /><ElOption v-if="!owners.some(person=>person.id===current?.ownerId)" :label="current.ownerId" :value="current.ownerId" /></ElSelect></label>
          <label>计划日期<ElDatePicker v-model="current.plannedOn" type="date" value-format="YYYY-MM-DD" aria-label="阶段计划日期" :disabled="!view.canManage||saving" @change="dirty=true" /></label>
          <label v-if="current.state==='DONE'">实际完成日期<ElDatePicker v-model="current.completedOn" type="date" value-format="YYYY-MM-DD" aria-label="阶段实际完成日期" :disabled="!view.canManage||saving" @change="dirty=true" /></label>
          <label class="execution-record-text">成果与核对依据<ElInput v-model="current.evidence" type="textarea" :rows="3" aria-label="阶段完成依据" :disabled="!view.canManage||saving" placeholder="例如交付物名称、资料编号、核对人或已确认结论" /></label>
          <label class="execution-record-text">阶段说明与待核实事项<ElInput v-model="current.note" type="textarea" :rows="2" aria-label="阶段说明" placeholder="记录下一步由谁核实什么。受阻或跳过时说明原因。" :disabled="!view.canManage||saving" /></label>
          </section>
        </div>
      </div>
      <div v-if="view.canManage" class="admin-toolbar-actions"><ElButton :disabled="saving || loading" @click="reload">重新读取</ElButton><ElButton type="primary" :disabled="loading || !dirty" :loading="saving" @click="save">保存执行进度</ElButton></div>
    </template>
  </section>
</template>
<style scoped>
.project-execution, .execution-detail, .execution-stage-list { display: grid; min-width: 0; gap: 12px; }
.execution-summary { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; }
.execution-summary .el-progress { flex: 1; max-width: 380px; min-width: 100px; }
.execution-summary .el-checkbox { margin-left: auto; }
.execution-layout { display: grid; grid-template-columns: clamp(176px,22%,235px) minmax(0,1fr); gap: 16px; }
.execution-stage-list { align-self: start; gap: 4px; padding: 9px; border: 1px solid var(--line); border-radius: 8px; background: var(--surface); }
.execution-stage-list > header { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 5px 4px 10px; }
.execution-stage-list header small, .execution-summary strong { color: var(--muted); font-size: 12px; }
.execution-stage-list > :deep(.el-button) { justify-self: start; margin: 3px 6px; font-size: 12px; }
.execution-steps { list-style: none; padding: 0; margin: 0; display: grid; gap: 2px; }
.execution-steps button { display: grid; grid-template-columns: 24px minmax(0,1fr); align-items: start; width: 100%; gap: 3px 8px; padding: 9px 6px; text-align: left; font: inherit; font-size: 13px; color: var(--text); border: 1px solid transparent; border-bottom-color: var(--line); border-radius: 5px; background: transparent; cursor: pointer; }
.execution-steps button[aria-current=step] { color: var(--brand); border-color: var(--el-color-primary-light-5); background: var(--brand-soft); }
.execution-steps button > span { display: grid; place-items: center; grid-row: 1 / 3; min-height: 24px; font-weight: 600; border-radius: 5px; background: var(--surface-quiet); font-variant-numeric: tabular-nums; }
.execution-steps button small { grid-column: 2; color: var(--muted); }
.execution-steps button small::before { content: ''; display: inline-block; width: 7px; height: 7px; margin-right: 5px; border-radius: 50%; border: 1px solid currentColor; }
.execution-steps small[data-state="IN_PROGRESS"] { color: var(--brand); }
.execution-steps small[data-state="DONE"] { color: var(--success); }
.execution-steps small[data-state="BLOCKED"] { color: var(--warning); }
.execution-steps small:is([data-state="IN_PROGRESS"],[data-state="DONE"],[data-state="BLOCKED"])::before { background: currentColor; }
.execution-steps strong { flex: 1; font-weight: 550; }
.execution-editor { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 8px 14px; padding-top: 12px; border-top: 1px solid var(--line); }
.execution-editor h3, .execution-editor > .el-button, .execution-editor .execution-record-text { grid-column: 1 / -1; }
.execution-editor h3 { margin: 0; font-size: 15px; }
.execution-editor label { display: grid; gap: 4px; font-size: 13px; }
.execution-editor :is(.el-select,.el-date-editor) { width: 100%; }
@container project-workspace (max-width:700px) {
  .execution-layout { grid-template-columns: minmax(0,1fr); gap: 10px; }
  .execution-steps { display: flex; overflow-x: auto; padding-bottom: 2px; }
  .execution-steps li { flex: none; }
  .execution-stage-list { padding: 4px; }
}
@container project-workspace (max-width:460px) {
  .execution-editor { grid-template-columns: minmax(0,1fr); }
}
</style>
