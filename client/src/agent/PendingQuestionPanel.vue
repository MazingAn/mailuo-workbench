<script setup lang="ts">
import { ref, watch } from 'vue'
import type { PendingQuestion } from '../api/pending-input'
import { errorMessage } from '../api/workstation'

const props = defineProps<{ sessionId: string; question: PendingQuestion; submit: (value: string, expectedId?: string) => Promise<void> }>()
const host = ref<HTMLElement>(), hidden = ref(false), failure = ref('')
watch(() => [props.sessionId, props.question], () => { hidden.value = false; failure.value = '' })
watch([host, () => props.sessionId, () => props.question, hidden], ([element, sessionId, question, closed], _, clean) => {
  if (!element || !sessionId || closed) return
  let active = true, unmount: (() => void) | undefined
  clean(() => { active = false; unmount?.() })
  void import('./dsh-question.mjs').then(({mountQuestion}) => {
    if (active) unmount = mountQuestion(element, sessionId, question, async (value, expected) => {
      if (!active) throw new Error('这项待答问题已更新')
      await props.submit(value, expected)
    }, () => { if (active) hidden.value = true })
  }).catch(error => { if (active) failure.value = errorMessage(error) })
}, {flush: 'post'})
</script>

<template>
  <section class="dsh-pending" aria-label="待答问题">
    <button v-if="hidden" type="button" @click="hidden = false">查看待答问题</button>
    <div v-else ref="host" />
    <p v-if="failure" role="alert">{{ failure }}</p>
  </section>
</template>

<style scoped>
.dsh-pending { min-width: 0; flex-shrink: 0; }
.dsh-pending > button { padding: 5px 9px; color: var(--brand); border: 1px solid var(--line); background: var(--surface); border-radius: 5px; }
</style>
