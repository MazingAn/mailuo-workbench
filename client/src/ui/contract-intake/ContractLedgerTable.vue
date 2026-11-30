<script setup lang="ts">
import { ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus'
import { CircleCheck, Clock3, Ellipsis, FileText, ListChecks, MessageSquare, Trash2 } from 'lucide-vue-next'
import type { IntakeContractItem } from '../../api/contract-intake'
import { displayContractNumber, fulfillmentLabels } from '../../application/contract-intake'

defineProps<{ rows: IntakeContractItem[]; canDraft: boolean; deleting?: string }>()
const emit = defineEmits<{
  detail: [id: string]
  chat: [id: string]
  status: [id: string]
  followUp: [id: string]
  remove: [id: string]
}>()

const materialLabels: Record<string, string> = {
  DRAFT: '草稿', PENDING: '审核中', APPROVED: '已发布', RETURNED: '已退回', RESTRICTED: '按权限查看',
}
</script>

<template>
  <table class="contract-ledger-table" aria-label="已登记合同">
    <thead><tr>
      <th scope="col">合同名称</th>
      <th scope="col" class="ledger-number-column">合同编号</th>
      <th scope="col" class="ledger-date-column">签署日期</th>
      <th scope="col" class="ledger-status-column">履约状态</th>
      <th scope="col" class="ledger-material-column">材料状态</th>
      <th scope="col" class="ledger-actions-column">操作</th>
    </tr></thead>
    <tbody><tr v-for="row in rows" :key="row.id">
      <td class="ledger-identity">
        <div class="ledger-object"><FileText aria-hidden="true" /><button v-if="row.canViewDraft" type="button" class="ledger-title"
          :aria-label="'查看合同详情：' + row.title" @click="emit('detail', row.id)">{{ row.title }}</button>
        <strong v-else class="ledger-title">{{ row.title }}</strong></div>
      </td>
      <td class="ledger-id-cell"><span class="ledger-field-label">合同编号</span>{{ displayContractNumber(row.number) || '—' }}</td>
      <td><span class="ledger-field-label">签署日期</span><time :datetime="row.signedOn || undefined">{{ row.signedOn || '—' }}</time></td>
      <td>
        <span class="ledger-field-label">履约状态</span>
        <component :is="row.canMaintainFulfillment ? 'button' : 'span'"
          :type="row.canMaintainFulfillment ? 'button' : undefined" class="ledger-status" :data-state="row.fulfillmentStatus"
          :aria-label="row.canMaintainFulfillment ? '查看履约状态：' + row.title : undefined"
          @click="row.canMaintainFulfillment && emit('status', row.id)">
          <CircleCheck v-if="row.fulfillmentStatus === 'COMPLETED' || row.fulfillmentStatus === 'IN_PROGRESS'" aria-hidden="true" />
          <Clock3 v-else aria-hidden="true" />{{ fulfillmentLabels[row.fulfillmentStatus || 'UNRECORDED'] }}
        </component>
      </td>
      <td><span class="ledger-field-label">材料状态</span><span class="ledger-status" :data-state="row.status">{{ materialLabels[row.status] || row.status }}</span></td>
      <td class="ledger-actions-cell"><div class="ledger-row-actions">
        <button v-if="row.canViewDraft" type="button" class="ledger-detail-action" @click="emit('detail', row.id)">合同详情</button>
        <button v-if="row.canMaintainFulfillment || row.canFinance || (row.canViewDraft && canDraft)"
          type="button" class="ledger-chat-action" @click="emit('chat', row.id)"><MessageSquare aria-hidden="true"/>打开合同对话</button>
        <ElDropdown v-if="(row.canViewDraft && row.canMaintainFulfillment) || row.canFinance || row.canDelete" trigger="click">
          <button type="button" class="ledger-more-action" :aria-label="'更多合同操作：' + row.title"><Ellipsis aria-hidden="true" /></button>
          <template #dropdown><ElDropdownMenu>
            <ElDropdownItem v-if="(row.canViewDraft && row.canMaintainFulfillment) || row.canFinance" :icon="ListChecks" @click="emit('followUp', row.id)">履约跟进</ElDropdownItem>
            <ElDropdownItem v-if="row.canDelete" :icon="Trash2" :disabled="deleting === row.id" @click="emit('remove', row.id)">删除合同</ElDropdownItem>
          </ElDropdownMenu></template>
        </ElDropdown>
      </div></td>
    </tr></tbody>
  </table>
</template>
