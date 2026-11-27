<script setup lang="ts">
import { computed } from 'vue'
import { RefreshRight } from '@element-plus/icons-vue'
import { ElButton, ElProgress } from 'element-plus'
import type { ContractExtractionProgress } from '../../api/contract-intake'

const props = defineProps<{ value: ContractExtractionProgress; canRetry: boolean; busy: boolean; retrying: number[]; localOnly?: boolean }>()
const emit = defineEmits<{ retry: [pages: number[]] }>()
const blankPages = computed(() => props.value.blankPages ?? [])
const reviewPages = computed(() => (props.value.reviewPages ?? []).filter(page => !props.value.failedPages.includes(page)))
const percent = computed(() => props.value.totalPages
  ? Math.min(100, Math.round(100 * (props.value.recognizedPages + blankPages.value.length) / props.value.totalPages)) : 0)
const status = computed(() => {
  const value = props.value
  if (value.phase === 'agent') return `Harness 正在提取第 ${value.batch} / ${value.totalBatches} 批`
  if (value.phase === 'vision') return `正在查看原件第 ${value.batchPages.join('、')} 页（${value.batch} / ${value.totalBatches}）`
  if (value.phase === 'ocr') return `OCR 正在处理第 ${value.batch} / ${value.totalBatches} 批`
  if (props.retrying.length) return `正在重试 ${props.retrying.length} 页`
  if (value.phase === 'reading') return value.totalPages ? '正在读取页面文字层' : '正在读取合同原件'
  return value.failedPages.length ? '本轮结束，仍有页面未识别' : '本轮识别完成'
})
</script>

<template>
  <section class="chat-extraction-status" aria-label="合同识别进度">
    <div class="chat-extraction-heading" role="status" aria-live="polite">
      <span>{{ status }}</span>
      <strong v-if="value.totalPages">已识别 {{ value.recognizedPages }} 页 · 共 {{ value.totalPages }} 页</strong>
    </div>
    <ElProgress v-if="value.totalPages" :percentage="percent" :show-text="false" :stroke-width="6"
      aria-label="已识别页数" />
    <small v-if="(value.phase === 'ocr' || value.phase === 'agent') && value.batchPages.length" class="chat-muted">
      本批处理第 {{ value.batchPages.join('、') }} 页
    </small>
    <small v-if="blankPages.length" class="chat-muted">疑似空白页 · 第 {{ blankPages.join('、') }} 页</small>
    <small v-if="value.reviewedPages?.length && !localOnly" class="chat-muted">已用原图复核 · 第 {{ value.reviewedPages.join('、') }} 页</small>
    <details v-if="value.failedPages.length" class="chat-extraction-failures" open>
      <summary>未识别 {{ value.failedPages.length }} 页</summary>
      <div v-if="canRetry" class="chat-extraction-pages">
        <ElButton v-for="page in value.failedPages" :key="page" size="small" plain :icon="RefreshRight"
          :disabled="busy" :loading="retrying.length === 1 && retrying[0] === page"
          @click="emit('retry', [page])">重试第 {{ page }} 页</ElButton>
      </div>
      <p v-else class="chat-muted chat-extraction-pages">第 {{ value.failedPages.join('、') }} 页</p>
      <ElButton v-if="canRetry && value.failedPages.length > 1" size="small" text :disabled="busy"
        @click="emit('retry', value.failedPages)">重试全部未识别页</ElButton>
    </details>
    <details v-if="reviewPages.length && value.phase === 'complete'" class="chat-extraction-failures">
      <summary>{{ localOnly ? '建议对照原件' : '待视觉复核' }} {{ reviewPages.length }} 页</summary>
      <p v-if="localOnly" class="chat-muted chat-extraction-pages">第 {{ reviewPages.join('、') }} 页</p>
      <div v-else class="chat-extraction-pages">
        <ElButton v-for="page in reviewPages" :key="page" size="small" plain :icon="RefreshRight" :disabled="busy || !canRetry"
          :loading="retrying.includes(page)" @click="emit('retry', [page])">复核第 {{ page }} 页</ElButton>
      </div>
    </details>
  </section>
</template>

<style scoped>
.chat-extraction-status {
  display: grid;
  gap: var(--space-2);
  padding: var(--space-3) 14px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  background: var(--el-fill-color-lighter);
}
.chat-extraction-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px var(--space-3); }
.chat-extraction-heading strong { font-size: 13px; font-weight: 600; }
.chat-extraction-failures summary { cursor: pointer; color: var(--el-color-warning-dark-2); }
.chat-extraction-pages { display: flex; flex-wrap: wrap; gap: 6px; margin: 7px 0 2px; max-height: 110px; overflow: auto; }
.chat-extraction-pages .el-button + .el-button { margin-left: 0; }
</style>
