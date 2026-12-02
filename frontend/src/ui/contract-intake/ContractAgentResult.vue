<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, ref, watch } from 'vue'
import { CircleAlert, FileCheck2, Pencil, Copy } from 'lucide-vue-next'
import { Check, Delete, EditPen, Plus } from '@element-plus/icons-vue'
import { ElButton, ElCheckbox, ElDatePicker, ElInput, ElMessage, ElOption, ElSelect } from 'element-plus'
import type { ContractReviewSection, IntakeClause } from '../../api/contract-intake'
import { contractRowConfirmation as rowConfirmation } from '../../application/contract-draft-changes'
import { contractDateDeviation, contractFulfillmentOptions, contractNodeDeadline, contractTimingStatus, dependsOnAcceptance,
  fulfillmentLabels, isAcceptanceNode, isClosingContract, manualActualEvidencePrefix,
  refreshContractSchedule, type ContractReview } from '../../application/contract-intake'
import ContractActualEditor from './ContractActualEditor.vue'
import { contractCurrencies, currencySymbol, formatContractAmount, referencePaymentAmount } from './contract-presentation'
import ContractArticle from './ContractArticle.vue'
import ContractConfirm from './ContractConfirm.vue'
import ContractScheduleDate from './ContractScheduleDate.vue'
import ContractSourceLink from './ContractSourceLink.vue'
import ContractVerificationList from './ContractVerificationList.vue'

const props = defineProps<{ draft: ContractReview; disabled: boolean; canOpenSource: boolean; scheduling: boolean;
  referenceOn?: string | null; customerPending?: boolean; ready?: boolean; copyText?: string }>()
const emit = defineEmits<{ 'update:draft': [review: ContractReview]; scheduleChange: []; actualRecorded: [];
  openSource: [page?: number, trigger?: HTMLElement]; pendingCount: [value: number] }>()
const activePanel = ref<'identity' | 'timing' | 'technical'>('identity')
const paymentEditing = ref(false)
const panels = [
  { id: 'identity', label: '登记信息' }, { id: 'timing', label: '付款与节点' }, { id: 'technical', label: '技术事项' },
] as const

function reveal(section: ContractReviewSection) {
  if (section === 'payments') paymentEditing.value = true
  activePanel.value = section === 'payments' || section === 'milestones' ? 'timing'
    : section === 'technical' ? 'technical' : 'identity'
}
defineExpose({ reveal })

function openSource(page?: number, trigger?: HTMLElement) { emit('openSource', page, trigger) }
const facts = [
  { id: 'title', label: '合同标题', length: 200 },
  { id: 'partyA', label: '甲方', length: 200 }, { id: 'partyB', label: '乙方', length: 200 },
  { id: 'number', label: '合同编号', length: 128 },
] as const
const groups = [
  { key: 'milestones', label: '关键时间节点' }, { key: 'payments', label: '付款安排' },
] as const
type Group = typeof groups[number]['key']
type ActualTarget = { group: Group; index: number; row: IntakeClause }
const pending = computed(() => {
  const nodes = groups.flatMap(({ key }) => props.draft.content[key]
    .map((row, index) => ({ id: `${key}-${index}`, group: key, index, row, deadline: contractNodeDeadline(row) })))
    .filter(node => node.row.text.trim())
  const reference = props.referenceOn
  const due = nodes.flatMap(node => reference && node.deadline && node.deadline <= reference
    && (!node.row.actualOn || !node.row.actualSource?.trim() || node.row.actualSource === '经办人确认')
    ? [{ ...node, deadline: node.deadline }] : []).sort((left, right) => left.deadline.localeCompare(right.deadline))
  const awaitsAcceptance = nodes.some(node => !node.row.actualOn && dependsOnAcceptance(node.row.due))
  const acceptance = awaitsAcceptance
    ? nodes.filter(node => node.group === 'milestones' && !node.row.actualOn && isAcceptanceNode(node.row.text)
      && (!node.deadline || !!reference && node.deadline <= reference))
    : []
  const remaining = due.filter(node => !acceptance.some(entry => entry.id === node.id))
  return [{ label: '影响后续日期', rows: acceptance }, { label: '到期待核实', rows: remaining }].filter(group => group.rows.length)
})
const pendingItems = computed(() => pending.value.map(group => ({
  label: group.label,
  rows: group.rows.map(node => ({ id: node.id, label: node.row.text,
    detail: node.deadline ? `${node.row.expectedOn ? '预计' : '约定'} ${node.deadline}` : '确认实际验收日后重算付款和质保期限',
    source: node.row.source })),
})))
const pendingCount = computed(() => pendingItems.value.reduce((count, group) => count + group.rows.length, 0))
watch(pendingCount, value => emit('pendingCount', value), { immediate: true })
const formattedAmount = computed(() => formatContractAmount(props.draft.content.amount))
const editingAmount = ref(false)
function inputValue(event: Event) { return (event.target as HTMLInputElement).value }
function paymentShare(text: string) {
  const value = /\b(\d+(?:\.\d+)?)\s*%/.exec(text)?.[1]
  return value && Number(value) <= 100 ? value : undefined
}
function paymentLabel(text: string) {
  return paymentShare(text) ? text.replace(/\b\d+(?:\.\d+)?\s*%/, '').replace(/^[\s·:：\-]+|[\s·:：\-]+$/g, '') || text : text
}

const timing = computed(() => ({
  milestones: props.draft.content.milestones.map(row => contractTimingStatus(row, props.referenceOn)),
  payments: props.draft.content.payments.map(row => contractTimingStatus(row, props.referenceOn)),
}))
const evidence = computed(() => props.draft.evidence)
const labels: Record<string, string> = { title: '合同标题', number: '合同编号', signedOn: '签订日期',
  amount: '总金额', partyA: '甲方', partyB: '乙方', deliveryCycle: '交货周期' }
const articles = [{ field: 'technicalExcerpt', label: '技术条款', max: 12000 }, { field: 'deliveryCycle', label: '交货周期', max: 4000 }] as const
const editingArticle = ref<typeof articles[number]>()
const articleText = ref('')
const editingSummary = ref(false)
const deliverySource = computed(() => evidence.value.find(item => item.field === 'deliveryCycle')?.source)
const editingActual = ref<ActualTarget>()
const actualPlacement = ref<'identity' | 'timing'>('identity')
const lastImpact = ref<{ date: string; rows: { group: Group; row: IntakeClause }[] }>()
const editingSchedule = ref<{ group: Group; index: number }>()
const maxActualEvidence = 240 - manualActualEvidencePrefix.length
const relatedDates = computed(() => {
  const target = editingActual.value
  if (!target || target.group !== 'milestones' || !isAcceptanceNode(target.row.text)) return []
  return (['payments', 'milestones'] as const).flatMap(group => props.draft.content[group].map((row, index) => ({ group, index, row })))
    .filter(({ group, index, row }) => (group !== target.group || index !== target.index) && dependsOnAcceptance(row.due))
})

async function previewActualImpact(date: string) {
  const target = editingActual.value
  if (!target || !relatedDates.value.length) return []
  const affected = relatedDates.value
  const review = props.draft
  const milestones = review.content.milestones.map((row, index) => index === target.index ? { ...row, actualOn: date } : row)
  const calculated = await refreshContractSchedule({ ...review, content: { ...review.content, milestones } })
  return affected.map(({ group, index, row }) => {
    const position = review.content[group].slice(0, index).filter(item => item.text.trim()).length
    return { label: row.text, before: row.plannedOn, after: calculated[group][position]?.plannedOn }
  })
}

function editArticle(article: typeof articles[number]) {
  editingArticle.value = article
  articleText.value = props.draft.content[article.field] ?? ''
}

function verified(id: string) {
  return props.draft.confirmedFields.includes(id)
}

function update(values: Partial<ContractReview>) { emit('update:draft', { ...props.draft, ...values }) }

function changedFact(id: string) {
  return {
    evidence: evidence.value.filter(item => item.field !== id),
    confirmedFields: props.draft.confirmedFields.filter(item => item !== id),
  }
}

function toggleConfirmation(id: string) {
  update({ confirmedFields: verified(id) ? props.draft.confirmedFields.filter(field => field !== id)
    : [...props.draft.confirmedFields, id] })
}

function text(field: typeof facts[number]['id'], value: string) {
  update({ [field]: value, ...changedFact(field) })
}

function signed(value: unknown) {
  const signedOn = typeof value === 'string' ? value : null
  update({ ...changedFact('signedOn'), signedSource: null, lifecycle: { ...props.draft.lifecycle, signedOn } })
  emit('scheduleChange')
}

function content(field: 'amount' | 'currency' | 'summary' | 'technicalExcerpt' | 'deliveryCycle', value: string) {
  const normalized = field === 'currency' ? value.trim().toUpperCase() : field === 'amount' ? value.trim().replace(/[,，]/g, '') : value
  const money = field === 'amount' || field === 'currency'
  update({ ...(money ? changedFact('amount') : changedFact(field)), content: {
    ...props.draft.content, [field]: normalized || null,
    ...(money && { amountSource: null }), ...(field === 'technicalExcerpt' && { technicalSource: null }),
  } })
}

function status(value: ContractReview['lifecycle']['status']) {
  update({ ...changedFact('fulfillment'), lifecycle: { ...props.draft.lifecycle, status: value, effectiveOn: null, note: null } })
}

function replaceRows(group: Group, rows: IntakeClause[], edited?: IntakeClause) {
  update({ ...(edited && changedFact(rowConfirmation(group, edited))), content: { ...props.draft.content, [group]: rows } })
}
function addRow(group: Group) {
  if (group === 'payments') paymentEditing.value = true
  editingSchedule.value = { group, index: props.draft.content[group].length }
  replaceRows(group, [...props.draft.content[group], { text: '', due: null, source: null }])
}
function deleteRow(group: Group, index: number) {
  editingSchedule.value = undefined
  replaceRows(group, props.draft.content[group].filter((_, i) => i !== index), props.draft.content[group][index])
  emit('scheduleChange')
}
function isEditingSchedule(group: Group, index: number) {
  return editingSchedule.value?.group === group && editingSchedule.value.index === index
}
function toggleSchedule(group: Group, index: number) {
  if (group === 'payments') paymentEditing.value = true
  editingSchedule.value = isEditingSchedule(group, index) ? undefined : { group, index }
}
function setRow(group: Group, index: number, value: Partial<IntakeClause>, calculate = false) {
  const rows = [...props.draft.content[group]]
  rows[index] = { ...rows[index], ...value }
  replaceRows(group, rows, props.draft.content[group][index])
  if (calculate) emit('scheduleChange')
}

function setAgreedDate(group: Group, index: number, value: unknown) {
  const date = typeof value === 'string' && value ? value : null
  if (props.draft.content[group][index].plannedOn !== date)
    setRow(group, index, { plannedOn: date, due: date }, true)
}

function editActual(target: ActualTarget) {
  actualPlacement.value = activePanel.value === 'timing' ? 'timing' : 'identity'
  editingActual.value = target
}

function editPending(id: string) {
  const node = pending.value.flatMap(group => group.rows).find(row => row.id === id)
  if (node) editActual(node)
}

function evidenceText(proof: string) {
  if (proof === '经办人确认') return ''
  return proof.startsWith(manualActualEvidencePrefix) ? proof.slice(manualActualEvidencePrefix.length) : proof
}

function actualIdentity(row: IntakeClause) {
  return JSON.stringify([row.text, row.source, row.due, row.actualOn, row.actualSource])
}

function applyActual(date: string | null, proof = '') {
  const target = editingActual.value
  if (!target || props.disabled || props.scheduling || date && !proof) return
  const row = props.draft.content[target.group][target.index]
  if (!row || actualIdentity(row) !== actualIdentity(target.row)) {
    editingActual.value = undefined
    ElMessage.warning('这个节点已更新，请重新打开补录。')
    return
  }
  lastImpact.value = date && relatedDates.value.length ? { date, rows: relatedDates.value } : undefined
  setRow(target.group, target.index, { actualOn: date,
    actualSource: date ? manualActualEvidencePrefix + proof : null })
  editingActual.value = undefined
  emit('actualRecorded')
}

const actualEditorProps = computed(() => editingActual.value ? {
  label: editingActual.value.row.text, initialDate: editingActual.value.row.actualOn,
  initialEvidence: evidenceText(editingActual.value.row.actualSource ?? '').slice(0, maxActualEvidence),
  limit: maxActualEvidence, affected: relatedDates.value.map(({ row }) => row.text),
  previewImpact: relatedDates.value.length ? previewActualImpact : undefined,
  busy: props.disabled || props.scheduling, canClear: true, inline: true,
} : undefined)
async function copyReply() {
  try { await navigator.clipboard.writeText(props.copyText || props.draft.title); ElMessage.success('已复制回复') }
  catch { ElMessage.warning('无法访问剪贴板，请选择文字后复制。') }
}

function useSuggestion() {
  const suggestion = props.draft.fulfillment
  if (!suggestion) return
  const { signedOn } = props.draft.lifecycle
  const effectiveOn = suggestion.effectiveOn && (!signedOn || suggestion.effectiveOn >= signedOn) ? suggestion.effectiveOn : null
  update({ ...changedFact('fulfillment'), lifecycle: { signedOn, status: suggestion.status, effectiveOn, note: suggestion.source + '：' + suggestion.quote } })
}
</script>

<template>
  <section class="chat-result contract-worksheet mw-draft" aria-label="合同核对卡片">
    <header class="contract-review-summary mw-draft-heading">
      <div><FileCheck2 aria-hidden="true" /><strong>合同录入信息</strong></div>
      <span class="mw-draft-state" :class="{ 'is-ready': ready }">{{ disabled ? '正在登记' : ready ? '可登记' : '待核对' }}</span>
    </header>
    <nav class="contract-card-tabs mw-draft-tabs" aria-label="合同录入内容">
      <button v-for="panel in panels" :key="panel.id" type="button" :aria-pressed="activePanel === panel.id"
        @click="activePanel = panel.id">{{ panel.label }}</button>
    </nav>


    <details v-show="activePanel === 'identity'" id="contract-review-fields" class="contract-section contract-review-fields" tabindex="-1"
      data-review-section="identity">
      <summary>合同信息 <span class="contract-section-note">{{ draft.title || '填写合同名称与签约信息' }}<template v-if="formattedAmount"> · {{ currencySymbol(draft.content.currency) }}{{ formattedAmount }}</template></span></summary>
    <div class="mw-editable-title">
      <div class="contract-fact-caption"><span>合同名称</span>
        <ContractConfirm label="合同标题" show-label :confirmed="verified('title')" :disabled="disabled || !draft.title.trim()" @toggle="toggleConfirmation('title')" />
      </div>
      <Pencil class="contract-title-pencil" aria-hidden="true" />
      <input :value="draft.title" aria-label="合同标题" maxlength="200" :disabled="disabled" placeholder="填写项目与合同名称" @input="text('title', inputValue($event))" />
    </div>
    <div class="mw-fact-grid">
      <div v-for="fact in facts.filter(item => item.id !== 'title')" :key="fact.id" class="contract-field">
        <div class="contract-fact-caption"><span>{{ fact.label }}</span>
          <ContractConfirm :label="fact.label" :confirmed="verified(fact.id)" :disabled="disabled || !draft[fact.id].trim() && !(fact.id === 'number' && draft.noNumber)" @toggle="toggleConfirmation(fact.id)" />
        </div>
        <input :value="draft[fact.id]" :aria-label="fact.label" :maxlength="fact.length" :disabled="disabled || fact.id === 'number' && draft.noNumber" :placeholder="'填写' + fact.label" @input="text(fact.id, inputValue($event))" />
      </div>
      <div class="contract-field">
        <div class="contract-fact-caption"><span>签订日期</span>
          <ContractConfirm label="签订日期" :confirmed="verified('signedOn')" :disabled="disabled || !draft.lifecycle.signedOn" @toggle="toggleConfirmation('signedOn')" />
        </div>
        <ElDatePicker :model-value="draft.lifecycle.signedOn" value-format="YYYY-MM-DD" aria-label="签订日期" placeholder="待核对" :disabled="disabled" @update:model-value="signed" />
      </div>
    </div>
    <div class="mw-amount-line">
      <div><span>合同总额</span><strong>
        <small>{{ currencySymbol(draft.content.currency) }}</small>
        <input class="contract-amount-input" :style="{ width: Math.max(7, (formattedAmount || '').length) + .5 + 'ch' }" :value="editingAmount ? draft.content.amount ?? '' : formattedAmount ?? ''" aria-label="总金额" maxlength="29" placeholder="待核对" :disabled="disabled" @focus="editingAmount = true" @blur="editingAmount = false" @input="content('amount', inputValue($event))" />

      </strong></div>
        <ContractConfirm label="金额与币种" show-label :confirmed="verified('amount')" :disabled="disabled || !draft.content.amount || !draft.content.currency" @toggle="toggleConfirmation('amount')" />
      <ContractSourceLink v-if="draft.content.amountSource" class="mw-source" :source="draft.content.amountSource" :quote="evidence.find(item => item.field === 'amount')?.quote" :disabled="!canOpenSource" compact @open="openSource" />
    </div>
    <details class="contract-registration-options">
      <summary>更多登记信息</summary>
      <div class="contract-working-grid">
        <ElCheckbox :model-value="draft.noNumber" :disabled="disabled" @update:model-value="value => update({ ...changedFact('number'), noNumber: !!value })">原件无编号</ElCheckbox>
        <div class="contract-field"><span class="contract-field-label">币种</span>
          <ElSelect :model-value="draft.content.currency ?? ''" clearable :value-on-clear="''" aria-label="币种" placeholder="选择币种" :disabled="disabled" @update:model-value="value => content('currency', value)">
            <ElOption v-for="item in contractCurrencies" :key="item.value" :value="item.value" :label="item.label" />
            <ElOption v-if="draft.content.currency && !contractCurrencies.some(item => item.value === draft.content.currency)" :value="draft.content.currency" :label="'其他币种（' + draft.content.currency + '）'" />
          </ElSelect>
        </div>
        <div class="contract-field"><span class="contract-field-label">我方身份
          <ContractConfirm label="我方身份" :confirmed="verified('ourSide')" :disabled="disabled || !draft.ourSide" @toggle="toggleConfirmation('ourSide')" />
        </span><ElSelect :model-value="draft.ourSide" clearable aria-label="我方身份" placeholder="请选择" :disabled="disabled" @update:model-value="value => update({ ...changedFact('ourSide'), ourSide: value === 'A' || value === 'B' ? value : null })">
          <ElOption value="A" label="我方是甲方" /><ElOption value="B" label="我方是乙方" />
        </ElSelect></div>
      </div>
    </details>


    <details v-if="evidence.length || draft.signedSource || draft.content.amountSource" class="contract-evidence">
      <summary>查看原文出处</summary>
      <ul v-if="evidence.length">
        <li v-for="item in evidence" :key="item.field + item.source + item.quote">
          <span>{{ labels[item.field] || item.field }}</span>
          <ContractSourceLink :source="item.source" :quote="item.quote" :disabled="!canOpenSource" @open="openSource" />
          <p>{{ item.quote }}</p>
        </li>
      </ul>
      <p v-if="draft.signedSource && !evidence.some(item => item.field === 'signedOn')">签订日期
        <ContractSourceLink :source="draft.signedSource" :disabled="!canOpenSource" @open="openSource" />
      </p>
      <p v-if="draft.content.amountSource && !evidence.some(item => item.field === 'amount')">总金额
        <ContractSourceLink :source="draft.content.amountSource" :disabled="!canOpenSource" @open="openSource" />
      </p>
    </details>
    </details>

    <section v-show="activePanel === 'identity'" class="mw-next-checks contract-next-checks" data-review-section="pending" tabindex="-1">
      <div v-if="pendingCount || customerPending" class="mw-next-heading"><CircleAlert aria-hidden="true" /><strong>需要你核对</strong><span class="mw-next-counter">{{ pendingCount + (customerPending ? 1 : 0) }} 项</span></div>
      <slot name="customer" />
      <ContractVerificationList :groups="pendingItems" :disabled="disabled || scheduling" :can-open-source="canOpenSource" compact
        :editing-id="editingActual && actualPlacement === 'identity' ? editingActual.group + '-' + editingActual.index : undefined"
        @edit="editPending" @open-source="openSource">
        <template #editor><ContractActualEditor v-if="actualEditorProps" :key="editingActual?.group + '-' + editingActual?.index" v-bind="actualEditorProps" @close="editingActual = undefined" @save="applyActual" @clear="applyActual(null)" /></template>
      </ContractVerificationList>
    <details v-if="lastImpact" v-show="activePanel === 'identity'" class="contract-recalculation" aria-label="验收补录重算结果" aria-live="polite">
      <summary>已按实际验收日 {{ lastImpact.date }} 重算相关期限</summary>
      <small v-if="scheduling">正在重算付款和质保期限…</small>
      <dl v-else>
        <template v-for="({ group, row }, index) in lastImpact.rows" :key="index">
          <dt>{{ row.text }}</dt><dd>{{ draft.content[group].find(item => item.text === row.text && item.due === row.due
            && item.source === row.source)?.plannedOn || '仍待核对' }}</dd>
        </template>
      </dl>
    </details>
    </section>

    <section v-show="activePanel === 'technical'" class="contract-section contract-key-details">
      <div class="contract-field">
        <span class="contract-field-label">这份合同要交付什么
          <ContractConfirm label="主要事项" :confirmed="verified('summary')" :disabled="disabled || !draft.content.summary?.trim()"
            @toggle="toggleConfirmation('summary')" />
          <ContractSourceLink v-if="draft.content.technicalSource" :source="draft.content.technicalSource" :disabled="!canOpenSource" @open="openSource" />
        </span>
        <ElInput v-if="editingSummary" :model-value="draft.content.summary ?? ''" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" aria-label="主要事项"
          :maxlength="4000" placeholder="分点写明要交付或完成的工作" :disabled="disabled"
          @update:model-value="value => content('summary', value)" />
        <ContractArticle v-else-if="draft.content.summary" :text="draft.content.summary" ordered />
        <p v-else class="chat-muted">暂未提取到主要事项，可点击编辑补充。</p>
        <ElButton class="contract-edit-summary" text size="small" :icon="editingSummary ? Check : EditPen" :disabled="disabled" :aria-expanded="editingSummary" @click="editingSummary = !editingSummary">{{ editingSummary ? '完成编辑' : '修改主要事项' }}</ElButton>
      </div>
    </section>
    <details v-show="activePanel === 'technical'" class="contract-section contract-technical-details" data-review-section="technical" tabindex="-1">
      <summary>详细技术条款与交货周期</summary>
      <section v-for="article in articles" :key="article.field" class="contract-article-panel">
        <header class="contract-article-heading">
          <h4>{{ article.label }}</h4>
          <ContractConfirm :label="article.label" :confirmed="verified(article.field)"
            :disabled="disabled || !draft.content[article.field]?.trim()" @toggle="toggleConfirmation(article.field)" />
          <ElButton text size="small" :icon="EditPen" :disabled="disabled" @click="editArticle(article)">编辑摘录</ElButton>
        </header>
        <ContractArticle v-if="draft.content[article.field]" :text="draft.content[article.field] || ''"
          :source="article.field === 'technicalExcerpt' ? draft.content.technicalSource : deliverySource"
          :can-open-source="canOpenSource" @open="page => emit('openSource', page)" />
        <p v-else class="chat-muted">原文中暂未提取{{ article.label }}。</p>
      </section>
    </details>
    <AdminDialog :model-value="!!editingArticle" :title="'编辑' + (editingArticle?.label || '')" width="min(640px, 92vw)"
      class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" append-to-body align-center
      @close="editingArticle = undefined">
      <ElInput v-if="editingArticle" v-model="articleText" type="textarea" :autosize="{ minRows: 6, maxRows: 18 }"
        :aria-label="editingArticle.label" :maxlength="editingArticle.max" />
      <template #footer>
        <ElButton @click="editingArticle = undefined">取消</ElButton>
        <ElButton type="primary" :disabled="disabled || !editingArticle"
          @click="editingArticle && content(editingArticle.field, articleText); editingArticle = undefined">应用</ElButton>
      </template>
    </AdminDialog>

    <section v-show="activePanel === 'timing'" class="contract-section contract-payment-summary">
      <div class="mw-payment-summary"><span>合同金额<strong>{{ currencySymbol(draft.content.currency) }}{{ formattedAmount || '待核对' }}</strong></span>
        <ElButton text size="small" :disabled="disabled" @click="paymentEditing = !paymentEditing">{{ paymentEditing ? '收起编辑' : '编辑付款安排' }}</ElButton>
      </div>
      <div class="contract-payment-source"><ContractSourceLink v-if="draft.content.payments.find(row => row.source)?.source" :source="draft.content.payments.find(row => row.source)?.source || ''" :disabled="!canOpenSource" @open="openSource" /></div>
      <div v-for="(row, index) in draft.content.payments" :key="index" class="mw-payment-item">
        <span v-if="paymentShare(row.text)" class="mw-payment-share">{{ paymentShare(row.text) }}<small>%</small></span>
        <div><strong>{{ paymentLabel(row.text) || '付款阶段待补' }}</strong><small>{{ row.due || '付款条件待补' }}</small></div>
        <b v-if="referencePaymentAmount(draft.content.amount, paymentShare(row.text))" class="contract-payment-amount" title="按合同总额和原文比例计算的参考金额，以付款条款为准">{{ currencySymbol(draft.content.currency) }}{{ referencePaymentAmount(draft.content.amount, paymentShare(row.text)) }}</b>
        <ContractConfirm :label="row.text || '付款安排'" :confirmed="verified(rowConfirmation('payments', row))" :disabled="disabled || !row.text.trim()" @toggle="toggleConfirmation(rowConfirmation('payments', row))" />
      </div>
      <p v-if="!draft.content.payments.length" class="chat-muted">原文中未识别到可填入的付款安排。</p>
    </section>
    <section v-for="group in groups" v-show="activePanel === 'timing' && (group.key !== 'payments' || paymentEditing)" :key="group.key" class="contract-section contract-schedule" :data-review-section="group.key" tabindex="-1">
      <div class="contract-schedule-title">
        <h4>{{ group.label }}</h4>
        <ElButton plain size="small" :icon="Plus" :disabled="disabled" @click="addRow(group.key)">添加一项</ElButton>
      </div>
      <div v-if="draft.content[group.key].length" class="contract-schedule-scroll">
        <table class="contract-schedule-table" :aria-label="group.label">
          <thead><tr><th>{{ group.key === 'milestones' ? '节点名称' : '付款阶段' }}</th><th>约定截止日</th><th>实际日期</th></tr></thead>
          <tbody>
            <tr v-if="group.key === 'milestones' && draft.lifecycle.signedOn"><td>合同签订</td><td>{{ draft.lifecycle.signedOn }}</td><td>{{ verified('signedOn') ? draft.lifecycle.signedOn : '待核对签订日期' }}</td></tr>
            <template v-for="(row, index) in draft.content[group.key]" :key="index"><tr>
              <td>
                <div class="contract-schedule-name">
                  <ElInput v-if="isEditingSchedule(group.key, index)" :model-value="row.text" :maxlength="1000" size="small" :aria-label="`${group.label}第 ${index + 1} 项`"
                    placeholder="填写名称" :disabled="disabled" @update:model-value="value => setRow(group.key, index, { text: value })"
                    @change="emit('scheduleChange')" />
                  <strong v-else>{{ row.text || '待填名称' }}</strong>
                  <ContractConfirm :label="row.text || group.label" :confirmed="verified(rowConfirmation(group.key, row))"
                    :disabled="disabled || !row.text.trim()" @toggle="toggleConfirmation(rowConfirmation(group.key, row))" />
                  <ElButton v-if="isEditingSchedule(group.key, index)" :icon="Delete" text type="danger" size="small" :disabled="disabled" aria-label="删除节点" @click="deleteRow(group.key, index)" />
                  <ElButton :icon="isEditingSchedule(group.key, index) ? Check : EditPen" text size="small" :disabled="disabled"
                    :aria-label="`${isEditingSchedule(group.key, index) ? '完成编辑' : '编辑'}${row.text || group.label}`"
                    @click="toggleSchedule(group.key, index)" />
                </div>
                <details v-if="row.source" class="contract-evidence contract-row-source"><summary>原文依据</summary><ContractSourceLink :source="row.source" :disabled="!canOpenSource" @open="openSource" /></details>
              </td>
              <td>
                <ContractScheduleDate v-if="isEditingSchedule(group.key, index)" :row="row" :disabled="disabled" :calculating="scheduling"
                  @agreed="value => setAgreedDate(group.key, index, value)"
                  @extend="value => setRow(group.key, index, { extensionMonths: value, expectedOn: null }, true)" />
                <template v-else>
                  <strong v-if="row.plannedOn" class="contract-date-value">{{ row.plannedOn }}</strong>
                  <span v-else class="chat-muted">{{ row.due?.includes('工作日') ? '按工作日核对' : row.due ? '待确认起算日' : '待补' }}</span>
                  <small v-if="row.due && row.due !== row.plannedOn" class="chat-muted">{{ row.due }}</small>
                  <small v-if="row.expectedOn">预计 {{ row.expectedOn }}</small>
                </template>
              </td>
              <td>
                <ElButton link type="primary" :icon="EditPen" :disabled="disabled || scheduling || !row.text.trim()"
                  :aria-label="`${row.actualOn ? '修改' : '补录'}${row.text}的实际记录`"
                  @click="editActual({ group: group.key, index, row })">{{ row.actualOn || '补录实际日期' }}</ElButton>
                <small v-if="timing[group.key][index]" :class="{
                  'contract-pending': timing[group.key][index]?.tone === 'warning',
                  'contract-verified': timing[group.key][index]?.tone === 'success',
                  'chat-muted': timing[group.key][index]?.tone === 'info',
                }">{{ timing[group.key][index]?.text }}</small>
                <details v-if="row.actualSource && row.actualSource !== '经办人确认'" class="contract-evidence">
                  <summary>实际日期依据</summary>
                  <ContractSourceLink v-if="/^第\s*[0-9]+\s*页/.test(row.actualSource)" :source="row.actualSource"
                    :disabled="!canOpenSource" @open="openSource" />
                  <p>{{ evidenceText(row.actualSource) }}</p>
                </details>
                <small v-if="contractDateDeviation(row)">{{ contractDateDeviation(row) }}</small>
              </td>
            </tr><tr v-if="actualEditorProps && actualPlacement === 'timing' && editingActual?.group === group.key && editingActual.index === index" class="contract-node-editor"><td colspan="3">
              <ContractActualEditor :key="group.key + '-' + index" v-bind="actualEditorProps" @close="editingActual = undefined" @save="applyActual" @clear="applyActual(null)" />
            </td></tr></template>
          </tbody>
        </table>
      </div>
      <small v-else class="chat-muted">原文中未识别到可填入的{{ group.key === 'milestones' ? '节点' : '付款阶段' }}。</small>
      <p v-if="group.key === 'milestones'" class="contract-panel-note">补充实际验收日后，相关付款和质保到期日会自动重算。</p>
    </section>

    <details v-show="activePanel === 'identity'" class="contract-section" data-review-section="fulfillment" tabindex="-1">
      <summary>履约状态 <span class="contract-section-note">{{ fulfillmentLabels[draft.lifecycle.status || 'UNRECORDED'] }}</span></summary>
      <div class="contract-working-actions contract-fulfillment-fields">
        <ContractConfirm label="履约状态" :confirmed="verified('fulfillment')" :disabled="disabled || draft.lifecycle.status === 'UNRECORDED'"
          @toggle="toggleConfirmation('fulfillment')" />
        <ElSelect :model-value="draft.lifecycle.status || 'UNRECORDED'" aria-label="履约状态" :disabled="disabled" @change="status">
          <ElOption value="UNRECORDED" :label="fulfillmentLabels.UNRECORDED" />
          <ElOption v-for="option in contractFulfillmentOptions" :key="option" :value="option" :label="fulfillmentLabels[option]" />
        </ElSelect>
        <ElDatePicker v-if="draft.lifecycle.status && draft.lifecycle.status !== 'UNRECORDED'" :model-value="draft.lifecycle.effectiveOn"
          value-format="YYYY-MM-DD" placeholder="状态生效日期（选填）" :disabled="disabled"
          @update:model-value="value => update({ ...changedFact('fulfillment'), lifecycle: { ...draft.lifecycle, effectiveOn: typeof value === 'string' ? value : null } })" />
        <ElButton v-if="draft.fulfillment && draft.lifecycle.status !== draft.fulfillment.status" size="small"
          :disabled="disabled" @click="useSuggestion">采用建议：{{ fulfillmentLabels[draft.fulfillment.status] }}</ElButton>
      </div>
      <ElInput v-if="isClosingContract(draft.lifecycle.status)" :model-value="draft.lifecycle.note ?? ''" type="textarea" :maxlength="500"
        aria-label="完结或终止依据" placeholder="填写验收、结算或终止依据" :disabled="disabled"
        @update:model-value="value => update({ ...changedFact('fulfillment'), lifecycle: { ...draft.lifecycle, note: value } })" />
      <p v-if="isClosingContract(draft.lifecycle.status) && !draft.lifecycle.note?.trim()" class="contract-pending">依据待补，登记时按待补录状态保存。</p>
      <details v-if="draft.fulfillment" class="contract-evidence">
        <summary>查看履约建议原文</summary>
        <ContractSourceLink :source="draft.fulfillment.source" :disabled="!canOpenSource" @open="openSource" />
        <p>{{ draft.fulfillment.quote }}</p>
      </details>
    </details>

    <slot name="actions" />
  </section>
  <div class="contract-read-disclosure"><button type="button" class="mw-icon-button" aria-label="复制回复" @click="copyReply"><Copy aria-hidden="true" /></button><slot name="recognition" /></div>

</template>
