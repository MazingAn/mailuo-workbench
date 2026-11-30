<script setup lang="ts">
import { ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { IntakeContent } from '../../api/contract-intake'
import { contractCurrencies } from './contract-presentation'
import IntakeClauses from './IntakeClauses.vue'

defineProps<{ requireSummary: boolean; detailsOnly?: boolean }>()
const content = defineModel<IntakeContent>({ required: true })
</script>

<template>
  <section class="intake-panel" aria-label="摘要与服务内容">
    <h2>{{ detailsOnly ? '服务内容' : '摘要与服务内容' }}</h2>
    <ElFormItem v-if="!detailsOnly" label="合同摘要" :required="requireSummary">
      <ElInput v-model="content.summary" type="textarea" :autosize="{ minRows: 2, maxRows: 7 }" :maxlength="4000"
        placeholder="概括签约事项、主要服务或交付目标" />
    </ElFormItem>
    <div class="intake-grid intake-text-grid">
      <ElFormItem label="服务内容与技术要求">
        <ElInput v-model="content.technicalExcerpt" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" :maxlength="12000"
          placeholder="记录服务范围、技术指标和验收要求" />
      </ElFormItem>
      <details><summary>技术条款出处</summary><ElInput v-model="content.technicalSource" :maxlength="240" placeholder="例如第 3 条或第 5 页" /></details>
    </div>
  </section>

  <section class="intake-panel" aria-label="时间节点与验收">
    <IntakeClauses v-model="content.milestones" title="时间节点与验收" text-label="事项" due-hint="例如生效后 15 日内" />
  </section>

  <section class="intake-panel" aria-label="财务与交货">
    <h2>{{ detailsOnly ? '付款与交货' : '财务与交货' }}</h2>
    <div v-if="!detailsOnly" class="intake-grid intake-finance">
      <ElFormItem label="合同金额"><ElInput v-model="content.amount" placeholder="例如 128600.00" :maxlength="29" /></ElFormItem>
      <ElFormItem label="币种"><ElSelect v-model="content.currency" clearable :value-on-clear="''" placeholder="选择币种" aria-label="币种">
        <ElOption v-for="item in contractCurrencies" :key="item.value" :value="item.value" :label="item.label" />
        <ElOption v-if="content.currency && !contractCurrencies.some(item => item.value === content.currency)" :value="content.currency" :label="'其他币种（' + content.currency + '）'" />
      </ElSelect></ElFormItem>
      <details><summary>价款出处</summary><ElInput v-model="content.amountSource" :maxlength="240" placeholder="例如第 2 条" /></details>
    </div>
    <IntakeClauses v-model="content.payments" title="付款安排" text-label="付款约定" due-hint="例如验收合格后 30 日内" />
    <ElFormItem class="intake-delivery" label="交货周期">
      <ElInput v-model="content.deliveryCycle" type="textarea" :autosize="{ minRows: 2, maxRows: 6 }" :maxlength="4000"
        placeholder="记录起算条件、交货期限或分批交货约定" />
    </ElFormItem>
  </section>
</template>
