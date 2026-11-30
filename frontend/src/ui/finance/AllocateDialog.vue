<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElInput } from 'element-plus'
import { Check, Info, Search } from 'lucide-vue-next'
import type { Flow, FlowView, InvoiceBalance } from '../../api/finance'
import { errorMessage } from '../../api/workstation'
import { billLabel, cents, decimalAmount, financeActions, flowLabels, isRefund } from '../../application/finance'
import { invoiceAmount } from '../../application/invoices'
import AdminDrawer from '../primitives/AdminDrawer.vue'

const props = defineProps<{ flow: Flow; target?: InvoiceBalance }>()
const emit = defineEmits<{ close: []; saved: [view: FlowView, allocationId: string] }>()
const query = ref(props.target?.invoiceNumber ?? ''), offset = ref(0), hasMore = ref(false)
const rows = shallowRef<InvoiceBalance[]>([]), selected = shallowRef<InvoiceBalance>()
const amount = ref(''), error = ref(''), reading = ref(false), saving = ref(false)
let generation = 0, requestId = crypto.randomUUID()
const maximum = computed(() => {
  if (!selected.value) return ''
  return (cents(selected.value.remainingAmount) ?? 0n) < (cents(props.flow.remainingAmount) ?? 0n)
    ? selected.value.remainingAmount : props.flow.remainingAmount
})
const invalidAmount = computed(() => {
  if (!amount.value) return ''
  const value = cents(amount.value)
  if (value === null || value <= 0n) return '请输入正数，最多两位小数'
  if (value > (cents(maximum.value) ?? 0n)) return `本次核销 ${invoiceAmount(amount.value)} 超过可用金额 ${invoiceAmount(maximum.value)} ${props.flow.currency}`
  return ''
})
const projected = computed(() => {
  const invoice = selected.value, posted = cents(amount.value)
  if (!invoice || posted === null || invalidAmount.value) return null
  return {
    flow: decimalAmount((cents(props.flow.remainingAmount) ?? 0n) - posted),
    invoice: decimalAmount((cents(invoice.remainingAmount) ?? 0n) - posted),
  }
})
function select(row: InvoiceBalance) {
  selected.value = row; amount.value = ''
}
async function load(page = 0) {
  const current = ++generation
  offset.value = page; reading.value = true; rows.value = []; selected.value = undefined
  amount.value = ''; error.value = ''; hasMore.value = false
  try {
    const result = await financeActions.invoices(props.flow.organizationId, page, query.value.trim(), props.flow.id)
    if (current !== generation) return
    rows.value = result.items; hasMore.value = result.hasMore
    const target = props.target && result.items.find(item => item.id === props.target?.id)
    if (target) select(target)
  } catch (failure) { if (current === generation) error.value = errorMessage(failure) }
  finally { if (current === generation) reading.value = false }
}
watch([() => props.flow.id, () => props.target?.id], () => void load(), {immediate:true})
watch([() => selected.value?.id,amount], () => { requestId = crypto.randomUUID() }, {flush:'sync'})
onBeforeUnmount(() => generation++)
async function allocate() {
  if (!selected.value || !amount.value || invalidAmount.value || saving.value) return
  saving.value = true; error.value = ''
  try { emit('saved',await financeActions.allocate(props.flow.id, requestId, selected.value.id, amount.value), requestId) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>
<template>
  <AdminDrawer :model-value="true" title="核销发票" class="allocation-drawer" modal-class="allocation-scrim" size="min(100vw, max(720px, 68vw), 1240px)" :show-close="!saving"
    :close-on-click-modal="false" :close-on-press-escape="!saving" @update:model-value="!$event && !saving && emit('close')">
    <div class="finance-allocation">
      <section class="allocation-main" aria-labelledby="allocation-choice">
      <h3 id="allocation-choice">选择发票</h3>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <div class="finance-search"><ElInput v-model="query" aria-label="发票号码" placeholder="搜索发票号码" :prefix-icon="Search" clearable
        :disabled="saving" @clear="load()" @keyup.enter="load()" /><ElButton :disabled="saving" @click="load()">查找</ElButton></div>
      <div v-if="reading" class="finance-empty" role="status">正在读取可核销发票…</div>
      <template v-else-if="rows.length">
        <div class="finance-candidates" role="radiogroup" aria-label="选择核销发票">
          <label v-for="row in rows" :key="row.id" :class="{'is-selected':selected?.id===row.id}">
            <input type="radio" name="allocation-invoice" :aria-label="row.invoiceNumber" :checked="selected?.id===row.id" :disabled="saving" @change="select(row)" />
            <span><b>{{row.invoiceNumber}}</b><small>{{row.issuedOn}} · {{billLabel(row)}}</small><small v-if="row.credit">红字票面 {{invoiceAmount(row.grossAmount)}} {{row.currency}}</small></span>
            <span class="finance-right"><small>可用金额</small><b>{{invoiceAmount(row.remainingAmount)}} {{row.currency}}</b></span>
          </label>
        </div>
      </template>
      <p v-else-if="!error" class="finance-empty">没有匹配的发票。请核对该部门下已登记{{isRefund(flow.direction)?(flow.direction==='CUSTOMER_REFUND'?'销售红字票':'采购红字票'):'普通票'}}的交易对方、币种及余额。</p>
      <div v-if="offset || hasMore" class="finance-pagination"><span>第 {{Math.floor(offset/20)+1}} 页</span><div>
        <ElButton :disabled="saving || !offset" @click="load(offset-20)">上一页</ElButton>
        <ElButton :disabled="saving || !hasMore" @click="load(offset+20)">下一页</ElButton></div></div>
      <form v-if="selected" id="allocate-form" @submit.prevent="allocate">
        <div class="allocation-available"><span>可用金额 <Info aria-hidden="true"><title>取流水与发票余额的较小值</title></Info></span>
          <div><strong>{{invoiceAmount(maximum)}}</strong><span>{{flow.currency}}</span>
            <small><Check aria-hidden="true" />可核销</small></div></div>
        <label for="allocate-amount">本次核销 <em aria-hidden="true">*</em></label>
        <ElInput id="allocate-amount" v-model="amount" aria-label="本次核销金额" :aria-invalid="!!invalidAmount"
          :aria-describedby="invalidAmount?'allocate-error':undefined" :class="{'is-invalid':invalidAmount}" placeholder="0.00" inputmode="decimal" maxlength="17" :disabled="saving">
          <template #append>{{flow.currency}}</template></ElInput>
        <p v-if="invalidAmount" id="allocate-error" role="alert">{{invalidAmount}}</p>
        <ElButton class="fill-maximum" link type="primary" :disabled="saving" @click="amount=maximum">填入可核销全额</ElButton>
      </form>
      </section>
      <aside class="allocation-summary" aria-label="核销单据对照">
        <h3>本笔流水</h3>
        <dl><div><dt>交易对方</dt><dd>{{flow.counterparty}}</dd></div>
          <div><dt>流水号</dt><dd>{{flow.reference}}</dd></div>
          <div><dt>记账日期</dt><dd>{{flow.bookedOn}}</dd></div>
          <div><dt>收付方向</dt><dd>{{flowLabels[flow.direction]}}</dd></div>
          <div><dt>流水可核销</dt><dd>{{invoiceAmount(flow.remainingAmount)}} {{flow.currency}}</dd></div>
          <div v-if="flow.notes"><dt>流水备注</dt><dd>{{flow.notes}}</dd></div></dl>
        <section v-if="projected" class="projected-balances" aria-label="确认后预计余额" aria-live="polite">
          <h3>确认后预计余额</h3><dl><div><dt>本笔流水</dt><dd>{{invoiceAmount(projected.flow)}} {{flow.currency}}</dd></div>
            <div><dt>所选发票</dt><dd>{{invoiceAmount(projected.invoice)}} {{flow.currency}}</dd></div></dl>
        </section>
      </aside>
    </div>
    <template #footer><div class="finance-dialog-actions"><ElButton :disabled="saving" @click="emit('close')">取消</ElButton>
      <ElButton native-type="submit" form="allocate-form" type="primary" aria-label="确认核销" :disabled="!projected || saving" :loading="saving">
        {{saving?'提交中…':'确认核销'}}<span v-if="projected && !saving">&nbsp; {{invoiceAmount(amount)}} {{flow.currency}}</span>
      </ElButton></div></template>
  </AdminDrawer>
</template>
