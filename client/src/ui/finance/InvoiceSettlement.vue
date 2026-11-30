<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { ElButton } from 'element-plus'
import type { BalanceView } from '../../api/finance'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { billLabel, cents, directionForInvoice, financeActions, flowLabels, settlementLabel } from '../../application/finance'
import { invoiceAmount } from '../../application/invoices'
import AllocationHistory from './AllocationHistory.vue'
import './finance.css'

const props = defineProps<{ invoiceId: string; organizationId: string; fromLedger?: boolean; canOpenInvoice?: boolean }>()
const emit = defineEmits<{ reversed: [] }>()
const view = shallowRef<BalanceView>(), error = ref(''), loading = ref(false), notice = ref('')
let generation = 0
async function load() {
  const current = ++generation
  view.value = undefined; error.value = ''; loading.value = true
  try {
    const result = await financeActions.balance(props.invoiceId)
    if (current === generation) view.value = result
  } catch (failure) {
    if (current === generation && !(failure instanceof WorkstationError && [403,404].includes(failure.status) && !props.fromLedger))
      error.value = errorMessage(failure)
  } finally { if (current === generation) loading.value = false }
}
watch(() => props.invoiceId, () => { notice.value = ''; void load() }, {immediate:true})
async function reversed() {
  notice.value = '原回执已冲正，可按恢复的余额重新核销。'
  await load()
  emit('reversed')
}
onBeforeUnmount(() => generation++)
</script>
<template>
  <section v-if="view || error || loading" class="finance-invoice-summary" aria-label="发票核销进度">
    <p v-if="loading" class="finance-muted" role="status">正在读取发票核销进度…</p>
    <p v-else-if="error" role="alert">{{error}} <ElButton link @click="load">重试</ElButton></p>
    <template v-else-if="view">
      <header class="finance-heading"><div><small v-if="fromLedger">发票号码</small><h3>{{fromLedger?view.invoice.invoiceNumber:'发票核销进度'}}</h3></div>
        <span class="finance-status">{{settlementLabel(view.invoice.allocatedAmount,view.invoice.remainingAmount)}}</span></header>
      <div class="finance-metrics"><div><small>票面金额 · {{view.invoice.currency}}</small><b>{{invoiceAmount(view.invoice.grossAmount)}}</b></div>
        <div><small>已核销</small><b>{{invoiceAmount(view.invoice.allocatedAmount)}}</b></div>
        <div><small>待核销</small><b>{{invoiceAmount(view.invoice.remainingAmount)}}</b></div></div>
      <p v-if="fromLedger || view.invoice.credit" class="finance-muted">{{billLabel(view.invoice)}} · {{view.invoice.counterparty}} · {{view.invoice.issuedOn}}<template v-if="view.invoice.credit"> · {{flowLabels[directionForInvoice(view.invoice)]}}</template></p>
      <div class="finance-links">
        <RouterLink v-if="(cents(view.invoice.remainingAmount)??0n)>0n" class="finance-action-link"
          :to="{name:'finance-funds',query:{org:organizationId,invoice:invoiceId}}">选择流水核销</RouterLink>
        <RouterLink v-if="canOpenInvoice" :to="{name:'invoice-detail',params:{id:invoiceId}}">查看发票资料</RouterLink>
      </div>
      <p v-if="notice" role="status" class="finance-muted">{{notice}}</p>
      <AllocationHistory :items="view.allocations" side="invoice" :currency="view.invoice.currency" :organization-id="organizationId" @reversed="reversed" />
    </template>
  </section>
</template>
