<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { RouterLink } from 'vue-router'
import { ElButton } from 'element-plus'
import type { Allocation, FlowView } from '../../api/finance'
import { invoiceAmount } from '../../application/invoices'
import ReverseAllocationDialog from './ReverseAllocationDialog.vue'

const props = defineProps<{ items: Allocation[]; organizationId: string; currency: string; side: 'invoice' | 'flow' }>()
const emit = defineEmits<{ reversed: [result: FlowView] }>()
const selected = shallowRef<Allocation>(), list = ref<HTMLOListElement>()
// Allocation IDs belong to a flow. One invoice can contain receipts from many flows.
const receiptKey = (flowId: string, id: string) => flowId + '/' + id
const rowKey = (row: Allocation) => (row.kind ?? 'ALLOCATION') + '/' + receiptKey(row.flowId,row.id)
const reversals = computed(() => new Map(props.items
  .filter(row => row.kind === 'REVERSAL' && row.originalAllocationId)
  .map(row => [receiptKey(row.flowId,row.originalAllocationId!), row])))
function focusReceipt(key: string) {
  const row = Array.from(list.value?.children ?? []).find(item => (item as HTMLElement).dataset.receipt === key)
  if (row instanceof HTMLElement) { row.focus({preventScroll:true}); row.scrollIntoView({block:'nearest'}) }
}
function reversed(result: FlowView) { selected.value = undefined; emit('reversed',result) }
</script>
<template>
  <section class="finance-history" aria-label="核销回执"><h3>核销回执 <small>{{items.length}}</small></h3>
    <p v-if="!items.length" class="finance-muted">尚无核销回执。</p>
    <ol v-else ref="list"><li v-for="row in items" :key="rowKey(row)" :data-receipt="rowKey(row)" tabindex="-1">
      <div><small><b>{{row.kind==='REVERSAL'?'冲正回执':'核销回执'}}</b> · {{side==='invoice'?'银行流水号':'发票号码'}}</small>
        <RouterLink v-if="side==='invoice'" :to="{name:'finance-flow',params:{id:row.flowId}}">{{row.reference}}</RouterLink>
        <RouterLink v-else :to="{name:'finance-funds',query:{org:organizationId,tab:'invoices',bill:row.invoiceId}}">{{row.invoiceNumber}}</RouterLink>
        <small>回执号 {{row.id}}</small>
        <template v-if="row.kind==='REVERSAL'">
          <button v-if="row.originalAllocationId" class="finance-receipt-ref" @click="focusReceipt('ALLOCATION/'+receiptKey(row.flowId,row.originalAllocationId))">原回执号 {{row.originalAllocationId}}</button>
          <p class="finance-reason">冲正原因 · {{row.reason}}</p>
        </template>
        <button v-else-if="reversals.has(receiptKey(row.flowId,row.id))" class="finance-receipt-ref"
          @click="focusReceipt(rowKey(reversals.get(receiptKey(row.flowId,row.id))!))">已冲正 · {{reversals.get(receiptKey(row.flowId,row.id))?.id}}</button>
      </div>
      <div class="finance-right"><strong>{{row.kind==='REVERSAL'?'−':''}}{{invoiceAmount(row.amount)}} {{currency}}</strong>
        <small>{{new Date(row.createdAt).toLocaleString('zh-CN')}} · {{row.createdBy}}</small>
        <ElButton v-if="row.kind!=='REVERSAL' && !reversals.has(receiptKey(row.flowId,row.id))" link type="danger" @click="selected=row">冲正</ElButton></div>
    </li></ol>
    <ReverseAllocationDialog v-if="selected" :original="selected" :currency="currency" @close="selected=undefined" @reversed="reversed" />
  </section>
</template>
