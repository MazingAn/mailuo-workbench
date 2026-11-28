<script setup lang="ts">
import { ElButton } from 'element-plus'
import type { CustomerInterview } from '../../api/customer-relationships'

defineProps<{ record: CustomerInterview; canOpen?: boolean }>()
const emit = defineEmits<{ open: [] }>()
const formatter = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai' })
</script>
<template>
  <article class="interview-card">
    <header>
      <ElButton v-if="canOpen" link type="primary" @click="emit('open')">{{ record.subject }}</ElButton>
      <strong v-else>{{ record.subject }}</strong>
      <time :datetime="record.recordedAt">{{ formatter.format(new Date(record.recordedAt)) }}</time>
    </header>
    <dl>
      <template v-if="record.outcome"><dt>沟通结果</dt><dd>{{ record.outcome }}</dd></template>
      <template v-if="record.nextStep"><dt>下一步</dt><dd>{{ record.nextStep }}</dd></template>
    </dl>
    <small>登记人 · {{ record.recordedByName }}</small>
  </article>
</template>
<style scoped>
.interview-card { border: 1px solid var(--line); border-radius: 10px; padding: 18px; overflow-wrap: anywhere; }
.interview-card header { display: flex; justify-content: space-between; gap: 10px; flex-wrap: wrap; align-items: baseline; }
.interview-card .el-button { height: auto; white-space: normal; text-align: start; }
.interview-card small, .interview-card time, .interview-card dt { color: var(--muted); font-size: 12px; }
.interview-card dl { margin: 16px 0; display: grid; gap: 8px; }
.interview-card dd { margin: 0; white-space: pre-wrap; line-height: 1.6; }
</style>
