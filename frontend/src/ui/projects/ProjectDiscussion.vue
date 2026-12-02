<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { ChevronRight, MessagesSquare, RefreshCw } from 'lucide-vue-next'
import { resourceActions } from '../../application/resources'
import { openBusinessConversation } from '../../application/business-conversation'
import type { SharedProjectNote } from '../../api/resources'
import { errorMessage } from '../../api/workstation'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'

const props = defineProps<{projectId:string}>()
const router = useRouter()
const notes = shallowRef<SharedProjectNote[]>([])
const loading = ref(false), error = ref('')
const formatter = new Intl.DateTimeFormat('zh-CN', {dateStyle:'medium',timeStyle:'short'})
let version = 0
async function load() {
  const request = ++version
  loading.value = true
  error.value = ''
  try {
    const result = await resourceActions.discussion(props.projectId)
    if (version === request) notes.value = result
  } catch (failure) {
    if (version === request) error.value = errorMessage(failure)
  } finally {
    if (version === request) loading.value = false
  }
}
onMounted(load)
onBeforeUnmount(() => { ++version })
</script>

<template>
  <section class="project-discussion" aria-label="项目共享讨论">
    <header class="discussion-actions">
      <h2>共享讨论</h2>
      <ElButton :icon="RefreshCw" :loading="loading" text aria-label="刷新讨论" title="刷新讨论" @click="load" />
      <ElButton type="primary" :icon="MessagesSquare" @click="openBusinessConversation(router,{kind:'project-discussion',projectId,fromTab:'discussion'})">讨论项目</ElButton>
    </header>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" />
    <div class="discussion-entries">
      <p v-if="loading && !notes.length" role="status">正在读取共享讨论…</p>
      <p v-else-if="!error && !notes.length" class="discussion-empty"><MessagesSquare aria-hidden="true" />项目成员分享到这里的问答，将按记录列出。</p>
      <details v-for="note in notes" :key="note.id" class="discussion-entry">
        <summary><ChevronRight aria-hidden="true" /><strong>{{ note.question }}</strong><time :datetime="note.recordedAt">{{ formatter.format(new Date(note.recordedAt)) }}</time></summary>
        <div class="discussion-answer"><MessageMarkdown :text="note.answer" /></div>
      </details>
    </div>
  </section>
</template>

<style scoped>
.project-discussion { display:flex;flex-direction:column;max-height:100%;min-height:0;box-sizing:border-box;overflow:hidden;border:1px solid var(--line);border-radius:10px;background:var(--surface); }
.discussion-actions { flex:none;display:flex;gap:8px;align-items:center;border-bottom:1px solid var(--line);padding:12px 16px; }
.discussion-actions h2 { margin:0 auto 0 0;font-size:17px; }
.discussion-actions .el-button { margin:0; }
.discussion-entries { padding:0 16px;overflow:auto;min-height:0;overscroll-behavior:contain; }
.discussion-entries p { color:var(--muted);font-size:14px; }
.discussion-empty { display:flex;align-items:center;gap:12px;margin:0;padding:22px 0; }
.discussion-empty svg { flex:none;color:var(--brand);width:20px; }
.discussion-entry + .discussion-entry { border-top:1px solid var(--line); }
.discussion-entry summary { display:flex;align-items:baseline;gap:8px;cursor:pointer;padding:12px 0;list-style:none; }
.discussion-entry summary svg { align-self:flex-start;width:15px;flex:none; }
.discussion-entry[open] summary svg { transform:rotate(90deg); }
.discussion-entry strong { flex:1;overflow-wrap:anywhere;font-weight:550; }
.discussion-entry time { font-size:12px;color:var(--muted); }
.discussion-answer { padding:0 0 12px 23px;overflow-wrap:anywhere; }
@container project-workspace (max-width:520px) {
  .discussion-entry summary { flex-wrap:wrap; }
  .discussion-entry time { width:100%;padding-left:23px; }
  .discussion-actions,.discussion-entries { padding-inline:10px; }
}
</style>
