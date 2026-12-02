<script setup lang="ts">
import { ElButton } from 'element-plus'
import type { CardView } from './conversation-cards'
defineProps<{ views: CardView[]; disabled?: boolean }>()
defineEmits<{ open: [view: CardView] }>()
</script>
<template>
  <div v-if="views.length" class="conversation-card-links">
    <ElButton v-for="(view,index) in views" :key="index" :disabled="disabled" aria-haspopup="dialog"
      @click="$emit('open',view)">{{ view.title }}</ElButton>
  </div>
</template>
<style scoped>
.conversation-card-links { display:flex; flex-wrap:wrap; align-items:center; gap:6px; }
.conversation-card-links :deep(.el-button) { margin:0; max-width:100%; height:auto; min-height:30px; white-space:normal; }
</style>
