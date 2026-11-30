<script setup lang="ts">
import { computed } from 'vue'
import { Check, Right } from '@element-plus/icons-vue'
import { ElButton, ElIcon } from 'element-plus'
import type { ContractDraftChange } from '../../api/contract-intake'
import type { ContractReview } from '../../application/contract-intake'
import { contractChangeLabel, inspectContractChanges } from '../../application/contract-draft-changes'
import ContractSourceLink from './ContractSourceLink.vue'

const props = defineProps<{ changes: ContractDraftChange[]; review?: ContractReview; disabled?: boolean; canOpenSource?: boolean }>()
const emit = defineEmits<{ apply: []; openSource: [page?: number, trigger?: HTMLElement] }>()
const state = computed(() => props.review ? inspectContractChanges(props.review, props.changes) : 'archived')

function calculatedDate(change: ContractDraftChange) {
  if (state.value !== 'applied' || !change.group || change.field !== 'due') return null
  const row = props.review?.content[change.group][change.row - 1]
  return row?.expectedOn || row?.plannedOn || null
}
</script>

<template>
  <section class="contract-draft-change" :data-state="state" aria-label="草稿变更">
    <header><ElIcon v-if="state === 'applied'"><Check /></ElIcon>
      <strong>{{ state === 'applied' ? '已应用到草稿' : '草稿变更' }}</strong>
    </header>
    <ul>
      <li v-for="(change, index) in changes" :key="index">
        <strong>{{ contractChangeLabel(change) }}</strong>
        <div><span>{{ change.before || '未填写' }}</span><ElIcon><Right /></ElIcon><b>{{ change.after }}</b></div>
        <small v-if="calculatedDate(change)">重算日期 {{ calculatedDate(change) }}</small>
        <details v-if="change.group && change.originalSource && canOpenSource" class="contract-evidence">
          <summary>原约定出处</summary>
          <ContractSourceLink :source="change.originalSource" @open="(page, trigger) => emit('openSource', page, trigger)" />
        </details>
      </li>
    </ul>
    <small v-if="state === 'conflict'">相关字段已变化，请基于当前草稿重新提出修改。</small>
    <ElButton v-if="state === 'ready'" size="small" type="primary" plain :disabled="disabled" @click="emit('apply')">应用到草稿</ElButton>
  </section>
</template>

<style scoped>
.contract-draft-change { display: grid; justify-items: start; gap: var(--space-2); margin-block: var(--space-2) 3px; padding: 10px var(--space-3);
  border: 1px solid var(--el-border-color-light); border-radius: 10px; background: var(--el-fill-color-lighter); font-size: 13px; }
.contract-draft-change header { display: flex; align-items: center; gap: 6px; }
.contract-draft-change[data-state='ready'] header { color: var(--contract-warning-text); }
.contract-draft-change[data-state='applied'] header { color: var(--el-color-success-dark-2); }
ul { display: grid; width: 100%; gap: 7px; list-style: none; margin: 0; padding: 0; }
li > div { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); gap: var(--space-2);
  align-items: start; margin-top: var(--space-1); overflow-wrap: anywhere; white-space: pre-wrap; }
li span, small { color: var(--el-text-color-secondary); }
li b { font-weight: 550; }
</style>
