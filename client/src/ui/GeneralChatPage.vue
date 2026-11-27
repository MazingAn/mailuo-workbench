<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElButton, ElMessage } from 'element-plus'
import { generalConversations, type GeneralConversation, type NewGeneralTurn } from '../api/general-conversations'
import { errorMessage } from '../api/workstation'
import { viewer, withSession } from '../application/session'
import AgentComposer from '../agent/AgentComposer.vue'
import SpeechPlayback from '../agent/SpeechPlayback.vue'
import ReferenceSources from '../agent/ReferenceSources.vue'
import AgentMessage from '../agent/AgentMessage.vue'
import MessageMarkdown from '../agent/MessageMarkdown.vue'
import UserMessage from '../agent/UserMessage.vue'
import { conversationTitle } from '../agent/message-markdown'
import { confirmAction } from './primitives/confirm-action'
import { workspaceSlotsKey } from './workspace-slots'
import { refreshRecentConversations, readConversationOrganization } from '../application/conversation-organization'
import ConversationOrganizer from './history/ConversationOrganizer.vue'
import ConversationHistoryPage from './history/ConversationHistoryPage.vue'
import type { ResourceRef } from '../api/resources'
import { useProjectSharing } from './use-project-sharing'
import { saveConversationOrganization } from '../application/conversation-organization'
import {useReplyStream} from '../application/reply-stream'
import ReplyProgress from '../agent/ReplyProgress.vue'

const route = useRoute(), router = useRouter()
const workspace = inject(workspaceSlotsKey)
const routeId = computed(() => typeof route.params.id === 'string' ? route.params.id : '')
const current = shallowRef<GeneralConversation>()
const prompt = ref(''), pendingPrompt = ref(''), unsaved = shallowRef<NewGeneralTurn>()
const sending = ref(false), loading = ref(false)
const readError = ref(''), sendError = ref('')
const composer = ref<InstanceType<typeof AgentComposer>>(), bottom = ref<HTMLElement>()
const organizing = ref(false)
const references=ref<ResourceRef[]>([]),shareProject=ref(''),sharing=useProjectSharing()
let loadSequence = 0, disposed = false
const reply=reactive(useReplyStream())
const location = (id = '') => ({ name: 'general-chat', params: { id } })

function reset() {
  reply.fail();reply.text='';reply.audioState=''
  current.value = undefined; prompt.value = ''; pendingPrompt.value = ''; unsaved.value = undefined
  sendError.value = ''; readError.value = ''
  references.value=[];shareProject.value=''
  sharing.reset()
}
async function load(id: string) {
  const sequence = ++loadSequence
  if (id && current.value?.id === id) return
  reset(); loading.value = !!id
  if (!id) { if(typeof route.query.project==='string'){references.value=[{kind:'PROJECT',id:route.query.project}];shareProject.value=route.query.project} return }
  try {
    const organization = await readConversationOrganization('GENERAL', id)
    if (organization.state === 'DELETED') throw new Error('这条对话已删除，可到“对话历史”的已删除列表恢复')
    const item = await withSession(() => generalConversations.read(id))
    if (!disposed && sequence === loadSequence) { current.value = item; references.value=organization.projectId?[{kind:'PROJECT',id:organization.projectId}]:(item.turns.at(-1)?.references||[]).slice(0,8); await scrollDown() }
  } catch (error) { if (!disposed && sequence === loadSequence) readError.value = errorMessage(error) }
  finally { if (sequence === loadSequence) loading.value = false }
}
async function scrollDown() { await nextTick(); bottom.value?.scrollIntoView({ block: 'nearest' }) }
async function canNavigate() {
  if (!viewer.value) return true
  if (sending.value) { ElMessage.info('请等待本轮对话完成'); return false }
  if (!unsaved.value) return true
  try {
    await confirmAction('本轮回复尚未保存。离开后将丢失这条回复。', '离开对话', {
      confirmButtonText: '离开', cancelButtonText: '留下', type: 'warning',
    })
    return true
  } catch { return false }
}
onBeforeRouteLeave(canNavigate)
onBeforeRouteUpdate(to => to.params.id === current.value?.id || canNavigate())
watch([routeId,()=>route.query.project], ([id]) => { void load(id) }, { immediate: true })
onBeforeUnmount(() => { disposed = true; loadSequence++ })
if (workspace) watch(workspace.newConversation, () => { void newChat() })
async function newChat() {
  if (!routeId.value && !await canNavigate()) return
  if (routeId.value || route.query.manage || route.query.project) { const failure=await router.push(location());if(failure)return;reset() }
  else reset()
  await nextTick(); composer.value?.focus()
}
async function storeReply() {
  const item = current.value, turn = unsaved.value
  if (!item || !turn) return
  const stored = await withSession(() => generalConversations.append(item.id, turn))
  if (disposed || current.value?.id !== item.id) return
  current.value = { ...item, updatedAt: stored.createdAt, turns: [...item.turns, stored] }
  unsaved.value = undefined
  refreshRecentConversations()
  if(turn.shareProjectId)await sharing.share(turn.shareProjectId,turn.prompt,turn.response,turn.references||[])
}
async function retrySave() {
  if (sending.value || !unsaved.value) return
  sending.value = true; sendError.value = ''
  try { await storeReply() }
  catch (error) { sendError.value = errorMessage(error) }
  finally { sending.value = false }
}
async function send(message?: string,contextReferences:ResourceRef[]=references.value,sharedProjectId=shareProject.value) {
  const text = message ?? prompt.value.trim()
  const associatedProjectId=typeof route.query.project==='string'?route.query.project:sharedProjectId
  if (!text || sending.value || loading.value || readError.value || unsaved.value) return
  sending.value = true; sendError.value = ''; pendingPrompt.value = text; prompt.value = '';reply.begin()
  try {
    if (!current.value) {
      const item = await withSession(() => generalConversations.create(conversationTitle(text)))
      if (disposed) return
      current.value = item
      await router.replace(location(item.id))
      if(associatedProjectId)await saveConversationOrganization('GENERAL',item.id,{version:0,category:null,projectId:associatedProjectId,state:'ACTIVE'})
      refreshRecentConversations()
    }
    const id = current.value.id
    await scrollDown()
    const answer = await withSession(() => generalConversations.ask(id, text,contextReferences,event=>{if(!disposed){reply.receive(event);void scrollDown()}}))
    if (disposed) return
    reply.complete(answer.response)
    if ('committedTurn' in answer) {
      const turn = answer.committedTurn
      const item = current.value
      if (item?.id === id && !item.turns.some(existing => existing.id === turn.id)) {
        current.value = { ...item, updatedAt: turn.createdAt, turns: [...item.turns, turn] }
      }
      pendingPrompt.value = ''
      refreshRecentConversations()
      if (sharedProjectId && turn.references?.length) await sharing.share(sharedProjectId, turn.prompt, turn.response, turn.references)
      return
    }
    unsaved.value = { ...answer, id: crypto.randomUUID(), prompt: text,shareProjectId:sharedProjectId }
    pendingPrompt.value = ''
    await storeReply()
  } catch (error) {
    reply.fail()
    if (!disposed) {
      sendError.value = errorMessage(error)
      if (!unsaved.value) prompt.value = text
    }
  } finally {
    pendingPrompt.value = ''; sending.value = false
    if (!disposed) { await scrollDown(); composer.value?.focus() }
  }
}
</script>

<template>
  <ConversationHistoryPage v-if="route.query.manage === '1'" />
  <section v-else class="general-chat" aria-label="普通对话">
    <div class="general-history">
      <header class="mw-thread-heading"><h1>{{ current?.title || '普通对话' }}</h1><ElButton v-if="current" text :disabled="sending || !!unsaved" @click="organizing = true">整理对话</ElButton></header>
      <p v-if="loading" role="status">正在读取对话…</p>
      <p v-else-if="readError" role="alert">{{ readError }} <ElButton link @click="load(routeId)">重试</ElButton></p>
      <p v-if="current?.hiddenTurns" role="status">有 {{current.hiddenTurns}} 轮对话引用的资料目前不可访问，相关内容暂不显示。</p>
      <template v-for="turn in current?.turns" :key="turn.id">
        <AgentMessage role="user"><UserMessage class="general-question" :text="turn.prompt" /></AgentMessage>
        <AgentMessage role="assistant"><MessageMarkdown :text="turn.response" /><ReferenceSources :references="turn.references" /><SpeechPlayback v-if="turn.id!==current?.turns.at(-1)?.id || sending || !reply.audioState || reply.audioState==='stopped' || reply.audioError" :context-key="current?.id" :text="turn.response" :disabled="sending" /></AgentMessage>
      </template>
      <AgentMessage v-if="pendingPrompt || unsaved" role="user"><UserMessage class="general-question" :text="pendingPrompt || unsaved?.prompt || ''" /></AgentMessage>
      <AgentMessage v-if="unsaved" role="assistant"><MessageMarkdown :text="unsaved.response" /></AgentMessage>
      <AgentMessage v-else-if="pendingPrompt || (sendError && reply.text)" role="assistant"><ReplyProgress :text="reply.text" :status="reply.status" :active="reply.active" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" /></AgentMessage>
      <ReplyProgress v-if="!pendingPrompt && !sendError && reply.audioState" text="" :status="reply.status" :active="false" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" />
      <p v-if="sendError" class="general-error" role="alert">{{ unsaved ? '回复尚未保存。' : '' }}{{ sendError }}
        <ElButton v-if="unsaved" link :disabled="sending" @click="retrySave">重试保存</ElButton>
      </p>
      <div ref="bottom" />
    </div>
    <p v-if="sharing.warning.value" class="general-error" role="alert">{{sharing.warning.value}}<ElButton link :loading="sharing.sharing.value" @click="sharing.retry">重试项目共享</ElButton></p>
    <AgentComposer ref="composer" v-model="prompt" v-model:references="references" v-model:share-project="shareProject" :busy="sending" :disabled="sending || loading || !!readError || !!unsaved"
      :speech-context="[current?.title,...(current?.turns.slice(-2)||[]).map(turn=>turn.prompt)].join('\n').slice(-2800)" :context-key="current?.id" :max-length="16000" label="普通消息" placeholder="输入消息…" @send="send" />
    <ConversationOrganizer v-if="organizing && current" kind="GENERAL" :subject-id="current.id" :title="current.title" @close="organizing = false" @saved="organizing = false; refreshRecentConversations()" />
  </section>
</template>

<style scoped>
.general-chat { margin: auto; height: 100%; max-width: 820px; min-height: 0; display: flex; flex-direction: column; padding: 0 clamp(6px, 3vw, 36px) 12px; gap: 14px; }
.general-history { flex: 1; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 18px; padding: 28px 4px 6px; }
.general-history .mw-thread-heading { padding: 0; overflow-wrap: anywhere; }
.general-question { width: fit-content; max-width: 90%; padding: 8px 12px; background: var(--mw-hover); border-radius: 12px 12px 3px; }
.general-error { color: var(--el-color-danger); }
</style>

