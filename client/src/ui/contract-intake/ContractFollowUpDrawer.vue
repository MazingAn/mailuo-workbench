<script setup lang="ts">
import AdminDrawer from '../primitives/AdminDrawer.vue'
import { computed, onMounted, ref } from 'vue'
import {useRoute,useRouter} from 'vue-router'
import { ArrowRight, Calendar, Check, EditPen, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElDatePicker, ElForm, ElFormItem, ElIcon, ElInput, ElTag } from 'element-plus'
import type { FollowUpNode, FollowUpPlan } from '../../api/contract-follow-up'
import { errorMessage } from '../../api/workstation'
import { loadFollowUp, loadTaskFollowUp, updateFollowUpDate } from '../../application/contract-follow-up'
import { dependsOnAcceptance, isAcceptanceNode, manualActualEvidencePrefix } from '../../application/contract-intake'
import ContractActualDialog from './ContractActualDialog.vue'
import ContractFulfillmentDialog from './ContractFulfillmentDialog.vue'
import ContractVerificationList from './ContractVerificationList.vue'

const props = defineProps<{ contractId?: string; taskId?: string }>()
const emit = defineEmits<{ close: []; changed: [] }>()
const plan = ref<FollowUpPlan>()
const error = ref('')
const busy = ref(false)
const editingPlan = ref<FollowUpNode>()
const editingActual = ref<FollowUpNode>()
const editingStatus = ref(false)
const router=useRouter(),route=useRoute(),navigating=ref(false)
async function openConversation(){
  if(!plan.value||busy.value||navigating.value)return
  if(route.name==='contract-follow-up-chat'&&route.params.contractId===plan.value.contractId){emit('close');return}
  navigating.value=true
  try{const failure=await router.push({name:'contract-follow-up-chat',params:{contractId:plan.value.contractId}});if(!failure)emit('close')}
  catch(failure){error.value=errorMessage(failure)}finally{navigating.value=false}
}
const date = ref<string | null>(null)
const evidence = ref('')
const labels: Record<FollowUpNode['state'], string> = {
  UPCOMING: '待到期', DUE: '今日到期', OVERDUE: '已超期', DATE_NEEDED: '待核对',
  RECORDED: '已记录', LATE: '实际晚于计划', EVIDENCE_NEEDED: '待补凭证',
  CLOSED: '已确认', STOPPED: '已停止跟进',
}
const kinds: Record<FollowUpNode['kind'], string> = {
  PAYMENT: '财务款项', DELIVERY: '交付与验收', STATUS: '履约状态', CLOSURE: '履约结论',
}
const sorted = computed(() => {
  const order: FollowUpNode['state'][] = ['DATE_NEEDED', 'OVERDUE', 'DUE', 'EVIDENCE_NEEDED', 'LATE', 'UPCOMING', 'RECORDED', 'CLOSED', 'STOPPED']
  return [...(plan.value?.nodes ?? [])].sort((a, b) =>
    Number(b.taskId === props.taskId) - Number(a.taskId === props.taskId) || order.indexOf(a.state) - order.indexOf(b.state))
})
const pending = computed(() => {
  const eligible = (plan.value?.nodes ?? []).filter(node => node.canEditActual && node.state !== 'STOPPED'
    && (node.kind === 'DELIVERY' || node.kind === 'PAYMENT')
    && (!node.actualOn || !node.actualSource?.trim() || node.actualSource === '经办人确认'))
  const reference = plan.value?.referenceOn
  const due = eligible.filter(node => {
    const deadline = node.expectedOn || node.plannedOn
    return node.state !== 'EVIDENCE_NEEDED' && (reference && deadline
      ? deadline <= reference : node.state === 'DUE' || node.state === 'OVERDUE')
  }).sort((left, right) => (left.expectedOn || left.plannedOn || '').localeCompare(right.expectedOn || right.plannedOn || ''))
  const evidenceNeeded = eligible.filter(node => node.state === 'EVIDENCE_NEEDED')
  const depends = eligible.some(node => !node.plannedOn && !node.actualOn && dependsOnAcceptance(node.dueRule))
  const acceptance = depends ? eligible.filter(node => !node.actualOn && !node.plannedOn && node.state === 'DATE_NEEDED'
    && node.kind === 'DELIVERY' && isAcceptanceNode(node.label)) : []
  return [
    { label: '到期待核实', rows: due.map(node => ({ id: node.id, label: node.label,
      detail: node.expectedOn ? `预计 ${node.expectedOn}` : `截止 ${node.plannedOn}` })) },
    { label: '影响后续日期', rows: acceptance.map(node => ({ id: node.id, label: node.label,
      detail: '补录实际验收日后可计算相关款项和质保期限' })) },
    { label: '待补履约凭证', rows: evidenceNeeded.map(node => ({ id: node.id, label: node.label,
      detail: node.plannedOn ? `约定 ${node.plannedOn}` : '补录实际日期和依据' })) },
  ].filter(group => group.rows.length)
})
function tag(state: FollowUpNode['state']) {
  if (state === 'OVERDUE' || state === 'LATE') return 'danger'
  if (state === 'DATE_NEEDED' || state === 'DUE' || state === 'EVIDENCE_NEEDED') return 'warning'
  if (state === 'CLOSED' || state === 'RECORDED') return 'success'
  return 'info'
}
function days(node: FollowUpNode) {
  if (!node.actualOn || !node.plannedOn) return ''
  const delta = Math.round((Date.parse(node.actualOn) - Date.parse(node.plannedOn)) / 86400000)
  return delta === 0 ? '按期完成' : (delta < 0 ? '提前 ' : '晚于计划 ') + Math.abs(delta) + ' 天'
}
function canPlan(node: FollowUpNode) {
  return plan.value?.canEditPlans && ['DATE_NEEDED', 'OVERDUE', 'DUE', 'UPCOMING'].includes(node.state)
}
async function load() {
  busy.value = true
  error.value = ''
  try {
    plan.value = props.taskId ? await loadTaskFollowUp(props.taskId) : await loadFollowUp(props.contractId ?? '')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(load)

function editPlan(node: FollowUpNode) {
  editingPlan.value = node
  editingActual.value = undefined
  date.value = node.plannedOn
  evidence.value = ''
  error.value = ''
}
function editActual(id: string) {
  const node = plan.value?.nodes.find(item => item.id === id)
  if (!node?.canEditActual || node.state === 'STOPPED' || busy.value) return
  editingPlan.value = undefined
  editingActual.value = node
  error.value = ''
}
function initialActualEvidence(node: FollowUpNode) {
  const text = node.actualSource
  if (!text || text === '经办人确认') return ''
  return text.startsWith(manualActualEvidencePrefix) ? text.slice(manualActualEvidencePrefix.length) : text
}
async function saveDate(node: FollowUpNode, planned: boolean, dateValue: string, proof: string) {
  if (!plan.value || busy.value) return
  busy.value = true
  error.value = ''
  try {
    plan.value = await updateFollowUpDate(plan.value.contractId, node.id, planned, dateValue, proof)
    editingPlan.value = undefined
    editingActual.value = undefined
    emit('changed')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}

function savePlan() {
  if (editingPlan.value && date.value && evidence.value.trim())
    void saveDate(editingPlan.value, true, date.value, evidence.value.trim())
}

function saveActual(actualOn: string, basis: string) {
  if (editingActual.value) void saveDate(editingActual.value, false, actualOn, basis)
}
</script>

<template>
  <AdminDrawer :model-value="true" class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" title="合同履约跟进"
    size="min(660px, 95vw)" append-to-body @update:model-value="!$event && emit('close')">
    <section class="follow-up" aria-label="合同履约节点">
      <header v-if="plan" class="follow-up-heading">
        <div><h3>{{ plan.title }}</h3><small>{{ plan.number }}</small></div>
        <div>
          <ElButton size="small" type="primary" :loading="navigating" :disabled="busy" @click="openConversation">进入完整对话</ElButton>
          <ElButton size="small" :icon="RefreshRight" :loading="busy" @click="load">刷新</ElButton>
        </div>
      </header>
      <ElAlert v-if="error && !editingPlan && !editingActual" type="error" :title="error" :closable="false" show-icon />
      <p v-if="busy && !plan" role="status">正在读取履约节点…</p>
      <p v-else-if="plan && !sorted.length" class="follow-up-muted">这份合同暂未登记履约节点。</p>
      <ContractVerificationList :groups="pending" :disabled="busy" @edit="editActual" />
      <article v-for="node in sorted" :key="node.id" class="follow-up-node" :class="{ 'follow-up-current': taskId && node.taskId === taskId }">
        <div class="follow-up-heading">
          <div><small>{{ kinds[node.kind] }}</small><h4>{{ node.label }}</h4></div>
          <ElTag :type="tag(node.state)" size="small" effect="light">{{ labels[node.state] }}</ElTag>
        </div>
        <div v-if="node.kind === 'PAYMENT' || node.kind === 'DELIVERY'" class="follow-up-dates">
          <span v-if="node.deadlineChange" class="follow-up-deadline">
            <span>原约定 <strong>{{ node.deadlineChange.originalOn || '按条款待定' }}</strong></span>
            <ElIcon aria-hidden="true"><ArrowRight /></ElIcon>
            <span class="follow-up-recalculated">重算后 <strong>{{ node.deadlineChange.recalculatedOn }}</strong></span>
          </span>
          <span v-else>约定 <strong>{{ (node.agreedOn === undefined ? node.plannedOn : node.agreedOn) || '待核对' }}</strong></span>
          <span v-if="node.agreedOn !== undefined && node.plannedOn && node.plannedOn !== node.agreedOn">
            跟进计划 <strong>{{ node.plannedOn }}</strong>
          </span>
          <span v-if="node.expectedOn">预计 <strong>{{ node.expectedOn }}</strong></span>
          <span>实际 <strong>{{ node.actualOn || '待补填' }}</strong></span>
          <span v-if="days(node)">{{ days(node) }}</span>
        </div>
        <p v-else-if="node.actualOn" class="follow-up-muted">确认日期 {{ node.actualOn }}</p>
        <details v-if="node.deadlineChange || node.dueRule || node.source || node.actualSource" class="follow-up-basis">
          <summary>{{ node.deadlineChange ? '查看重算依据' : '查看日期依据' }}</summary>
          <dl>
            <dt v-if="node.dueRule">合同条款</dt><dd v-if="node.dueRule">{{ node.dueRule }}</dd>
            <dt v-if="node.deadlineChange?.clauseSource">条款出处</dt><dd v-if="node.deadlineChange?.clauseSource">{{ node.deadlineChange.clauseSource }}</dd>
            <dt v-if="node.deadlineChange">实际验收日</dt><dd v-if="node.deadlineChange">{{ node.deadlineChange.acceptanceOn }}</dd>
            <dt v-if="node.deadlineChange?.acceptanceEvidence">验收依据</dt><dd v-if="node.deadlineChange?.acceptanceEvidence">{{ node.deadlineChange.acceptanceEvidence }}</dd>
            <dt v-if="node.source && node.source !== node.deadlineChange?.clauseSource">计划依据</dt>
            <dd v-if="node.source && node.source !== node.deadlineChange?.clauseSource">{{ node.source }}</dd>
            <dt v-if="node.actualSource">确认依据</dt><dd v-if="node.actualSource">{{ node.actualSource }}</dd>
          </dl>
        </details>
        <p v-if="node.assigneeStatus && !node.taskId" class="follow-up-muted">待匹配有权限的经办岗位</p>
        <p v-else-if="node.taskId" class="follow-up-muted">已进入待办</p>
        <div v-if="node.kind === 'STATUS' && plan?.canEditPlans">
          <ElButton size="small" text :icon="EditPen" @click="editingStatus = true">确认履约状态</ElButton>
        </div>
        <div v-if="node.kind === 'PAYMENT' || node.kind === 'DELIVERY'" class="follow-up-actions">
          <ElButton v-if="canPlan(node)" text size="small" :icon="Calendar" :disabled="busy" @click="editPlan(node)">
            {{ node.plannedOn ? '核对计划日期' : '补填计划日期' }}
          </ElButton>
          <ElButton v-if="node.canEditActual && node.state !== 'STOPPED'" text size="small" :icon="EditPen" :disabled="busy" @click="editActual(node.id)">
            {{ node.actualOn ? '更新实际日期' : '补填实际日期' }}
          </ElButton>
        </div>
        <ElForm v-if="editingPlan?.id === node.id" label-position="top" class="follow-up-form" @submit.prevent="savePlan">
          <ElFormItem label="已确认的计划日期" required>
            <ElDatePicker v-model="date" value-format="YYYY-MM-DD" placeholder="选择日期" />
          </ElFormItem>
          <ElFormItem label="核对依据" required>
            <ElInput v-model="evidence" type="textarea" :rows="2" :maxlength="240" placeholder="填写合同条款或确认依据" />
          </ElFormItem>
          <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
          <div class="follow-up-actions">
            <ElButton text :disabled="busy" @click="editingPlan = undefined">取消</ElButton>
            <ElButton type="primary" native-type="submit" :icon="Check" :disabled="!date || !evidence.trim()" :loading="busy">保存核对结果</ElButton>
          </div>
        </ElForm>
      </article>
    </section>
  </AdminDrawer>
  <ContractActualDialog v-if="editingActual" :label="editingActual.label" :initial-date="editingActual.actualOn"
    :initial-evidence="initialActualEvidence(editingActual)" :limit="500" :busy="busy" :error="error"
    @close="editingActual = undefined" @save="saveActual" />
  <ContractFulfillmentDialog v-if="editingStatus && plan"
    :contract="{ id: plan.contractId, number: plan.number, title: plan.title }"
    @close="editingStatus = false" @saved="editingStatus = false; load(); emit('changed')" />
</template>

<style scoped>
.follow-up { display: grid; gap: var(--space-3); }
.follow-up-heading, .follow-up-dates, .follow-up-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 14px; }
.follow-up-heading { justify-content: space-between; }
.follow-up-heading h3, .follow-up-heading h4, .follow-up-muted { margin: 0; }
.follow-up-muted, .follow-up-heading small { color: var(--el-text-color-secondary); font-size: 12px; }
.follow-up-node { display: grid; gap: 7px; padding: var(--space-3); border: 1px solid var(--el-border-color-light); border-radius: var(--el-border-radius-base); }
.follow-up-current { border-color: var(--el-color-primary-light-4); }
.follow-up-form { border-top: 1px solid var(--el-border-color-light); padding-top: 9px; }
.follow-up-deadline { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 7px; }
.follow-up-recalculated { color: var(--el-color-primary); }
.follow-up-basis { font-size: 12px; color: var(--el-text-color-secondary); }
.follow-up-basis summary { width: fit-content; cursor: pointer; color: var(--el-color-primary); }
.follow-up-basis dl { display: grid; grid-template-columns: max-content 1fr; gap: 5px var(--space-3); margin: 7px 0 0;
  padding: 9px; border-radius: var(--el-border-radius-base); background: var(--el-fill-color-light); }
.follow-up-basis dd { margin: 0; overflow-wrap: anywhere; white-space: pre-wrap; color: var(--el-text-color-regular); }
</style>
