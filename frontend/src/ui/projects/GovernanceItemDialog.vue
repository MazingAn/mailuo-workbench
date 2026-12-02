<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElInput, ElOption, ElSelect } from 'element-plus'
import type { ExecutionStep, PersonOption } from '../../api/projects'
import type { GovernanceChange, GovernanceItem, GovernanceMember } from '../../api/project-governance'
import { errorMessage } from '../../api/workstation'
import { governanceKinds, governanceStatus, nextStatuses } from '../../application/project-governance'
import { projectActions } from '../../application/projects'
import AdminDialog from '../primitives/AdminDialog.vue'
import GovernanceMaterials from './GovernanceMaterials.vue'

const props = defineProps<{
  open: boolean; projectId: string; organizationId: string; current?: GovernanceItem; members: GovernanceMember[]
  steps: ExecutionStep[]; canManage: boolean; busy: boolean; issue: string; conflict: boolean; uploadOnOpen: boolean
}>()
const draft = defineModel<GovernanceChange>({ required: true })
const emit = defineEmits<{ close: []; submit: []; latest: []; archived: []; busyMaterial: [boolean] }>()
const owners = shallowRef<PersonOption[]>([]), ownerError = ref(''), ownerLoading = ref(false)
const materialBusy = ref(false)
const extras = ref(Boolean(props.uploadOnOpen || props.current?.description || draft.value.materialRequired || props.current?.materialIds.length))
const editable = computed(() => props.canManage || !!props.current?.canHandle)
const locked = computed(() => props.busy || materialBusy.value || props.conflict)
const choices = computed(() => props.current ? [props.current.status, ...nextStatuses(props.current.kind, props.current.status)] : [draft.value.status])
const changedState = computed(() => !!props.current && props.current.status !== draft.value.status)
const title = computed(() => (props.current ? editable.value ? '办理' : '查看' : '新增') + governanceKinds[draft.value.kind])
const person = (id: string) => props.members.find(p => p.id === id)?.name || owners.value.find(p => p.id === id)?.name || id
const notes = computed(() => [...(props.current?.history || [])].sort((a, b) => b.version - a.version))
const stamp = new Intl.DateTimeFormat('zh-CN', {year:'numeric', month:'2-digit', day:'2-digit', hour:'2-digit', minute:'2-digit'})
const date = (iso: string) => Number.isFinite(Date.parse(iso)) ? stamp.format(new Date(iso)) : iso
let ownersRequest = 0
async function loadOwners() {
  const request = ++ownersRequest
  if (!props.open || !props.canManage) return
  ownerLoading.value = true; ownerError.value = ''
  try {
    const result = await projectActions.owners(props.organizationId)
    if (request === ownersRequest) owners.value = result
  } catch (failure) {
    if (request === ownersRequest) ownerError.value = errorMessage(failure)
  } finally { if (request === ownersRequest) ownerLoading.value = false }
}
watch([() => props.open, () => props.organizationId, () => props.canManage], loadOwners, {immediate: true})
function setMaterialBusy(value: boolean) { materialBusy.value = value; emit('busyMaterial', value) }
function close() { if (!props.busy && !materialBusy.value) emit('close') }
</script>
<template>
  <AdminDialog :model-value="open" :title="title" width="min(670px,96vw)" class="governance-dialog" :before-close="close"
    :close-on-click-modal="false" :show-close="!busy && !materialBusy" :close-on-press-escape="!busy && !materialBusy">
    <form class="governance-form" aria-label="项目事项办理表单" @submit.prevent="emit('submit')">
      <ElAlert v-if="issue" :title="issue" type="error" :closable="false">
        <ElButton v-if="conflict" link @click="emit('latest')">放弃此草稿并读取最新记录</ElButton>
      </ElAlert>
      <template v-if="canManage">
        <label>名称<ElInput v-model="draft.title" :disabled="locked" :aria-label="governanceKinds[draft.kind]+'名称'" maxlength="200"/></label>
        <div class="governance-fields">
          <label>负责人<ElSelect v-model="draft.ownerId" :disabled="locked" :loading="ownerLoading" filterable aria-label="事项负责人">
            <ElOption v-if="draft.ownerId && !owners.some(p=>p.id===draft.ownerId)" :label="person(draft.ownerId)" :value="draft.ownerId"/>
            <ElOption v-for="p in owners" :key="p.id" :label="p.name" :value="p.id"/>
          </ElSelect></label>
          <label>计划日期<input v-model="draft.dueOn" aria-label="计划日期" type="date" :disabled="locked"/></label>
        </div>
        <ElAlert v-if="ownerError" :title="ownerError" type="warning" :closable="false"><ElButton link @click="loadOwners">重读负责人</ElButton></ElAlert>
        <label>所属阶段<ElSelect v-model="draft.stageId" clearable :value-on-clear="null" :disabled="locked" aria-label="所属阶段" placeholder="项目整体">
          <ElOption v-if="draft.stageId && !steps.some(s=>s.id===draft.stageId)" :value="draft.stageId" :label="draft.stageId"/>
          <ElOption v-for="stage in steps" :key="stage.id" :value="stage.id" :label="stage.title"/>
        </ElSelect></label>
        <ElCheckbox v-if="draft.kind==='DELIVERABLE'" v-model="draft.materialRequired" :disabled="locked" @change="extras=true">需要归档材料</ElCheckbox>
      </template>
      <template v-else-if="current">
        <h3>{{current.title}}</h3>
        <p class="governance-meta">{{person(current.ownerId)}} · {{steps.find(s=>s.id===current?.stageId)?.title || current.stageId || '项目整体'}}<template v-if="current.dueOn"> · 计划 {{current.dueOn}}</template></p>
        <p v-if="current.description" class="governance-text">{{current.description}}</p>
      </template>
      <template v-if="current">
        <label v-if="editable">办理状态<ElSelect v-model="draft.status" aria-label="办理状态" :disabled="locked || choices.length===1">
          <ElOption v-for="s in choices" :key="s" :value="s" :label="governanceStatus(s)"/>
        </ElSelect></label>
        <p v-else>当前状态 · {{governanceStatus(current.status)}}</p>
        <label v-if="editable">办理说明{{changedState?' · 必填':''}}
          <ElInput v-model="draft.note" type="textarea" :rows="2" aria-label="办理说明" placeholder="记录处理情况、依据或下一步安排" :disabled="locked"/>
        </label>
      </template>
      <details v-if="editable || draft.materialIds.length" :open="extras" @toggle="extras=($event.target as HTMLDetailsElement).open">
        <summary @click="event=>{if(materialBusy) event.preventDefault()}">{{canManage?'说明与材料':'关联材料'}}<span v-if="draft.materialIds.length">（{{draft.materialIds.length}}）</span></summary>
        <div v-if="extras" class="governance-details">
          <label v-if="canManage">事项说明<ElInput v-model="draft.description" type="textarea" :rows="3" aria-label="事项说明" :disabled="locked"/></label>
          <GovernanceMaterials v-model="draft.materialIds" :project-id="projectId" :editable="editable" :disabled="busy || conflict" :upload-on-open="uploadOnOpen"
            @busy="setMaterialBusy" @archived="emit('archived')"/>
        </div>
      </details>
      <section v-if="notes.length" class="governance-history" aria-label="办理履历">
        <h3>办理履历</h3>
        <ol><li v-for="event in notes" :key="event.version">
          <strong>{{governanceStatus(event.status)}}</strong> <span>{{person(event.actorId)}} · {{date(event.at)}}</span>
          <p v-if="event.note">{{event.note}}</p>
        </li></ol>
      </section>
    </form>
    <template #footer>
      <ElButton :disabled="busy || materialBusy" @click="close">关闭</ElButton>
      <ElButton v-if="editable" type="primary" :loading="busy" :disabled="locked || !draft.title.trim() || !draft.ownerId || changedState && !draft.note?.trim()" @click="emit('submit')">{{current?'保存办理记录':'创建'+governanceKinds[draft.kind]}}</ElButton>
    </template>
  </AdminDialog>
</template>
<style scoped>
.governance-form,.governance-details,.governance-form label {display:grid;gap:6px;min-width:0}
.governance-form {gap:14px;overflow-wrap:anywhere;color:var(--el-text-color-regular)}
.governance-fields {display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}
.governance-form input[type=date] {min-width:0;box-sizing:border-box;width:100%;height:32px;padding:0 10px;border:1px solid var(--el-border-color);border-radius:4px;font:inherit;color:inherit;background:var(--el-fill-color-blank)}
.governance-form h3,.governance-form p {margin:0}
.governance-meta,.governance-history span {color:var(--el-text-color-secondary);font-size:13px}
.governance-details {gap:12px;margin-top:12px}
.governance-form details {border-top:1px solid var(--el-border-color-lighter);padding-top:11px}
.governance-form summary {cursor:pointer;color:var(--el-color-primary)}
.governance-history h3 {font-size:15px}
.governance-history ol {list-style:none;padding-left:11px;margin:12px 0 0 5px;border-left:1px solid var(--el-border-color)}
.governance-history li {position:relative;padding-bottom:12px}
.governance-history li::before {content:'';position:absolute;width:7px;height:7px;left:-15px;top:7px;background:var(--el-color-primary);border-radius:50%}
.governance-history p,.governance-text {white-space:pre-wrap}
:global(.governance-dialog.el-dialog) {display:flex;flex-direction:column;max-height:calc(100dvh - 28px);overflow:hidden}
:global(.governance-dialog>.el-dialog__body) {min-height:0;overflow:auto}
:global(.governance-dialog>.el-dialog__footer) {flex:none}
@media(max-width:470px) { .governance-fields {grid-template-columns:1fr} }
</style>
