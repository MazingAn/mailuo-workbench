<script setup lang="ts">
import { Circle, CircleCheck } from 'lucide-vue-next'
import { ElButton, ElIcon } from 'element-plus'

defineProps<{ label: string; confirmed: boolean; disabled?: boolean; showLabel?: boolean }>()
const emit = defineEmits<{ toggle: [] }>()
</script>

<template>
  <ElButton :circle="!showLabel" text size="small" class="contract-mark" :class="[confirmed ? 'contract-verified' : 'contract-pending', { 'contract-mark-label': showLabel }]"
    :disabled="disabled" :aria-pressed="confirmed" :aria-label="(confirmed ? '撤销确认' : '确认') + label"
    :title="(confirmed ? '撤销确认' : '确认') + label" @click="emit('toggle')">
    <ElIcon><CircleCheck v-if="confirmed" /><Circle v-else /></ElIcon>
    <span v-if="showLabel">{{ confirmed ? '已核对' : '待核对' }}</span>
  </ElButton>
</template>
