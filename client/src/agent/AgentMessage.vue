<script setup lang="ts">
import { Orbit, UserRound } from 'lucide-vue-next'

defineProps<{ role: 'user' | 'assistant'; label?: string }>()
</script>

<template>
  <article class="agent-message" :class="'agent-message-' + role" :aria-label="label || (role === 'user' ? '你' : '智能体')">
    <div class="agent-message-byline">
      <span class="agent-identity"><component :is="role === 'assistant' ? Orbit : UserRound" aria-hidden="true" /></span>
      <span>{{ label || (role === 'assistant' ? '脉络' : '你') }}</span>
      <slot name="status" />
    </div>
    <div class="agent-message-content"><slot /></div>
  </article>
</template>

<style scoped>
.agent-message { display: grid; justify-items: start; min-width: 0; gap: 6px; }
.agent-message-user { justify-items: end; }
.agent-message-content { width: 100%; min-width: 0; box-sizing: border-box; overflow-wrap: anywhere; }
.agent-message-user .agent-message-content { display: flex; justify-content: flex-end; flex-wrap: wrap; align-items: center; gap: 8px; }
.agent-message-user :deep(.contract-message-text) { width: fit-content; padding: 7px 11px; background: var(--el-fill-color-light); border-radius: 10px 10px 2px 10px; font-size: 13px; }
.agent-message-assistant :deep(.agent-message-content > .contract-message-text:first-child) { margin-top: 10px; }
.agent-message-byline { display: flex; align-items: center; gap: 6px; color: var(--el-text-color-primary); font-size: 13px; font-weight: 550; }
.agent-identity{display:inline-grid;place-items:center;width:23px;height:23px;border-radius:50%;color:white;background:#27375d}
.agent-message-byline .agent-identity svg{width:15px;height:15px}
.agent-message-user .agent-identity{color:var(--brand);background:var(--brand-soft)}
.agent-message-user .agent-message-byline{font-size:12px;color:var(--muted)}
</style>
