<script setup lang="ts">
import { computed } from 'vue'
import { ElOption, ElPagination, ElSelect } from 'element-plus'

const props = defineProps<{ total: number }>()
const page = defineModel<number>('page', { required: true })
const pageSize = defineModel<number>('pageSize', { required: true })
const pageSizes = [20, 50, 100]
const range = computed(() => {
  if (!props.total) return '共 0 条'
  const end = Math.min(page.value * pageSize.value, props.total)
  const start = Math.min((page.value - 1) * pageSize.value + 1, end)
  return `第 ${start}–${end} 条，共 ${props.total} 条`
})
</script>

<template>
  <footer class="table-footer admin-pagination" aria-label="分页">
    <span class="admin-pagination-summary" aria-live="polite">{{ range }}</span>
    <div class="admin-pagination-controls">
      <ElSelect v-model="pageSize" class="admin-page-size" popper-class="admin-theme admin-select-menu"
        size="small" aria-label="每页条数">
        <ElOption v-for="size in pageSizes" :key="size" :value="size" :label="`每页 ${size} 条`" />
      </ElSelect>
      <ElPagination v-model:current-page="page" size="small" background :page-size="pageSize" :total="total"
        :pager-count="5" layout="prev, pager, next" />
    </div>
  </footer>
</template>
