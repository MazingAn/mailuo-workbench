<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute } from 'vue-router'
import { ElAlert, ElButton, ElMessage } from 'element-plus'
import { ChevronRight, Plus, UsersRound } from 'lucide-vue-next'
import type { ExecutionStep } from '../../api/projects'
import type { GovernanceChange, GovernanceFields, GovernanceItem, GovernanceKind, GovernanceView } from '../../api/project-governance'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { governanceActions, governanceKinds, governanceRole, governanceSections, governanceStatus, initialStatus, projectViewerAccessKey } from '../../application/project-governance'
import { viewer } from '../../application/session'
import AdminDialog from '../primitives/AdminDialog.vue'
import GovernanceItemDialog from './GovernanceItemDialog.vue'

const props = defineProps<{
  projectId: string; organizationId: string; ownerId: string; section: string; steps?: ExecutionStep[]; initialStage?: string
}>()
const emit = defineEmits<{
  summary: [value: {memberCount: number; canManage: boolean} | undefined]
  loaded: [view: GovernanceView | undefined]; saved: [item: GovernanceItem]; error: [message: string]
}>()
const data = shallowRef<GovernanceView>(), loading = ref(false), error = ref('')
const currentSection = computed(() => governanceSections[props.section])
const rows = computed(() => (data.value?.items || []).filter(row => currentSection.value?.kinds.includes(row.kind)))
const person = (id: string) => data.value?.members.find(member => member.id === id)?.name || id
const stage = (id: string | null) => props.steps?.find(step => step.id === id)?.title || id || '项目整体'
const membersOpen = ref(false), formOpen = ref(false), busy = ref(false), materialBusy = ref(false)
const uploadOnOpen = ref(false)
const editError = ref(''), conflict = ref(false)
interface Editor { key: string; id: string; draft: GovernanceChange; original?: GovernanceItem; attempted?: string }
const editor = ref<Editor>(), drafts = new Map<string, Editor>()
let scope = 0, fetchSequence = 0
function publish(value?: GovernanceView) {
  data.value = value
  emit('loaded', value)
  emit('summary', value && {memberCount: value.members.length, canManage: value.canManage})
}
function hideEditor() {
  formOpen.value = false; editor.value = undefined; editError.value = ''; conflict.value = false; uploadOnOpen.value = false
}
function reset() {
  ++scope; ++fetchSequence; hideEditor(); drafts.clear(); membersOpen.value = false
  busy.value = false; materialBusy.value = false; error.value = ''; loading.value = false
  publish(); emit('error','')
}
async function refresh() {
  const sequence = ++fetchSequence
  if (!props.projectId || !viewer.value) return
  loading.value = true; error.value = ''; emit('error','')
  try {
    const result = await governanceActions.read(props.projectId)
    if (sequence !== fetchSequence) return
    publish(result)
    const current = editor.value
    if (current && !busy.value) {
      const row = result.items.find(item => item.id === current.id)
      if (current.original && !row || !result.canManage && !row?.canHandle) {
        drafts.clear(); hideEditor()
      } else if (current.original && row && current.original.version !== row.version) {
        markConflict()
      }
    }
  } catch (failure) {
    if (sequence !== fetchSequence) return
    error.value = errorMessage(failure); emit('error', error.value)
    publish(); drafts.clear(); hideEditor()
  } finally { if (sequence === fetchSequence) loading.value = false }
}
watch([() => props.projectId, () => projectViewerAccessKey(viewer.value)], () => { reset(); void refresh() }, {immediate: true, flush:'sync'})
onBeforeUnmount(() => { ++scope; ++fetchSequence })
onBeforeRouteLeave(() => !busy.value && !materialBusy.value)
onBeforeRouteUpdate(() => {
  if (busy.value || materialBusy.value) return false
  if (editor.value) closeEditor()
  membersOpen.value = false
})
function fields(row: GovernanceFields): GovernanceFields {
  return {kind: row.kind, title: row.title, description: row.description, status: row.status, ownerId: row.ownerId, dueOn: row.dueOn,
    stageId: row.stageId, materialRequired: row.materialRequired || false, materialIds: [...row.materialIds]}
}
function markConflict() {
  conflict.value = true; editError.value = '这条记录已有更新。请复制要保留的修改，再读取最新记录。'
}
function activate(value: Editor) {
  editor.value = drafts.get(value.key) || value
  formOpen.value = true; editError.value = ''; conflict.value = false
  if (value.original && editor.value.original?.version !== value.original.version) markConflict()
}
function closeEditor() {
  if (busy.value || materialBusy.value) return
  if (editor.value && (data.value?.canManage || editor.value.original?.canHandle)) drafts.set(editor.value.key, editor.value)
  hideEditor()
}
function create(kind: GovernanceKind, stageId?: string) {
  if (!data.value?.canManage || busy.value || materialBusy.value) return
  const targetStage = stageId || null
  activate({key: 'new/'+kind+'/'+(targetStage || ''), id: crypto.randomUUID(), draft: {
    kind, title:'', description:null, status:initialStatus[kind], ownerId: props.steps?.find(s=>s.id===targetStage)?.ownerId || props.ownerId,
    dueOn:null, stageId:targetStage, materialIds:[], materialRequired:kind === 'DELIVERABLE' && !!targetStage,
    version:0, requestId:crypto.randomUUID(), note:null,
  }})
}
function openItem(id: string, mode?: 'upload') {
  if (busy.value || materialBusy.value) return
  const row = data.value?.items.find(item => item.id === id)
  if (!row) { ElMessage.warning('这条记录已不可见，请重新读取项目'); return }
  uploadOnOpen.value = mode === 'upload' && row.kind === 'DELIVERABLE' && !!data.value?.canManage
  activate({key:id, id, original:row, draft:{...fields(row), version:row.version, requestId:crypto.randomUUID(), note:null}})
}
function openMembers() { membersOpen.value = true; if (!data.value && !loading.value) void refresh() }
const newTask = () => create('TASK', props.initialStage)
async function latest() {
  const active = editor.value, token = scope
  if (!active || busy.value || materialBusy.value) return
  drafts.delete(active.key); hideEditor()
  await refresh()
  if (scope === token && data.value?.items.some(row => row.id === active.id)) openItem(active.id)
}
async function save() {
  const active = editor.value, token = scope
  if (!active || busy.value || materialBusy.value || conflict.value || !(data.value?.canManage || active.original?.canHandle)) return
  const source = active.draft
  const input = {...source, title:source.title.trim(), description:source.description?.trim() || null,
    dueOn:source.dueOn || null, stageId:source.stageId || null, note:source.note?.trim() || null}
  if (!input.title || !input.ownerId || active.original && active.original.status !== input.status && !input.note) return
  if (input.kind === 'DELIVERABLE' && input.materialRequired && input.status === 'ACCEPTED' && !input.materialIds.length) {
    editError.value = '请先关联归档材料，再完成验收。'; return
  }
  if (active.original && JSON.stringify(fields(input)) === JSON.stringify(fields(active.original)) && !input.note) {
    editError.value = '请修改事项、选择下一状态或填写办理说明。'; return
  }
  const payload = JSON.stringify([fields(input), input.version, input.note])
  if (active.attempted !== payload) source.requestId = crypto.randomUUID()
  active.attempted = payload; input.requestId = source.requestId
  busy.value = true; editError.value = ''
  try {
    const saved = await governanceActions.save(props.projectId, active.id, input)
    if (scope !== token) return
    drafts.delete(active.key)
    await refresh()
    if (scope !== token) return
    busy.value = false
    hideEditor()
    ElMessage({type:'success',grouping:true,duration:1500,message:active.original ? '办理记录已保存' : governanceKinds[saved.kind]+'已创建'})
    emit('saved', saved)
  } catch (failure) {
    if (scope !== token) return
    if (failure instanceof WorkstationError && failure.status === 409) markConflict()
    else if (failure instanceof WorkstationError && [401,403,404].includes(failure.status)) {
      ElMessage.error(errorMessage(failure)); drafts.clear(); publish(); hideEditor(); await refresh()
    } else editError.value = errorMessage(failure)
  } finally { if (scope === token) busy.value = false }
}
defineExpose({openMembers, newTask, create, openItem, refresh})
const route = useRoute()
let openedLink = ''
watch([() => route.query.task, () => props.section, () => props.projectId, () => viewer.value?.employeeId, data], () => {
  const target = route.query.task
  if (props.section !== 'tasks' || typeof target !== 'string' || !data.value) { openedLink = ''; return }
  const key = JSON.stringify([props.projectId, viewer.value?.employeeId, target])
  if (openedLink === key) return
  openedLink = key
  const item = data.value.items.find(row => row.kind === 'TASK' && row.id === target && row.ownerId === viewer.value?.employeeId)
  if (item) openItem(item.id)
  else error.value = '这项任务已转派或不在当前可见范围，请返回个人列表刷新。'
}, {immediate:true})
</script>
<template>
  <section v-if="currentSection" class="project-governance" :aria-label="currentSection.title">
    <header class="governance-heading">
      <div><h2>{{currentSection.title}}</h2><span v-if="data">{{rows.length}} 项</span></div>
      <div v-if="data?.canManage" class="governance-add">
        <ElButton v-for="kind in currentSection.kinds" :key="kind" :icon="Plus" :disabled="busy || materialBusy" @click="create(kind)">新增{{governanceKinds[kind]}}</ElButton>
      </div>
    </header>
    <ElAlert v-if="error" :title="error" type="error" :closable="false"><ElButton link @click="refresh">重试</ElButton></ElAlert>
    <p v-else-if="loading && !data" class="governance-empty" role="status">正在读取项目记录…</p>
    <p v-else-if="data && !rows.length" class="governance-empty" role="status">暂无{{currentSection.title}}记录</p>
    <div v-else-if="data" class="governance-scroll">
      <ul class="governance-list"><li v-for="row in rows" :key="row.id">
        <button type="button" :disabled="busy || materialBusy" :aria-label="'查看'+governanceKinds[row.kind]+'：'+row.title" @click="openItem(row.id)">
          <span class="governance-identity"><small v-if="currentSection.kinds.length>1">{{governanceKinds[row.kind]}}</small>
            <strong>{{row.title}}</strong><small>{{stage(row.stageId)}} · {{person(row.ownerId)}}<template v-if="row.dueOn"> · 计划 {{row.dueOn}}</template></small></span>
          <span class="governance-state" :data-state="row.status">{{governanceStatus(row.status)}}</span><ChevronRight aria-hidden="true"/>
        </button>
      </li></ul>
    </div>
  </section>
  <AdminDialog v-model="membersOpen" title="项目成员" width="min(520px,96vw)" class="governance-dialog">
    <ElAlert v-if="error" :title="error" type="error" :closable="false"><ElButton link @click="refresh">重试</ElButton></ElAlert>
    <p v-else-if="loading && !data" role="status">正在读取成员…</p>
    <ul v-else-if="data?.members.length" class="governance-people"><li v-for="member in data.members" :key="member.id">
      <UsersRound aria-hidden="true"/><div><strong>{{member.name}}</strong><small>{{member.roles.map(governanceRole).join(' · ')}}</small></div>
    </li></ul>
    <p v-else>暂无项目成员</p>
    <template #footer><ElButton @click="membersOpen=false">关闭</ElButton></template>
  </AdminDialog>
  <GovernanceItemDialog v-if="editor && data" :key="editor.key" v-model="editor.draft" :open="formOpen" :current="editor.original" :members="data.members"
    :steps="steps || []" :project-id="projectId" :organization-id="organizationId" :can-manage="data.canManage" :busy="busy"
    :issue="editError" :conflict="conflict" :upload-on-open="uploadOnOpen" @close="closeEditor" @submit="save" @busy-material="value=>materialBusy=value"
    @latest="latest" @archived="ElMessage.success('原件已归档，保存本次办理后将关联到记录')"/>
</template>
<style scoped>
.project-governance {display:flex;flex-direction:column;flex:1 1 auto;min-width:0;min-height:0;overflow:hidden;border:1px solid var(--el-border-color-lighter);border-radius:8px;background:var(--el-bg-color,#fff)}
.governance-heading,.governance-heading>div,.governance-people li {display:flex;align-items:center;gap:10px}
.governance-heading {flex:none;justify-content:space-between;flex-wrap:wrap;padding:12px 16px;border-bottom:1px solid var(--el-border-color-lighter)}
.governance-heading h2 {margin:0;font-size:17px}
.governance-heading span,.governance-empty,.governance-identity small,.governance-people small {color:var(--el-text-color-secondary)}
.governance-scroll {overflow:auto;min-height:0}
.governance-list,.governance-people {list-style:none;margin:0;padding:0}
.governance-list li+li,.governance-people li+li {border-top:1px solid var(--el-border-color-lighter)}
.governance-list button {display:grid;width:100%;grid-template-columns:minmax(0,1fr) auto 16px;gap:14px;align-items:center;text-align:left;padding:13px 16px;border:0;background:transparent;font:inherit;color:inherit;cursor:pointer}
.governance-list button:hover,.governance-list button:focus-visible {background:var(--el-fill-color-light)}
.governance-list svg {width:16px;height:16px;color:var(--el-text-color-secondary)}
.governance-identity,.governance-people li>div {display:grid;gap:3px;overflow-wrap:anywhere}
.governance-state {font-size:12px;color:var(--el-color-primary);background:var(--el-color-primary-light-9);border-radius:12px;padding:2px 9px}
.governance-state:is([data-state=PASSED],[data-state=DONE],[data-state=ACCEPTED],[data-state=RESOLVED],[data-state=IMPLEMENTED]) {color:var(--el-color-success-dark-2);background:var(--el-color-success-light-9)}
.governance-state:is([data-state=BLOCKED],[data-state=RETURNED],[data-state=REJECTED]) {color:var(--el-color-warning-dark-2);background:var(--el-color-warning-light-9)}
.governance-empty {margin:0;padding:28px 16px;text-align:center}
.governance-people li {padding:12px 0}.governance-people svg {width:20px;color:var(--el-color-primary)}
</style>
