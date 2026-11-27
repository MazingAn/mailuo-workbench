<script setup lang="ts">
import { computed } from 'vue'
import { ElButton } from 'element-plus'
import { ArrowUpRight } from 'lucide-vue-next'

const props = defineProps<{ source: string; disabled?: boolean; compact?: boolean; quote?: string }>()
const emit = defineEmits<{ open: [page?: number, trigger?: HTMLElement] }>()
const pages = computed(() => [...new Set([...props.source.matchAll(/第\s*([1-9]\d*)\s*页/g)].map(match => Number(match[1])))])

function open(event: MouseEvent, page?: number) {
  emit('open', page, event.currentTarget instanceof HTMLElement ? event.currentTarget : undefined)
}
</script>

<template>
  <span v-if="disabled">{{ source }}</span>
  <span v-else-if="pages.length" class="contract-source-links">
    <ElButton v-for="page in pages" :key="page" link type="primary" :aria-label="`打开合同原件第 ${page} 页`" :title="`打开合同原件第 ${page} 页`" :data-contract-source="quote || source.replace(/第\s*[1-9]\d*\s*页/g, '').replace(/^[\s：:·-]+/, '')"
      @click="open($event, page)"><ArrowUpRight v-if="compact" aria-hidden="true" /><template v-else>第 {{ page }} 页</template></ElButton>
  </span>
  <ElButton v-else link type="primary" :title="source" @click="open($event)">{{ source }}</ElButton>
</template>
