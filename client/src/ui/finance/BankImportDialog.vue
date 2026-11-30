<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect } from 'element-plus'
import type { BankImportBatch, FinanceDirection, FinanceOrganization } from '../../api/finance'
import { errorMessage } from '../../api/workstation'
import { bankFields, inferColumns, inferHeader, projectBankRows, readBankFile } from '../../application/bank-import'
import type { SourceField, BankWorkbook, ColumnMap, SourceRow } from '../../application/bank-import'
import { bankImportTotals, decimalAmount, financeActions, flowLabels } from '../../application/finance'
import { invoiceAmount } from '../../application/invoices'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = defineProps<{ organizations: FinanceOrganization[]; organizationId: string }>()
const emit = defineEmits<{ close: []; imported: []; openFlow: [id:string, organizationId:string] }>()
const department = ref(props.organizationId), picker = ref<HTMLInputElement>(), fileName = ref(''), sheetName = ref('')
const workbook = shallowRef<BankWorkbook>(), source = shallowRef<SourceRow[]>([]), headerIndex = ref(0)
const mapping = ref<ColumnMap>(inferColumns({line:1,cells:[]})), batch = shallowRef<BankImportBatch>()
const mode = ref<'file'|'lookup'>('file'), lookup = ref(''), batchId = ref(''), page = ref(0), busy = ref(false), error = ref('')
const submitted = ref(false)
const amountMode = ref<'single'|'split'>('single'), incomeType = ref(''), expenseType = ref('')
const pageSize = 30
const statuses = {NEW:'待入账',DUPLICATE:'重复',INVALID:'无效',CONFLICT:'冲突',IMPORTED:'已入账'}
const states = {PREVIEW:'已预览',BLOCKED:'已阻止入账',PROCESSING:'处理中',PARTIAL:'部分已处理',COMPLETED:'已完成'}
const header = computed(() => source.value[headerIndex.value])
const data = computed(() => source.value.slice(headerIndex.value+1))
const fields = computed(() => bankFields.filter(f => amountMode.value==='split' ? f.key !== 'amount' : !['income','expense'].includes(f.key)))
const headers = computed(() => Array.from(header.value?.cells ?? [],(cell,index) =>
  ({index,label:cell?.text.trim() || '无标题列'})))
const mapProblem = computed(() => {
  if (!header.value) return '请先选择文件和工作表'
  if (!data.value.length) return '表头后没有流水数据'
  if (data.value.length > 500) return '单批最多 500 行，请拆分文件'
  const split = amountMode.value === 'split'
  const missing = fields.value.filter(f=>f.key !== 'notes' && !(split && f.key==='direction') && mapping.value[f.key] === undefined)
  if (missing.length) return '请映射必填列：'+missing.map(f=>f.label).join('、')
  const picked = fields.value.map(f=>mapping.value[f.key]).filter(index=>index!==undefined)
  if (new Set(picked).size !== picked.length) return '同一来源列不能映射到多个字段'
  if (split && mapping.value.direction === undefined) {
    for (const [key,label,selected] of [['income','收入',incomeType.value],['expense','支出',expenseType.value]] as const) {
      const column = mapping.value[key]
      if (!selected && column !== undefined && data.value.some(row=>/[1-9]/.test(row.cells[column]?.text ?? ''))) return '请选择'+label+'列的业务类型'
    }
  }
  return ''
})
const projected = computed(() => mapProblem.value ? {rows:[],issues:[]} : projectBankRows(data.value,mapping.value,
  amountMode.value==='split' ? {income:incomeType.value,expense:expenseType.value} : undefined))
const visible = computed(() => batch.value?.rows.slice(page.value*pageSize,(page.value+1)*pageSize) ?? [])
const counts = computed(() => Object.entries(statuses).map(([status,label]) => {
  const count = batch.value?.rows.filter(row=>row.status===status).length ?? 0
  return count ? label+' '+count+' 笔' : ''
}).filter(Boolean).join(' · '))
const totals = computed(()=>bankImportTotals(batch.value?.rows ?? []))
const departmentLabel = computed(() => props.organizations.find(org=>org.id===batch.value?.organizationId)?.name ?? batch.value?.organizationId)
function invalidate() {
  batch.value = undefined; batchId.value = ''; submitted.value = false; error.value = ''; page.value = 0
}
function setHeader(index: number) {
  headerIndex.value = index
  mapping.value = inferColumns(source.value[index] ?? {line:1,cells:[]})
  amountMode.value = mapping.value.amount===undefined && mapping.value.income!==undefined && mapping.value.expense!==undefined ? 'split':'single'
  incomeType.value = ''; expenseType.value = ''
  invalidate()
}
function selectSheet(name: string) {
  invalidate(); sheetName.value = name; source.value = []
  try {
    const rows = workbook.value?.readSheet(name) ?? []
    source.value = rows; setHeader(inferHeader(rows))
    if (!rows.length) error.value = '这张工作表没有流水数据'
  } catch (failure) { error.value = errorMessage(failure) }
}
async function choose(event: Event) {
  const input = event.target as HTMLInputElement, file = input.files?.[0]
  if (!file) return
  invalidate(); source.value = []; workbook.value = undefined; sheetName.value = ''; fileName.value = file.name; busy.value = true
  try {
    const book = await readBankFile(file); workbook.value = book
    if (book.sheets.length === 1) selectSheet(book.sheets[0])
  } catch (failure) { error.value = '文件读取失败：'+errorMessage(failure) }
  finally { busy.value = false; input.value = '' }
}
function changeMap(key: SourceField, event: Event) {
  const value = (event.target as HTMLSelectElement).value
  mapping.value[key] = value === '' ? undefined : Number(value)
  invalidate()
}
function setMode(next: 'file'|'lookup') {
  if (next === mode.value || busy.value) return
  if (batchId.value) lookup.value = batchId.value
  mode.value = next; invalidate()
}
function show(result: BankImportBatch) {
  batch.value = result; batchId.value = result.batchId; lookup.value = result.batchId; submitted.value = true; page.value = 0
}
async function preview() {
  if (busy.value || !department.value || mapProblem.value || projected.value.issues.length) return
  batchId.value ||= crypto.randomUUID()
  busy.value = true; error.value = ''
  const sourceName = (workbook.value?.sheets.length ?? 0)>1 ? fileName.value+' ['+sheetName.value+']' : fileName.value
  try { show(await financeActions.previewImport(batchId.value, department.value, sourceName, projected.value.rows)) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
async function recover() {
  const id = (mode.value === 'lookup' ? lookup.value : batchId.value).trim()
  if (!id || busy.value) return
  busy.value = true; error.value = ''; batch.value = undefined
  try { show(await financeActions.getImport(id)) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
async function confirm() {
  const current = batch.value
  if (!current?.canConfirm || busy.value) return
  busy.value = true; error.value = ''
  try {
    const result = await financeActions.confirmImport(current.batchId); show(result)
    if (result.rows.some(row=>row.status==='IMPORTED')) emit('imported')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
const displayDirection = (value: string) => Object.hasOwn(flowLabels,value) ? flowLabels[value as FinanceDirection] : value || '—'
</script>
<template>
  <AdminDialog :model-value="true" title="导入银行流水" width="min(960px,96vw)" :show-close="!busy"
    :close-on-click-modal="false" :close-on-press-escape="!busy" @update:model-value="!$event && !busy && emit('close')">
    <div class="bank-import">
      <nav class="finance-tabs" aria-label="导入方式">
        <button type="button" :aria-current="mode==='file'?'page':undefined" :disabled="busy" @click="setMode('file')">文件导入</button>
        <button type="button" :aria-current="mode==='lookup'?'page':undefined" :disabled="busy" @click="setMode('lookup')">查询批次</button>
      </nav>
      <template v-if="mode==='file'">
        <div class="bank-import-source">
          <label>归属部门 <ElSelect v-model="department" aria-label="导入归属部门" :disabled="busy" @change="invalidate">
            <ElOption v-for="org in organizations" :key="org.id" :value="org.id" :label="org.name" />
          </ElSelect></label>
          <ElButton :disabled="busy" @click="picker?.click()">选择文件</ElButton>
          <input ref="picker" type="file" aria-label="银行流水文件" accept=".xlsx,.csv" hidden @change="choose" />
          <span class="bank-import-filename">{{fileName || 'Excel（.xlsx）或 CSV，每批最多 500 行'}}</span>
        </div>
        <label v-if="workbook && workbook.sheets.length>1" class="bank-sheet">工作表
          <select aria-label="工作表" :value="sheetName" :disabled="busy" @change="selectSheet(($event.target as HTMLSelectElement).value)">
            <option value="" disabled>选择含流水的工作表</option><option v-for="name in workbook.sheets" :key="name" :value="name">{{name}}</option>
          </select></label>
        <details v-if="source.length" :open="!!mapProblem" class="bank-mapping">
          <summary>表头与列映射 · 第 {{header?.line}} 行表头 · {{data.length}} 行数据</summary>
          <div class="bank-import-map">
            <label>金额列格式<select v-model="amountMode" aria-label="金额列格式" :disabled="busy" @change="invalidate">
              <option value="single">单金额列</option><option value="split">收入和支出分列</option>
            </select></label>
            <label>表头行<select aria-label="表头行" :value="headerIndex" :disabled="busy" @change="setHeader(Number(($event.target as HTMLSelectElement).value))">
              <option v-for="(row,i) in source.slice(0,30)" :key="row.line" :value="i">第 {{row.line}} 行 · {{row.cells.filter(Boolean).slice(0,2).map(c=>c?.text).join(' / ')}}</option>
            </select></label>
            <label v-for="field in fields" :key="field.key">{{field.label}}{{field.key==='notes' || (field.key==='direction' && amountMode==='split')?'（可选）':''}}
              <select :aria-label="field.label+'来源列'" :value="mapping[field.key] ?? ''" :disabled="busy" @change="changeMap(field.key,$event)">
                <option value="">{{field.key==='notes'?'不导入':field.key==='direction' && amountMode==='split'?'按收支列指定':'请选择'}}</option><option v-for="col in headers" :key="col.index" :value="col.index">{{col.index+1}} · {{col.label}}</option>
              </select></label>
            <template v-if="amountMode==='split' && mapping.direction===undefined">
              <label>收入列业务类型<select v-model="incomeType" aria-label="收入列业务类型" :disabled="busy" @change="invalidate">
                <option value="">请选择</option><option value="RECEIPT">收款</option><option value="SUPPLIER_REFUND">供应商退款（收回）</option></select></label>
              <label>支出列业务类型<select v-model="expenseType" aria-label="支出列业务类型" :disabled="busy" @change="invalidate">
                <option value="">请选择</option><option value="PAYMENT">付款</option><option value="CUSTOMER_REFUND">客户退款（付出）</option></select></label>
            </template>
          </div>
        </details>
        <p v-if="source.length && mapProblem" class="bank-hint" role="status">{{mapProblem}}</p>
        <ul v-if="projected.issues.length" class="bank-issues" aria-label="文件行错误"><li v-for="issue in projected.issues" :key="issue.line">第 {{issue.line}} 行 · {{issue.message}}</li></ul>
      </template>
      <div v-else class="finance-search"><ElInput v-model="lookup" aria-label="查询批次号" placeholder="输入原导入批次号" :disabled="busy" @input="invalidate" @keyup.enter="recover" />
        <ElButton :disabled="!lookup.trim() || busy" @click="recover">查询</ElButton></div>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <div v-if="batch" class="bank-result" aria-label="导入结果">
        <header><div><strong>{{states[batch.state]}}</strong><span>{{counts}}</span></div><small>{{departmentLabel}} · {{batch.sourceName}}</small></header>
        <div class="bank-totals" aria-label="本批收支合计">
          <div v-for="sum in totals" :key="sum.status+sum.currency" class="bank-total-row">
            <span>{{statuses[sum.status]}} · {{sum.currency}}</span>
            <span>收入 <strong>{{invoiceAmount(decimalAmount(sum.incoming))}}</strong></span>
            <span>支出 <strong>{{invoiceAmount(decimalAmount(sum.outgoing))}}</strong></span>
          </div>
          <span v-if="!totals.length">本批无待入账或已入账金额</span>
        </div>
        <div class="bank-table-scroll"><table aria-label="银行流水导入明细"><thead><tr><th>行号</th><th>流水号 / 日期</th><th>交易对方 / 备注</th><th>收付方向</th><th>金额</th><th>处理结果</th></tr></thead>
          <tbody><tr v-for="row in visible" :key="row.rowNumber"><td>{{row.rowNumber}}</td>
            <td>{{row.input.reference || '—'}}<small>{{row.input.bookedOn}}</small></td>
            <td>{{row.input.counterparty || '—'}}<small v-if="row.input.notes">{{row.input.notes}}</small></td>
            <td>{{displayDirection(row.input.direction)}}</td>
            <td class="bank-amount">{{invoiceAmount(row.input.amount)}}<small>{{row.input.currency}}</small></td>
            <td><b :class="'bank-'+row.status.toLowerCase()">{{statuses[row.status]}}</b><small>{{row.message}}</small>
              <small v-if="row.duplicateOfRow">对应文件第 {{row.duplicateOfRow}} 行</small>
              <ElButton v-if="row.flowId" link type="primary" @click="emit('openFlow',row.flowId,batch.organizationId)">打开流水</ElButton>
            </td></tr></tbody></table></div>
        <div v-if="batch.rows.length>pageSize" class="finance-pagination"><span>第 {{page+1}} / {{Math.ceil(batch.rows.length/pageSize)}} 页</span>
          <div><ElButton :disabled="page===0" @click="page--">上一页</ElButton><ElButton :disabled="(page+1)*pageSize>=batch.rows.length" @click="page++">下一页</ElButton></div></div>
      </div>
      <p v-if="batchId" class="bank-batch">批次号 <code>{{batchId}}</code></p>
      <div class="finance-dialog-actions">
        <ElButton :disabled="busy" @click="emit('close')">关闭</ElButton>
        <ElButton v-if="mode==='file' && !submitted" type="primary" :loading="busy" :disabled="!department || !!mapProblem || !!projected.issues.length" @click="preview">预览流水</ElButton>
        <ElButton v-if="batchId && submitted" :disabled="busy" @click="recover">刷新批次</ElButton>
        <ElButton v-if="batch && batch.state!=='COMPLETED'" type="primary" :loading="busy" :disabled="!batch.canConfirm" @click="confirm">确认入账</ElButton>
      </div>
    </div>
  </AdminDialog>
</template>
<style scoped>
.bank-import{display:grid;gap:12px}.bank-import-source,.bank-sheet,.bank-result header,.bank-result header>div{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.bank-import-source label,.bank-sheet{display:flex;align-items:center;gap:8px}.bank-import-source .el-select{width:185px}
.bank-import-filename,.bank-batch,.bank-result small,.bank-hint{font-size:12px;color:var(--muted);overflow-wrap:anywhere}.bank-batch,.bank-hint{margin:0}
.bank-mapping{border-block:1px solid var(--line);padding:8px 0}.bank-mapping summary{cursor:pointer;font-size:13px}
.bank-import-map{display:grid;grid-template-columns:repeat(auto-fit,minmax(135px,1fr));gap:8px 14px;padding-top:9px}.bank-import-map label{display:grid;gap:3px;font-size:12px}
.bank-import select{max-width:100%;min-width:0;color:var(--el-text-color-primary);background:var(--el-bg-color);border:1px solid var(--line);padding:6px;border-radius:4px}
.bank-issues{color:var(--el-color-danger);font-size:13px;max-height:150px;overflow:auto;margin:0}.bank-result{display:grid;gap:7px}
.bank-result header{justify-content:space-between;font-size:13px}.bank-table-scroll{overflow:auto;max-height:min(39vh,410px);border-block:1px solid var(--line)}
.bank-import{container:bank-preview / inline-size;min-width:0}
.bank-result,.bank-table-scroll,.bank-import-source{min-width:0}
.bank-totals{display:grid;gap:4px;border-block:1px solid var(--line);padding:8px 6px;color:var(--muted);font-size:13px;font-variant-numeric:tabular-nums}
.bank-total-row{display:flex;flex-wrap:wrap;align-items:baseline;gap:4px 24px}.bank-total-row strong{font-size:16px;color:var(--text);font-weight:650}
.bank-result table{width:100%;min-width:610px;border-collapse:collapse;font-size:12px;text-align:left}.bank-result th{position:sticky;top:0;background:var(--el-bg-color);color:var(--muted);font-weight:500}
.bank-result td,.bank-result th{padding:7px 6px;border-bottom:1px solid var(--line);overflow-wrap:anywhere}.bank-result td{max-width:205px}
.bank-result td small{display:block}.bank-amount{font-variant-numeric:tabular-nums;text-align:right}.bank-result th:nth-child(5){text-align:right}
.bank-conflict,.bank-invalid{color:var(--el-color-danger)}.bank-imported{color:var(--el-color-success)}.bank-duplicate{color:var(--muted)}
@container bank-preview (max-width:610px) {
  .bank-result table,.bank-result tbody{display:block;min-width:0}
  .bank-result thead{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%)}
  .bank-result tr{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:4px 10px;padding:9px 4px;border-bottom:1px solid var(--line)}
  .bank-result td{padding:0;border:0;max-width:none}
  .bank-result td:nth-child(1){color:var(--muted)}.bank-result td:nth-child(1)::before{content:'行 '}
  .bank-result td:nth-child(2){grid-area:2 / 1}.bank-result td:nth-child(3){grid-area:3 / 1}
  .bank-result td:nth-child(4){grid-area:1 / 2;text-align:right}
  .bank-result td:nth-child(5){grid-area:2 / 2;font-weight:650}
  .bank-result td:nth-child(6){grid-area:4 / 1 / 5 / -1;display:flex;align-items:baseline;flex-wrap:wrap;gap:2px 8px}
  .bank-table-scroll{max-height:40vh}.bank-total-row{gap:4px 12px}
}
</style>
