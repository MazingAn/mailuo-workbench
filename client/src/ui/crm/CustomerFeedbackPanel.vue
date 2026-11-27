<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElRadioButton, ElRadioGroup, ElTag, ElTimeline, ElTimelineItem } from 'element-plus'
import type { FeedbackCategory, FeedbackDimension, FeedbackEntry, FeedbackPage } from '../../api/customer-feedback'
import { errorMessage } from '../../api/workstation'
import { describeFeedbackSelections, feedbackCategories, feedbackSources, loadCustomerFeedback, loadFeedbackDimensions } from '../../application/customer-feedback'

const props = defineProps<{ personId: string }>()
const PAGE_SIZE = 20
const category = ref<FeedbackCategory | 'ALL'>('ALL')
const page = shallowRef<FeedbackPage>()
const number = ref(1)
const loading = ref(false)
const error = ref('')
const dimensions = shallowRef<FeedbackDimension[]>()
const describedSelections = computed(() => new Map(page.value?.items.map(item => [
  item.id, describeFeedbackSelections(dimensions.value ?? [], item.selections),
])))
const dateTime = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })
let requestNumber = 0

async function load(target = 1) {
  const request = ++requestNumber
  loading.value = true
  error.value = ''
  page.value = undefined
  number.value = target
  try {
    const selected = category.value === 'ALL' ? null : category.value
    const [result, catalog] = await Promise.all([
      loadCustomerFeedback(props.personId, selected, (target - 1) * PAGE_SIZE, PAGE_SIZE),
      dimensions.value ?? loadFeedbackDimensions(props.personId),
    ])
    if (request === requestNumber) {
      dimensions.value = catalog
      page.value = result
    }
  } catch (failure) { if (request === requestNumber) error.value = errorMessage(failure) }
  finally { if (request === requestNumber) loading.value = false }
}

watch(category, () => void load())
onMounted(() => void load())

function recordedTime(item: FeedbackEntry) {
  return dateTime.format(new Date(item.createdAt))
}
</script>

<template>
  <section class="customer-feedback" aria-label="历史调研记录">
    <header class="feedback-toolbar">
      <ElRadioGroup v-model="category" aria-label="筛选历史记录">
        <ElRadioButton value="ALL">全部</ElRadioButton>
        <ElRadioButton v-for="(name, key) in feedbackCategories" :key="key" :value="key">{{ name }}</ElRadioButton>
      </ElRadioGroup>
    </header>
    <p v-if="loading" class="feedback-muted" role="status">正在读取调研记录…</p>
    <div v-else-if="error" class="feedback-error">
      <ElAlert type="error" :title="error" :closable="false" show-icon />
      <ElButton :icon="RefreshRight" plain @click="load(number)">重新读取</ElButton>
    </div>
    <p v-else-if="!page?.items.length" class="feedback-muted">暂无{{ category === 'ALL' ? '' : feedbackCategories[category] }}历史记录</p>
    <ElTimeline v-else class="feedback-timeline">
      <ElTimelineItem v-for="item in page.items" :key="item.id" type="primary" hollow>
        <article class="feedback-item">
          <header class="feedback-item-heading">
            <div class="feedback-tags">
              <ElTag size="small" effect="plain">{{ feedbackCategories[item.category] }}</ElTag>
              <ElTag size="small" effect="light" :type="item.source === 'REPORTED' ? 'warning' : 'info'">
                {{ feedbackSources[item.source] }}{{ item.source === 'REPORTED' ? ' · 待核实' : '' }}
              </ElTag>
            </div>
          </header>
          <dl class="feedback-facts">
            <template v-for="selection in describedSelections.get(item.id)" :key="selection.code">
              <dt>{{ selection.label }}</dt>
              <dd class="feedback-tags">
                <ElTag v-for="value in selection.options" :key="value" size="small" effect="plain">{{ value }}</ElTag>
              </dd>
            </template>
            <template v-if="item.observation">
              <dt>观察事实</dt>
              <dd>{{ item.observation }}</dd>
            </template>
            <template v-if="item.guidance">
              <dt>沟通或接待建议</dt>
              <dd>{{ item.guidance }}</dd>
            </template>
          </dl>
          <footer class="feedback-meta">
            <span>{{ item.authorName }} · <time :datetime="item.createdAt">{{ recordedTime(item) }}</time></span>
            <span v-if="item.observedOn">观察日期 {{ item.observedOn }}</span>
            <span v-if="item.version > 1" :title="dateTime.format(new Date(item.updatedAt))">已编辑</span>
          </footer>
        </article>
      </ElTimelineItem>
    </ElTimeline>
    <footer v-if="number > 1 || page?.hasMore" class="table-footer feedback-pagination">
      <span>第 {{ number }} 页</span>
      <div>
        <ElButton size="small" :disabled="loading || number <= 1" @click="load(number - 1)">上一页</ElButton>
        <ElButton size="small" :disabled="loading || !page?.hasMore" @click="load(number + 1)">下一页</ElButton>
      </div>
    </footer>
  </section>
</template>

<style scoped>
.customer-feedback { display: grid; gap: var(--space-3); min-width: 0; }
.feedback-toolbar, .feedback-item-heading, .feedback-pagination { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: var(--space-2); }
.feedback-muted, .feedback-meta { margin: 0; color: var(--el-text-color-secondary); font-size: 12px; }
.feedback-error { display: grid; gap: var(--space-2); justify-items: start; }
.feedback-timeline { margin: 3px 0 0; padding-inline-start: 2px; }
.feedback-item { padding: var(--space-3) 14px; border: 1px solid var(--el-border-color-lighter); border-radius: var(--el-border-radius-base); background: var(--el-fill-color-lighter); }
.feedback-tags, .feedback-meta { display: flex; flex-wrap: wrap; gap: 6px 10px; }
.feedback-facts .el-tag { height: auto; padding-block: 3px; line-height: 1.35; white-space: normal; }
.feedback-facts { display: grid; gap: var(--space-1); margin: 10px 0; }
.feedback-facts dt { color: var(--el-text-color-secondary); font-size: 12px; }
.feedback-facts dd { margin: 0; line-height: 1.55; white-space: pre-wrap; overflow-wrap: anywhere; }
.feedback-facts dd + dt { margin-top: var(--space-1); }
.feedback-pagination > div { display: flex; }
</style>
