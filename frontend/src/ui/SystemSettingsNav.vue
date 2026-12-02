<script setup lang="ts">
import { AudioLines, Cpu, Gauge } from 'lucide-vue-next'
import { RouterLink } from 'vue-router'
const sections = [
  { name: 'model-configuration', label: '大模型配置', icon: Cpu },
  { name: 'speech-configuration', label: '语音配置', icon: AudioLines },
  { name: 'meeting-budget-settings', label: '会议额度', icon: Gauge },
]
</script>
<template>
  <nav class="settings-nav" aria-label="系统配置栏目">
    <RouterLink v-for="item in sections" :key="item.name" :to="{name:item.name}">
      <component :is="item.icon" :size="16" aria-hidden="true" />{{ item.label }}
    </RouterLink>
  </nav>
</template>
<style scoped>
.settings-nav { display: flex; align-items: stretch; gap: clamp(8px, 2vw, 24px); border-bottom: 1px solid var(--line); }
.settings-nav a { display: inline-flex; align-items: center; justify-content: center; gap: 6px; padding: 8px 4px 10px; margin-bottom: -1px; border-bottom: 2px solid transparent; color: var(--muted); font-size: 13px; text-decoration: none; white-space: nowrap; }
.settings-nav a[aria-current="page"] { color: var(--brand); border-color: currentColor; font-weight: 600; }
.settings-nav a:hover { color: var(--brand); }
.settings-nav a:focus-visible { outline: 2px solid var(--focus-ring); outline-offset: -2px; }
@media(max-width: 420px) { .settings-nav {flex-wrap: wrap; gap: 0 8px;} }
</style>
