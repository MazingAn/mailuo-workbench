<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElButton, ElTabPane, ElTabs, ElTag } from 'element-plus'
import { FolderOpened } from '@element-plus/icons-vue'
import type { IntakeDraft } from '../../api/contract-intake'
import type { FollowUpPlan } from '../../api/contract-follow-up'
import { contractDateDeviation, fulfillmentLabels, fulfillmentTag } from '../../application/contract-intake'
import ContractArticle from './ContractArticle.vue'
import ContractSourceLink from './ContractSourceLink.vue'
import ContractProjectProgress from './ContractProjectProgress.vue'
import { formatContractAmount } from './contract-presentation'

const props = defineProps<{ record: IntakeDraft; materialStatus: string; openingOriginal: boolean; currentPlan?: FollowUpPlan }>()
const emit = defineEmits<{ openOriginal: [page?: number]; editActual: [nodeId: string]; projectOpened: [] }>()
const tab = ref('overview')
const status = computed(() => props.record.contract.fulfillmentStatus ?? 'UNRECORDED')
const canOpen = computed(() => props.record.contract.canOpenOriginal && !!props.record.filename)
const schedules = computed(() => [
  { name: 'payments', title: '付款安排', rows: props.record.intake?.payments ?? [] },
  { name: 'milestones', title: '时间节点与验收', rows: props.record.intake?.milestones ?? [] },
].map(group => {
  const nodes=props.currentPlan?.nodes.filter(node=>node.kind===(group.name==='payments'?'PAYMENT':'DELIVERY'))
  const rows=group.rows.map((row,index)=>{
    const node=nodes?.[index]
    if(!node||node.label!==row.text||node.dueRule!==row.due)return {...row,trackingOn:null,deadlineChange:null,editId:null}
    return {...row,plannedOn:node.agreedOn===undefined?row.plannedOn:node.agreedOn,
      trackingOn:node.plannedOn!==node.agreedOn?node.plannedOn:null,
      actualOn:node.actualOn,actualSource:node.actualSource,expectedOn:node.expectedOn,
      deadlineChange:node.deadlineChange,editId:node.canEditActual && node.state !== 'STOPPED' ? node.id : null}
  })
  return {...group,rows,hasExpected:rows.some(row=>row.expectedOn)}
}))
</script>

<template>
  <article class="contract-record-detail" aria-label="合同详情">
    <dl class="record-highlights">
      <div>
        <dt>合同金额</dt>
        <dd v-if="record.amount" class="record-money">
          <strong>{{ formatContractAmount(record.amount) }}</strong><small v-if="record.currency">{{ record.currency }}</small>
        </dd>
        <dd v-else class="record-empty">未登记</dd>
        <div v-if="record.amountSource" class="record-amount-source">出处
          <ContractSourceLink :source="record.amountSource" :disabled="!canOpen" @open="page => emit('openOriginal', page)" />
        </div>
      </div>
      <div><dt>履约状态</dt><dd><ElTag effect="light" :type="fulfillmentTag(status)">{{ fulfillmentLabels[status] }}</ElTag></dd></div>
      <div><dt>签署日期</dt><dd :class="{ 'record-empty': !record.contract.signedOn }">{{ record.contract.signedOn || '未登记' }}</dd></div>
    </dl>
    <slot name="followUp" />
    <ContractProjectProgress :contract-id="record.contract.id" @opened="emit('projectOpened')" />
    <dl class="record-parties">
      <div><dt>甲方<span v-if="record.intake?.ourSide === 'A'"> · 我方</span></dt><dd>{{ record.intake?.partyA || '未登记' }}</dd></div>
      <div><dt>乙方<span v-if="record.intake?.ourSide === 'B'"> · 我方</span></dt><dd>{{ record.intake?.partyB || '未登记' }}</dd></div>
    </dl>
    <div class="record-material">
      <div>
        <span>合同原件</span><strong>{{ record.filename || '未上传原件' }}</strong>
        <small>材料状态 · {{ materialStatus || '未登记' }}</small>
      </div>
      <ElButton v-if="canOpen" plain :icon="FolderOpened" :loading="openingOriginal" @click="emit('openOriginal')">打开原件</ElButton>
    </div>
    <ElTabs v-model="tab" class="record-tabs" aria-label="合同内容">
      <ElTabPane name="overview" label="合同事项">
        <section><h3>主要事项</h3>
          <ContractArticle v-if="record.intake?.summary" :text="record.intake.summary" ordered />
          <p v-else class="record-empty">未登记主要事项</p>
        </section>
        <section><h3>交货周期</h3>
          <ContractArticle v-if="record.intake?.deliveryCycle" :text="record.intake.deliveryCycle" />
          <p v-else class="record-empty">未登记交货周期</p>
        </section>
        <section><h3>服务内容与技术要求</h3>
          <details v-if="record.technicalExcerpt">
            <summary>查看技术条款</summary>
            <ContractArticle :text="record.technicalExcerpt" :source="record.technicalSource" :can-open-source="canOpen"
              @open="page => emit('openOriginal', page)" />
          </details>
          <p v-else class="record-empty">未登记技术条款</p>
        </section>
      </ElTabPane>
      <ElTabPane v-for="group in schedules" :key="group.name" :name="group.name" :label="group.title">
        <template #label>{{ group.title }}<span v-if="group.rows.length" class="record-count">{{ group.rows.length }}</span></template>
        <p v-if="!group.rows.length" class="record-empty">未登记{{ group.title }}</p>
        <ol v-else class="record-clauses">
          <li v-for="(row, index) in group.rows" :key="index">
            <h3>{{ row.text }}</h3><p v-if="row.due">{{ row.due }}</p>
            <dl class="record-dates" :class="{ 'has-expected': group.hasExpected }">
              <div><dt>{{row.deadlineChange?'按实际验收重算':'约定日期'}}</dt><dd>{{ row.plannedOn || '待定' }}</dd></div>
              <div v-if="row.trackingOn"><dt>跟进计划</dt><dd>{{ row.trackingOn }}</dd></div>
              <div v-if="group.hasExpected"><dt>预计日期</dt><dd>{{ row.expectedOn || '—' }}</dd></div>
              <div><dt>实际日期</dt><dd>{{ row.actualOn || '待补填' }}</dd></div>
            </dl>
            <p v-if="row.deadlineChange" class="record-recalculation">原约定 {{row.deadlineChange.originalOn||'按条款待定'}} · 按实际验收日 {{row.deadlineChange.acceptanceOn}} 重算</p>
            <ElButton v-if="row.editId" link type="primary" @click="emit('editActual', row.editId)">{{ row.actualOn ? '核对实际记录' : '补录实际日期' }}</ElButton>
            <small v-if="contractDateDeviation(row)">{{ contractDateDeviation(row) }}</small>
            <details v-if="row.source || row.actualSource || row.deadlineChange?.acceptanceEvidence">
              <summary>查看依据</summary>
              <div v-if="row.source">条款出处 · <ContractSourceLink :source="row.source" :disabled="!canOpen" @open="page => emit('openOriginal', page)" /></div>
              <div v-if="row.actualSource">实际依据 · {{ row.actualSource }}</div>
              <div v-if="row.deadlineChange?.acceptanceEvidence">验收依据 · {{row.deadlineChange.acceptanceEvidence}}</div>
            </details>
          </li>
        </ol>
      </ElTabPane>
    </ElTabs>
  </article>
</template>

<style scoped>
.contract-record-detail { display: grid; gap: var(--space-3); color: var(--text); overflow-wrap: anywhere; line-height: 1.55; }
.contract-record-detail :is(h3, p, dl, dd) { margin: 0; }
.contract-record-detail dt, .record-empty, .record-amount-source, .record-material :is(span, small) { color: var(--muted); font-size: 12px; }
.record-highlights { display: grid; grid-template-columns: minmax(0, 1.45fr) minmax(96px, 1fr) minmax(100px, 1fr); gap: var(--space-4); padding: 10px var(--space-4); background: var(--brand-soft); border-radius: 8px; }
.record-highlights dd { margin-top: 4px; font-size: 15px; font-weight: 550; font-variant-numeric: tabular-nums; }
.record-highlights .record-empty { font-size: 13px; font-weight: 400; }
.record-money { display: flex; flex-wrap: wrap; align-items: baseline; gap: 1px 6px; }
.record-money strong { font-size: 22px; color: var(--brand); line-height: 1.25; }
.record-money small { font-weight: 500; font-size: 12px; }
.record-amount-source { margin-top: 4px; }
.record-amount-source :deep(.el-button) { font-size: inherit; }
.record-parties, .record-dates { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-3) var(--space-6); }
.record-parties > div { display: flex; flex-wrap: wrap; align-items: baseline; gap: 0 8px; }
.record-parties dd { font-weight: 550; }
.record-material { display: flex; gap: var(--space-3); align-items: center; justify-content: space-between; border-top: 1px solid var(--line); padding-top: 8px; }
.record-material > div { display: flex; flex-wrap: wrap; gap: 2px 10px; align-items: baseline; }
.record-material strong { font-size: 13px; font-weight: 500; }
.record-material .el-button { flex: none; }
.record-tabs { min-width: 0; }
.record-count { margin-inline-start: 5px; font-size: 11px; color: var(--muted); }
.record-tabs :deep(.el-tabs__item) { padding-inline: 14px; }
.record-tabs section + section, .record-clauses li + li { border-top: 1px solid var(--line); padding-top: var(--space-3); margin-top: var(--space-3); }
.record-tabs h3 { font-size: 15px; margin-bottom: 5px; font-weight: 600; }
.record-tabs details { margin-top: 6px; }
.record-tabs summary { cursor: pointer; width: fit-content; color: var(--brand); font-size: 13px; }
.record-tabs details[open] > summary { margin-bottom: 7px; }
.record-clauses { padding-inline-start: 24px; margin: 0; }
.record-clauses li { padding-inline-start: 4px; }
.record-clauses li::marker { font-variant-numeric: tabular-nums; font-size: 13px; color: var(--muted); }
.record-clauses p { font-size: 13px; }
.contract-record-detail .record-dates { grid-template-columns: repeat(2, minmax(0, 110px)); gap: 6px var(--space-4); margin-block: 8px 4px; }
.contract-record-detail .record-dates.has-expected { grid-template-columns: repeat(3, minmax(0, 110px)); }
.record-dates dd { font-size: 13px; font-variant-numeric: tabular-nums; }
@media (max-width: 550px) {
  .record-highlights { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-3); }
  .record-highlights > div:first-child { grid-column: 1 / -1; }
  .record-parties { grid-template-columns: 1fr; }
  .record-tabs :deep(.el-tabs__item) { padding-inline: 8px; }
}
</style>
