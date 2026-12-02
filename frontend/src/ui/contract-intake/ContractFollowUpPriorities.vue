<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElButton } from 'element-plus'
import type { FollowUpNode, FollowUpPlan } from '../../api/contract-follow-up'
import { isAcceptanceNode } from '../../application/contract-intake'
import ContractVerificationList from './ContractVerificationList.vue'
import ContractAcceptanceArchive from '../projects/ContractAcceptanceArchive.vue'

const props = withDefaults(defineProps<{ plan: FollowUpPlan; disabled?: boolean; showArchive?: boolean }>(), { showArchive: true })
const emit = defineEmits<{ edit: [nodeId: string] }>()
const expanded = ref(false)
watch(() => props.plan.contractId, () => { expanded.value = false })

function priority(node: FollowUpNode, nodes: Map<string, FollowUpNode>) {
  const tracked = node.agreedOn !== undefined && node.plannedOn && node.plannedOn !== node.agreedOn
  const date = (tracked ? node.plannedOn : node.expectedOn || node.plannedOn) ?? ''
  const dateType = tracked ? '跟进计划' : node.expectedOn ? '预计' : node.deadlineChange ? '按实际验收日推算' : '约定'
  const days = date && props.plan.referenceOn ? Math.round((Date.parse(date) - Date.parse(props.plan.referenceOn)) / 86_400_000) : null
  const due = days !== null ? days <= 0 : ['OVERDUE', 'DUE'].includes(node.state)
  const deadline = tracked ? '跟进计划' : node.expectedOn || node.deadlineChange ? '预计期限' : '约定期限'
  let when = ''
  if (!node.actualOn && days !== null) {
    if (days < 0) when = tracked ? '跟进计划已到，已过 ' + -days + ' 天' : deadline + '已过 ' + -days + ' 天'
    else if (days === 0) when = deadline + '今日到期'
    else when = '距' + deadline + '还有 ' + days + ' 天'
  }
  const acceptance = node.kind === 'DELIVERY' && isAcceptanceNode(node.label)
  const missing = node.kind === 'PAYMENT' ? '实际收付日期' : acceptance ? '实际验收日期' : '实际日期'
  const timing = date ? [dateType, date].join(' ') : node.dueRule ? '按条款核对 · ' + node.dueRule : '期限待核对'
  let status = '缺' + missing
  if (node.actualOn) status = '实际 ' + node.actualOn + ' · 缺凭证'
  else if (node.state === 'EVIDENCE_NEEDED') status = '合同已完结 · 缺' + missing + '和凭证'
  else if (date && !due) status = missing + '待登记'
  const prerequisite = node.prerequisiteNodeId ? nodes.get(node.prerequisiteNodeId) : undefined
  const missingBasis = !node.actualOn && prerequisite && !prerequisite.actualOn && prerequisite.state !== 'STOPPED' ? prerequisite : undefined
  const editBasis = missingBasis?.canEditActual ? missingBasis : undefined
  const rank = node.actualOn ? 3 : due || node.state === 'EVIDENCE_NEEDED' ? 0 : missingBasis || !date ? 1 : 2
  const detail = [timing, when, missingBasis ? '计算依据待补：' + missingBasis.label + '的实际日期' : status].filter(Boolean).join(' · ')
  const editLabel = editBasis ? '补录' + editBasis.label + '日期' : node.kind === 'PAYMENT' ? '核对收付' : '补录' + node.label + '日期'
  return { id: node.id, label: node.label, detail, canEdit: node.canEditActual || !!editBasis,
    editId: editBasis?.id, editLabel, rank, date }
}

const groups = computed(() => {
  const unresolved = props.plan.nodes.filter(node => node.state !== 'STOPPED' && (!node.actualOn
    || !node.actualSource?.trim() || node.actualSource === '经办人确认'))
  const nodes = new Map(props.plan.nodes.map(node => [node.id, node]))
  const byKind = (kind: FollowUpNode['kind']) => unresolved.filter(node => node.kind === kind).map(node => priority(node, nodes))
    .sort((a, b) => a.rank - b.rank || a.date.localeCompare(b.date))
  const payments = byKind('PAYMENT')
  // 首笔款项已经列出缺失的基准和办理入口，交付栏从其他待办开始。
  const covered = payments[0]?.editId
  return [{ label: '款项跟进', rows: payments },
    { label: '交付与验收', rows: byKind('DELIVERY').filter(row => row.id !== covered) }].filter(group => group.rows.length)
})
const remaining = computed(() => groups.value.reduce((count, group) => count + group.rows.length - 1, 0))
const visibleGroups = computed(() => expanded.value ? groups.value
  : groups.value.map(group => ({ ...group, rows: group.rows.slice(0, 1) })))
</script>

<template>
  <section v-if="groups.length" class="follow-up-priorities" aria-label="履约待跟进">
    <ContractVerificationList :groups="visibleGroups" :disabled="disabled" @edit="id => emit('edit', id)">
      <template #heading>履约待跟进 <small v-if="plan.referenceOn">截至 {{ plan.referenceOn }}</small></template>
    </ContractVerificationList>
    <ElButton v-if="remaining" text size="small" :aria-expanded="expanded" @click="expanded = !expanded">
      {{ expanded ? '收起其余事项' : '展开其余 ' + remaining + ' 项' }}
    </ElButton>
  </section>
  <slot v-else name="empty" />
  <ContractAcceptanceArchive v-if="showArchive && plan.nodes.some(node =>
    node.kind === 'DELIVERY' && node.actualOn && isAcceptanceNode(node.label))" :contract-id="plan.contractId" />
</template>

<style scoped>
.follow-up-priorities { min-width: 0; }
.follow-up-priorities :deep(.contract-verification > h4) { font-size: 15px; line-height: 1.5; font-weight: 600; color: var(--text); }
.follow-up-priorities :deep(h4 small) { margin-inline-start: 5px; font-size: 12px; color: var(--muted); font-weight: 400; }
.follow-up-priorities :deep(.contract-verification-group h5) { font-size: 12px; line-height: 1.5; color: var(--muted); }
.follow-up-priorities :deep(.contract-verification-group li > div:first-child) { display: grid; min-width: 0; gap: 4px; }
.follow-up-priorities :deep(.contract-verification-group li strong) { font-size: 14px; line-height: 1.5; }
.follow-up-priorities :deep(.contract-verification-group li small) { font-size: 13px; line-height: 1.6; color: var(--muted); overflow-wrap: anywhere; }
.follow-up-priorities :deep(.contract-verification-actions .el-button) { min-height: 30px; max-width: 14em; height: auto; padding-block: 5px; white-space: normal; line-height: 1.4; }
@media (max-width: 520px) {
  .follow-up-priorities :deep(.contract-verification-group li) { align-items: flex-start; flex-wrap: wrap; }
}
</style>
