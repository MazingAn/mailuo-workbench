<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElButton } from 'element-plus'
import type { HistoryItem } from '../api/conversation-organization'
import { errorMessage } from '../api/workstation'
import { conversationKey, loadConversationHistory, organizationRevision, recentConversationRevision, recoverLocalConversations } from '../application/conversation-organization'
import { viewer } from '../application/session'
import AgentConversationList from '../agent/AgentConversationList.vue'
import { readConversationOrganization, saveConversationOrganization } from '../application/conversation-organization'
import ConversationOrganizer from './history/ConversationOrganizer.vue'
import { confirmAction } from './primitives/confirm-action'

defineEmits<{ create: [] }>()
const route = useRoute(), router = useRouter()
const rows = shallowRef<HistoryItem[]>([]), loading = ref(false), error = ref(''), query = ref(''), hasMore = ref(false)
const actionBusy = ref(false), organizing = shallowRef<HistoryItem>()
let nextOffset = 0, sequence = 0, disposed = false
const selected = computed(() => route.name === 'general-chat' && route.params.id ? conversationKey('GENERAL', String(route.params.id))
  : route.name === 'contract-conversation' && route.params.draftId ? conversationKey('CONTRACT_DRAFT', String(route.params.draftId))
    : route.name === 'contract-follow-up-chat' ? conversationKey('CONTRACT_FOLLOW_UP', String(route.params.contractId)) : undefined)
const items = computed(() => rows.value.map(row => ({ id: conversationKey(row.subject.kind, row.subject.id), title: row.subject.title || '未命名对话' })))
async function load(append = false) {
  const request = ++sequence, term = query.value.trim()
  loading.value = true; error.value = ''
  try {
    const page = await loadConversationHistory({ state: 'ACTIVE', query: term, offset: append ? nextOffset : 0 })
    if (disposed || request !== sequence) return
    const unique = new Map((append ? rows.value : []).map(row => [conversationKey(row.subject.kind, row.subject.id), row]))
    page.items.forEach(row => unique.set(conversationKey(row.subject.kind, row.subject.id), row))
    rows.value = [...unique.values()]; nextOffset = page.nextOffset; hasMore.value = page.hasMore
  } catch (failure) { if (!disposed && request === sequence) error.value = errorMessage(failure) }
  finally { if (request === sequence) loading.value = false }
}
function search(value: string) { sequence++; query.value = value }
watch(query, (_, __, cleanup) => { const timer = setTimeout(() => { void load() }, 250); cleanup(() => clearTimeout(timer)) })
watch([() => route.fullPath, organizationRevision, recentConversationRevision], () => { void load() }, { immediate: true })
watch(viewer, () => { rows.value = []; sequence++; if (viewer.value) void load() })
onMounted(() => {
  void recoverLocalConversations().then(() => { if (!disposed) void load() }).catch(failure => {
    if (!disposed) error.value = '旧对话索引检查失败：' + errorMessage(failure)
  })
})
onBeforeUnmount(() => { disposed = true; sequence++ })
async function open(key: string) {
  const row = rows.value.find(item => conversationKey(item.subject.kind, item.subject.id) === key)
  if (!row) return
  const { kind, id } = row.subject
  if (kind === 'GENERAL') await router.push({ name: 'general-chat', params: { id } })
  else if (kind === 'CONTRACT_DRAFT') await router.push({ name: 'contract-conversation', params: { draftId: id } })
  else await router.push({ name: 'contract-follow-up-chat', params: { contractId: id } })
}
async function action(key: string, command: string) {
  const item = rows.value.find(row => conversationKey(row.subject.kind, row.subject.id) === key)
  if (!item || actionBusy.value) return
  if (command === 'organize') { organizing.value = item; return }
  if (!['archive','delete'].includes(command)) return
  if (command === 'delete') {
    try { await confirmAction('对话移到已删除，可在会话管理中恢复；不会删除合同或项目。','删除“'+item.subject.title+'”',{confirmButtonText:'删除',type:'warning'}) } catch { return }
  }
  if (key === selected.value) {
    const failure = await router.push({ name:'general-chat' })
    if (failure) return
  }
  actionBusy.value = true; error.value = ''
  try {
    const entry = await readConversationOrganization(item.subject.kind,item.subject.id)
    await saveConversationOrganization(item.subject.kind,item.subject.id,{version:entry.version,category:entry.category,projectId:entry.projectId,state:command === 'archive'?'ARCHIVED':'DELETED'})
    await load()
  } catch (failure) { error.value=errorMessage(failure) }
  finally { actionBusy.value=false }
}
</script>

<template>
  <div class="recent-conversations">
  <AgentConversationList :items="items" :selected="selected" :loading="loading" :has-more="hasMore" :disabled="actionBusy" manageable remote-search
    @select="open" @action="action" @create="$emit('create')" @more="load(true)" @search="search"><template #shortcuts><slot /></template></AgentConversationList>
  <p v-if="error" class="recent-error" role="alert">{{ error }} <ElButton link @click="load()">重试</ElButton></p>
  </div>
  <ConversationOrganizer v-if="organizing" :kind="organizing.subject.kind" :subject-id="organizing.subject.id" :title="organizing.subject.title" @close="organizing=undefined" @saved="organizing=undefined;load()" />
</template>

<style scoped>
.recent-error { padding: 8px; color: var(--el-color-danger); font-size: 12px; overflow-wrap: anywhere; }
.recent-conversations { height: 100%; min-height: 0; display: flex; flex-direction: column; }
</style>
