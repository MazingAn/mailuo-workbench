<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElOption, ElSelect, ElTag } from 'element-plus'
import { FileText } from 'lucide-vue-next'
import type { FollowUpNode, FollowUpPlan } from '../../api/contract-follow-up'
import type { ProjectContractSummary, ProjectView } from '../../api/projects'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { displayContractNumber, fulfillmentLabels, fulfillmentTag, openContractOriginal } from '../../application/contract-intake'
import { loadFollowUp } from '../../application/contract-follow-up'
import { projectActions } from '../../application/projects'
import ContractDetailsDrawer from '../contract-intake/ContractDetailsDrawer.vue'
import { formatContractAmount } from '../contract-intake/contract-presentation'
import AdminDrawer from '../primitives/AdminDrawer.vue'

const props = defineProps<{ view: ProjectView; active: boolean; compact?: boolean }>()
const emit = defineEmits<{ updated: [view: ProjectView] }>()
const selected = ref(''), opened = ref(''), checking = ref(false), openingOriginal = ref(false)
const error = ref(''), planError = ref(''), plan = shallowRef<FollowUpPlan>()
const summaries = computed(() => props.view.contractSummaries ?? [])
const current = computed(() => summaries.value.find(item => item.id === selected.value) ?? summaries.value[0])
const link = computed(() => props.view.project.contracts.find(item => item.contractId === current.value?.id))
const details = computed(() => summaries.value.find(item => item.id === opened.value))
const withheld = ref(false)

function pickNode(kind: FollowUpNode['kind']) {
  const rank = { OVERDUE: 0, DUE: 1, EVIDENCE_NEEDED: 2, DATE_NEEDED: 3, UPCOMING: 4, LATE: 5, RECORDED: 5, CLOSED: 6, STOPPED: 7 }
  const nodes = plan.value?.nodes.filter(node => node.kind === kind && node.state !== 'STOPPED') ?? []
  return nodes.sort((a, b) => rank[a.state] - rank[b.state] || (a.actualOn && b.actualOn
    ? b.actualOn.localeCompare(a.actualOn) : (a.expectedOn || a.plannedOn || '').localeCompare(b.expectedOn || b.plannedOn || '')))[0]
}
const milestones = computed(() => [
  { label: '交付与验收', node: pickNode('DELIVERY') }, { label: '款项跟进', node: pickNode('PAYMENT') },
].filter(item => item.node))
function timing(node: FollowUpNode) {
  if (node.actualOn) return '实际 ' + node.actualOn
  if (node.plannedOn && node.agreedOn !== undefined && node.plannedOn !== node.agreedOn) return '跟进计划 ' + node.plannedOn
  if (node.expectedOn) return '预计 ' + node.expectedOn
  if (node.plannedOn) return (node.deadlineChange ? '按验收日重算 ' : '约定 ') + node.plannedOn
  return node.dueRule || '日期待核对'
}
watch([current, () => props.active], async ([item, active], _, onCleanup) => {
  let live = true
  onCleanup(() => { live = false })
  plan.value = undefined
  withheld.value = false
  error.value = ''; planError.value = ''
  if (!active || !item?.canFollowUp) return
  try {
    const result = await loadFollowUp(item.id)
    if (live && result.contractId === item.id) plan.value = result
  } catch (failure) {
    if (!live) return
    if (failure instanceof WorkstationError && [401, 403, 404].includes(failure.status)) {
      withheld.value = true
      opened.value = ''
      error.value = '合同读取权限或状态已变化，请刷新项目。'
    } else planError.value = errorMessage(failure)
  }
}, { immediate: true })
async function openDetails(item: ProjectContractSummary) {
  checking.value = true
  error.value = ''
  try {
    const projectId = props.view.project.id
    const fresh = await projectActions.get(projectId)
    if (props.view.project.id !== projectId || current.value?.id !== item.id) return
    emit('updated', fresh)
    if (fresh.contractSummaries.some(contract => contract.id === item.id)) opened.value = item.id
  } catch (failure) {
    withheld.value = true
    error.value = errorMessage(failure)
  } finally { checking.value = false }
}
async function original(item: ProjectContractSummary) {
  if (!item.filename) return
  openingOriginal.value = true
  try { await openContractOriginal(item.id, item.filename, item.revision) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { openingOriginal.value = false }
}
async function refresh() {
  try { emit('updated', await projectActions.get(props.view.project.id)) }
  catch (failure) { opened.value = ''; withheld.value = true; error.value = errorMessage(failure) }
}
</script>

<template>
  <section class="project-contract-summary" :class="{ 'compact': compact }" aria-label="已确认的合同摘要">
    <ElAlert v-if="error" type="error" :title="error" :closable="false" />

      <header class="project-contract-heading"><div><FileText :size="16" aria-hidden="true" /><h2>关联合同<span v-if="!withheld">（{{ summaries.length }}）</span></h2>
        <span v-if="link && !withheld">{{ link.role }}</span>
        <small v-if="current && link && !withheld && link.revision !== current.revision" class="project-contract-revision">合同已更新，关联待复核</small></div>
        <ElSelect v-if="!withheld && current && summaries.length > 1" :model-value="current.id" aria-label="切换已确认的合同" size="small" @update:model-value="selected = $event">
          <ElOption v-for="item in summaries" :key="item.id" :value="item.id" :label="item.title" /></ElSelect>
        <slot name="heading-actions" />
      </header>
      <template v-if="current && !withheld">
      <div class="project-contract-title"><strong>{{ current.title }}</strong>
        <span v-if="displayContractNumber(current.number)">{{ displayContractNumber(current.number) }}</span>
        <ElButton link type="primary" :loading="checking" @click="openDetails(current)">查看合同详情</ElButton>
      </div>
      <dl class="project-contract-facts">
        <div v-if="current.amount != null"><dt>合同金额</dt><dd class="project-contract-money">{{ formatContractAmount(current.amount) }} <small>{{ current.currency }}</small></dd></div>
        <div v-if="current.signedOn"><dt>签署日期</dt><dd>{{ current.signedOn }}</dd></div>
        <div><dt>履约状态</dt><dd><ElTag size="small" effect="light" :type="fulfillmentTag(current.fulfillmentStatus)">{{ fulfillmentLabels[current.fulfillmentStatus] }}</ElTag></dd></div>
      </dl>
      <p v-if="(!compact || !milestones.length) && (current.subject || current.deliveryCycle || current.technicalExcerpt)" class="project-contract-subject">{{ current.subject || current.deliveryCycle || current.technicalExcerpt }}</p>
      <dl v-if="milestones.length" class="project-contract-milestones">
        <div v-for="item in milestones" :key="item.label"><dt>{{ item.label }}</dt><dd><strong>{{ item.node!.label }}</strong><span>{{ timing(item.node!) }}</span></dd></div>
      </dl>
      <p v-if="planError" class="project-candidate-reasons" role="status">履约节点读取失败 · {{ planError }}</p>
      <slot v-if="link" name="management" :link="link" :contract="current" />
    </template>
    <p v-else-if="!error" class="project-candidate-reasons">尚无可查看的已确认合同</p>
    <ContractDetailsDrawer v-if="details?.canViewDraft" :contract-id="details.id" @close="opened = ''" @changed="refresh" />
    <AdminDrawer v-else-if="details" :model-value="true" title="合同详情" size="min(640px,96vw)" modal-class="admin-theme" @update:model-value="!$event && (opened = '')">
      <article class="project-readable-contract"><h2>{{ details.title }}</h2>
        <p v-if="displayContractNumber(details.number)">合同编号　{{ displayContractNumber(details.number) }}</p>
        <dl><template v-if="details.amount != null"><dt>合同金额</dt><dd>{{ formatContractAmount(details.amount) }} {{ details.currency }}</dd></template>
          <template v-if="details.amountSource"><dt>金额出处</dt><dd>{{ details.amountSource }}</dd></template>
          <template v-if="details.signedOn"><dt>签署日期</dt><dd>{{ details.signedOn }}</dd></template>
          <dt>履约状态</dt><dd>{{ fulfillmentLabels[details.fulfillmentStatus] }}</dd>
          <template v-if="details.technicalExcerpt"><dt>技术条款</dt><dd>{{ details.technicalExcerpt }}</dd></template>
          <template v-if="details.technicalSource"><dt>条款出处</dt><dd>{{ details.technicalSource }}</dd></template>
          <template v-for="node in plan?.nodes.filter(node => node.kind === 'PAYMENT' || node.kind === 'DELIVERY')" :key="node.id">
            <dt>{{ node.kind === 'PAYMENT' ? '款项跟进' : '交付与验收' }}</dt><dd>{{ node.label }} · {{ timing(node) }}</dd>
          </template>
        </dl>
        <ElButton v-if="details.filename" :loading="openingOriginal" @click="original(details)">打开合同原件</ElButton>
        <ElAlert v-if="error" type="error" :title="error" :closable="false" />
      </article>
    </AdminDrawer>
  </section>
</template>
<style scoped>
.project-contract-summary:not(.compact) .project-contract-heading { gap:8px; align-items:center; flex-wrap:wrap; padding-bottom:10px; border-bottom:1px solid var(--line); }
.project-contract-summary:not(.compact) .project-contract-heading > :last-child:not(:first-child) { margin-left:auto; }
.project-contract-heading h2 { font-size:16px; }
.project-contract-summary:not(.compact) .project-contract-title { align-items:baseline; }
.project-readable-contract :is(dl,dd) { min-width:0; overflow-wrap:anywhere; }
@media (max-width:520px) {
 .project-readable-contract dl { grid-template-columns:minmax(0,1fr); gap:4px; }
 .project-readable-contract dd { margin-bottom:9px; }
}
</style>
