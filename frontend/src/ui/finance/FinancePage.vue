<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect } from 'element-plus'
import { Landmark, Search } from 'lucide-vue-next'
import type { FinanceOrganization, Flow, FlowView, InvoiceBalance } from '../../api/finance'
import { errorMessage } from '../../api/workstation'
import { billLabel, canReconcile, cents, directionForInvoice, financeActions, flowLabels, settlementLabel } from '../../application/finance'
import { canReadInvoices, invoiceAmount } from '../../application/invoices'
import { viewer } from '../../application/session'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import AdminDialog from '../primitives/AdminDialog.vue'
import AllocateDialog from './AllocateDialog.vue'
import RegisterFlowDialog from './RegisterFlowDialog.vue'
import BankImportDialog from './BankImportDialog.vue'
import InvoiceSettlement from './InvoiceSettlement.vue'
import AllocationHistory from './AllocationHistory.vue'
import './finance.css'

const route = useRoute(), router = useRouter()
const orgs = shallowRef<FinanceOrganization[]>([]), organizationId = ref('')
const flows = shallowRef<Flow[]>([]), invoices = shallowRef<InvoiceBalance[]>([]), detail = shallowRef<FlowView>()
const target = shallowRef<InvoiceBalance>(), shownInvoice = ref(''), registering = ref(false), allocating = ref(false)
const importing = ref(false)
const loading = ref(false), error = ref(''), notice = ref(''), query = ref(''), offset = ref(0), hasMore = ref(false)
const flowId = computed(() => typeof route.params.id === 'string' ? route.params.id : '')
const balanceTab = computed(() => !flowId.value && route.query.tab === 'invoices' && !route.query.invoice)
const canOpenInvoice = computed(() => !!viewer.value && canReadInvoices(viewer.value))
const authorized = computed(() => !!viewer.value && canReconcile(viewer.value))
const orgName = computed(() => orgs.value.find(o => o.id === organizationId.value)?.name)
let generation = 0

async function load(resetContext = false) {
  const current = ++generation
  loading.value = true; error.value = ''; flows.value = []; invoices.value = []; detail.value = undefined; target.value = undefined; hasMore.value = false
  if (resetContext) orgs.value = []
  try {
    if (!authorized.value) return
    if (resetContext || !orgs.value.length) {
      const context = await financeActions.context(); if (current !== generation) return
      orgs.value = context.organizations
    }
    const org = typeof route.query.org === 'string' ? route.query.org : organizationId.value
    organizationId.value = orgs.value.find(o => o.id === org)?.id ?? orgs.value[0]?.id ?? ''
    if (flowId.value) {
      const result = await financeActions.flow(flowId.value); if (current !== generation) return
      detail.value = result; organizationId.value = result.flow.organizationId
    }
    if (!organizationId.value) return
    if (typeof route.query.invoice === 'string') {
      const result = await financeActions.balance(route.query.invoice); if (current !== generation) return
      target.value = result.invoice
    }
    if (flowId.value) return
    if (balanceTab.value) {
      const page = await financeActions.invoices(organizationId.value, offset.value, query.value.trim())
      if (current === generation) { invoices.value = page.items; hasMore.value = page.hasMore }
    } else {
      const page = await financeActions.flows(organizationId.value, offset.value)
      if (current === generation) { flows.value = page.items; hasMore.value = page.hasMore }
    }
  } catch (failure) { if (current === generation) error.value = errorMessage(failure) }
  finally { if (current === generation) loading.value = false }
}
watch([() => route.fullPath, authorized, () => viewer.value?.employeeId], () => {
  offset.value = 0; query.value = ''; notice.value = ''; registering.value = false; allocating.value = false; importing.value = false
  shownInvoice.value = balanceTab.value && typeof route.query.bill === 'string' ? route.query.bill : ''
  const requestedPath = route.fullPath
  void load(true).then(() => {
    if (requestedPath === route.fullPath && route.query.action === 'import' && !flowId.value &&
        !balanceTab.value && authorized.value && organizationId.value && !error.value) importing.value = true
  })
}, {immediate:true})
onBeforeUnmount(() => generation++)
function list(openInvoices = false, org = organizationId.value) {
  void router.push({name:'finance-funds',query:{org:org || undefined,tab:openInvoices?'invoices':undefined}})
}
function closeInvoice() {
  shownInvoice.value = ''
  if (route.query.bill) void router.replace({name:'finance-funds',query:{...route.query,bill:undefined}})
}
function matches(row: Flow) {
  const bill = target.value
  const canonical = (value: string) => value.normalize('NFKC').trim().toUpperCase()
  return !!bill && (cents(bill.remainingAmount) ?? 0n) > 0n && (cents(row.remainingAmount) ?? 0n) > 0n
    && bill.currency === row.currency && canonical(bill.counterparty) === canonical(row.counterparty)
    && directionForInvoice(bill) === row.direction
}
function openFlow(row: Flow) {
  void router.push({name:'finance-flow',params:{id:row.id},query:{org:row.organizationId,invoice:target.value?.id}})
}
async function registered(result: FlowView) {
  registering.value = false
  await router.push({name:'finance-flow',params:{id:result.flow.id},query:{org:result.flow.organizationId,invoice:target.value?.id}})
  notice.value = '流水已登记。'
}
async function allocated(result: FlowView, allocationId: string) {
  allocating.value = false
  if (route.query.invoice) await router.replace({name:'finance-flow',params:{id:result.flow.id},query:{org:result.flow.organizationId}})
  else detail.value = result
  const receipt = result.allocations.find(row => row.id === allocationId)
  notice.value = receipt
    ? `核销已入账 · ${receipt.invoiceNumber} · ${invoiceAmount(receipt.amount)} ${result.flow.currency}`
    : '核销已入账，可在下方查看回执。'
}
async function reversed(result: FlowView) {
  if (route.query.invoice) await load()
  else detail.value = result
  notice.value = '原回执已冲正，可按恢复的余额重新核销。'
}
function page(next: number) { offset.value = next; void load() }
</script>
<template>
  <section class="finance-page admin-theme" aria-label="资金流水与核销">
    <AdminPageToolbar :title="flowId?'流水详情':'资金流水与核销'" title-id="finance-title" :icon="Landmark">
      <template #actions>
        <ElButton v-if="flowId" @click="list()">返回流水列表</ElButton>
        <ElButton v-if="!flowId && !balanceTab && organizationId && authorized" type="primary" :disabled="loading || !!error" @click="registering=true">登记流水</ElButton>
        <ElButton v-if="!flowId && !balanceTab && organizationId && authorized" :disabled="loading || !!error" @click="importing=true">导入银行流水</ElButton>
        <ElButton v-if="flowId && detail && (cents(detail.flow.remainingAmount)??0n)>0n" type="primary"
          :disabled="!!target && !matches(detail.flow)" @click="allocating=true">核销发票</ElButton>
        <ElButton :disabled="loading" @click="load(true)">刷新</ElButton>
      </template>
      <template v-if="!flowId" #sections><nav class="finance-tabs" aria-label="财务工作区">
        <button type="button" :aria-current="!balanceTab?'page':undefined" @click="list()">资金流水</button>
        <button type="button" :aria-current="balanceTab?'page':undefined" @click="list(true)">发票核销进度</button>
      </nav></template>
    </AdminPageToolbar>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ElAlert v-if="notice" :title="notice" type="success" show-icon @close="notice=''" />
    <div v-if="!flowId && orgs.length" class="finance-toolbar"><label for="finance-organization">归属部门</label>
      <ElSelect id="finance-organization" :model-value="organizationId" aria-label="工作区归属部门" @change="(org: string) => list(balanceTab, org)">
        <ElOption v-for="org in orgs" :key="org.id" :label="org.name" :value="org.id" />
      </ElSelect><div v-if="balanceTab" class="finance-search"><ElInput v-model="query" aria-label="搜索已登记发票" placeholder="发票号码或交易对方" :prefix-icon="Search" clearable @clear="page(0)" @keyup.enter="page(0)" /><ElButton @click="page(0)">查找</ElButton></div>
    </div>
    <div v-if="target" class="finance-target"><span>{{billLabel(target)}} <b>{{target.invoiceNumber}}</b> · {{target.counterparty}} · 待核销 {{invoiceAmount(target.remainingAmount)}} {{target.currency}}</span>
      <ElButton link @click="list()">取消选票</ElButton></div>
    <p v-if="loading" role="status" class="finance-empty">正在读取财务记录…</p>
    <template v-else-if="!error">
      <p v-if="!orgs.length" class="finance-empty">当前账号尚无可办理资金核销的部门。请在角色授权中核对部门范围。</p>
      <article v-else-if="flowId && detail" class="finance-detail">
        <header class="finance-heading"><div><small>{{flowLabels[detail.flow.direction]}} · {{orgName}}</small><h2>{{detail.flow.counterparty}}</h2></div>
          <span class="finance-status">{{settlementLabel(detail.flow.allocatedAmount,detail.flow.remainingAmount)}}</span></header>
        <div class="finance-metrics"><div><small>流水金额 · {{detail.flow.currency}}</small><b>{{invoiceAmount(detail.flow.amount)}}</b></div>
          <div><small>已核销</small><b>{{invoiceAmount(detail.flow.allocatedAmount)}}</b></div><div><small>可核销余额</small><b>{{invoiceAmount(detail.flow.remainingAmount)}}</b></div></div>
        <dl class="finance-facts"><div><dt>银行流水号</dt><dd>{{detail.flow.reference}}</dd></div><div><dt>记账日期</dt><dd>{{detail.flow.bookedOn}}</dd></div>
          <div><dt>经办人</dt><dd>{{detail.flow.createdBy}}</dd></div><div v-if="detail.flow.notes"><dt>备注</dt><dd>{{detail.flow.notes}}</dd></div></dl>
        <AllocationHistory side="flow" :items="detail.allocations" :organization-id="detail.flow.organizationId" :currency="detail.flow.currency" @reversed="reversed" />
      </article>
      <div v-else-if="!flowId" class="finance-ledger">
        <table v-if="balanceTab && invoices.length" aria-label="发票核销进度列表"><thead><tr><th>发票号码 / 开票日期</th><th>交易对方</th><th>票面金额</th><th>已核销</th><th>待核销</th><th>进度</th></tr></thead>
          <tbody><tr v-for="bill in invoices" :key="bill.id"><td data-label="发票"><button class="finance-record" @click="shownInvoice=bill.id">{{bill.invoiceNumber}}</button><small>{{bill.issuedOn}}</small></td>
            <td data-label="交易对方">{{bill.counterparty}}<small>{{billLabel(bill)}} · {{bill.currency}}</small></td>
            <td data-label="票面金额">{{invoiceAmount(bill.grossAmount)}}</td><td data-label="已核销">{{invoiceAmount(bill.allocatedAmount)}}</td>
            <td data-label="待核销"><strong>{{invoiceAmount(bill.remainingAmount)}}</strong></td><td data-label="进度"><span class="finance-status">{{settlementLabel(bill.allocatedAmount,bill.remainingAmount)}}</span></td>
          </tr></tbody></table>
        <table v-else-if="!balanceTab && flows.length" aria-label="资金流水列表"><thead><tr><th>银行流水号 / 记账日期</th><th>交易对方</th><th>流水金额</th><th>已核销</th><th>可核销余额</th><th>进度</th></tr></thead>
          <tbody><tr v-for="row in flows" :key="row.id"><td data-label="流水"><button class="finance-record" @click="openFlow(row)">{{row.reference}}</button><small>{{row.bookedOn}}</small></td>
            <td data-label="交易对方">{{row.counterparty}}<small>{{flowLabels[row.direction]}} · {{row.currency}}</small></td>
            <td data-label="流水金额">{{invoiceAmount(row.amount)}}</td><td data-label="已核销">{{invoiceAmount(row.allocatedAmount)}}</td>
            <td data-label="可核销余额"><strong>{{invoiceAmount(row.remainingAmount)}}</strong></td><td data-label="进度"><span class="finance-status">{{settlementLabel(row.allocatedAmount,row.remainingAmount)}}</span>
              <small v-if="target">{{matches(row)?'可匹配此票':'不匹配此票'}}</small></td></tr></tbody></table>
        <p v-else class="finance-empty">{{balanceTab?(query?'没有符合条件的已登记发票。':'该部门暂无已登记发票。'):'该部门暂无资金流水。可根据银行凭证登记第一笔流水。'}}</p>
        <div v-if="offset || hasMore" class="finance-pagination"><span>第 {{Math.floor(offset/20)+1}} 页</span><div><ElButton :disabled="!offset" @click="page(offset-20)">上一页</ElButton>
          <ElButton :disabled="!hasMore" @click="page(offset+20)">下一页</ElButton></div></div>
      </div>
    </template>
    <RegisterFlowDialog v-if="registering && authorized" :organizations="orgs" :organization-id="organizationId" :invoice="target" @close="registering=false" @saved="registered" />
    <BankImportDialog v-if="importing && authorized" :organizations="orgs" :organization-id="organizationId" @close="importing=false"
      @imported="load()" @open-flow="(id,org)=>router.push({name:'finance-flow',params:{id},query:{org}})" />
    <AllocateDialog v-if="allocating && detail && authorized" :flow="detail.flow" :target="target" @close="allocating=false" @saved="allocated" />
    <AdminDialog v-if="shownInvoice && organizationId && authorized" :model-value="true" title="发票核销明细" width="min(660px,94vw)" @update:model-value="!$event && closeInvoice()">
      <InvoiceSettlement :invoice-id="shownInvoice" :organization-id="organizationId" from-ledger :can-open-invoice="canOpenInvoice" @reversed="load()" />
    </AdminDialog>
  </section>
</template>
