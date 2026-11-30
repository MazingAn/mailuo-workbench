<script setup lang="ts">
import { computed, nextTick, onMounted, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton } from 'element-plus'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import UserMessage from '../../agent/UserMessage.vue'
import AgentMessage from '../../agent/AgentMessage.vue'
import AgentComposer from '../../agent/AgentComposer.vue'
import SpeechPlayback from '../../agent/SpeechPlayback.vue'
import ReferenceSources from '../../agent/ReferenceSources.vue'
import type { ResourceRef } from '../../api/resources'
import { useProjectSharing } from '../use-project-sharing'
import type { ConversationKind } from '../../api/conversation-organization'
import type { FollowUpActualAction, FollowUpMessage, FollowUpPlan } from '../../api/contract-follow-up'
import { errorMessage } from '../../api/workstation'
import { askFollowUp, isRecordedAcceptance, loadFollowUp, loadFollowUpChat } from '../../application/contract-follow-up'
import { readConversationOrganization, saveConversationOrganization, startConversation, recordConversationActivity } from '../../application/conversation-organization'
import ConversationOrganizer from '../history/ConversationOrganizer.vue'
import { confirmAction } from '../primitives/confirm-action'
import {useReplyStream} from '../../application/reply-stream'
import { projectTranscript } from '../../application/dsh-transcript.mjs'
import PendingQuestionPanel from '../../agent/PendingQuestionPanel.vue'
import ReplyProgress from '../../agent/ReplyProgress.vue'
import ContractChatActualForm from './ContractChatActualForm.vue'
import ContractFollowUpPriorities from './ContractFollowUpPriorities.vue'
import ContractActualReceipt from './ContractActualReceipt.vue'

const props = withDefaults(defineProps<{ contractId: string; plan?: FollowUpPlan; composerTarget?: HTMLElement; scrollTarget?:HTMLElement; historyKind?: ConversationKind; speechContext?:string }>(), { historyKind: 'CONTRACT_FOLLOW_UP' })
const emit = defineEmits<{ busy: [active: boolean]; changed: [plan: FollowUpPlan]; actualSaved: [plan: FollowUpPlan, nodeId: string] }>()
const messages = ref<FollowUpMessage[]>([])
const transcript = computed(() => projectTranscript(messages.value, row => row.question, row => row.answer))
const latestQuestion = computed(() => messages.value.at(-1)?.pendingQuestion)
async function answerPending(value: string, expectedId?: string) {
  if (pending.value || !latestQuestion.value || (expectedId && expectedId !== latestQuestion.value.id)) throw new Error('待答问题已更新')
  await ask(value, [], '', expectedId)
  if (error.value) throw new Error(error.value)
}
const history = ref<HTMLElement>()
const question = ref('')
const pending = ref('')
const loading = ref(true)
const error = ref('')
const deleted = ref(false), ready = ref(false), organizing = ref(false)
const references=ref<ResourceRef[]>([]),shareProject=ref(''),sharing=useProjectSharing()
const reply=reactive(useReplyStream())
const editingActual = ref(false), actualProposal = ref<FollowUpActualAction>()
const targetNode = ref<string>()
const localPlan = shallowRef<FollowUpPlan>()
const plan = computed(() => props.plan ?? localPlan.value)
const receipt = shallowRef<{ plan: FollowUpPlan; nodeId: string }>()
watch(() => props.plan, updated => { if (updated !== receipt.value?.plan) receipt.value = undefined })
const savingActual = ref(false)

function formBusy(value: boolean) {
  savingActual.value = value
  emit('busy', value || !!pending.value)
}

function openActualForm(proposal?: FollowUpActualAction, nodeId?: string) {
  actualProposal.value = proposal
  targetNode.value = nodeId
  editingActual.value = true
  receipt.value = undefined
}
function actualSaved(plan: FollowUpPlan, nodeId: string) {
  receipt.value = { plan, nodeId }
  localPlan.value = plan
  emit('changed', plan)
  emit('actualSaved', plan, nodeId)
  void scroll(true)
}

let followLatest=true,detachScroll=()=>{}
watch([()=>props.scrollTarget,history],()=>{
  detachScroll();followLatest=true
  const target=props.scrollTarget??history.value
  if(!target)return
  const track=()=>{followLatest=target.scrollHeight-target.clientHeight-target.scrollTop<96}
  target.addEventListener('scroll',track,{passive:true})
  detachScroll=()=>target.removeEventListener('scroll',track)
},{flush:'post'})
onBeforeUnmount(()=>detachScroll())
async function scroll(force=false) {
  if(force)followLatest=true
  await nextTick()
  const target=props.scrollTarget??history.value
  if(target&&followLatest)target.scrollTop=target.scrollHeight
}

async function load() {
  loading.value = true; ready.value = false; error.value = ''
  try {
    const entry = await readConversationOrganization(props.historyKind, props.contractId)
    deleted.value = entry.state === 'DELETED'
    if (!deleted.value) {
      if (!entry.conversationStarted) await startConversation(entry.kind, entry.subjectId)
      messages.value = await loadFollowUpChat(props.contractId)
      references.value=(messages.value.at(-1)?.references||[]).slice(0,8)
      if (!props.plan) localPlan.value = await loadFollowUp(props.contractId)
      ready.value = true
    }
  }
  catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false; void scroll(true) }
}
onMounted(load)

async function changeDeleted(value: boolean) {
  if (value) {
    try { await confirmAction('将这段跟进对话移到已删除，可恢复查看。', '删除跟进对话', { type: 'warning', confirmButtonText: '删除' }) } catch { return }
  }
  loading.value = true
  try {
    const entry = await readConversationOrganization(props.historyKind, props.contractId)
    await saveConversationOrganization(props.historyKind, props.contractId,
      { version: entry.version, category: entry.category, projectId: entry.projectId, state: value ? 'DELETED' : 'ACTIVE' })
    messages.value = []; receipt.value = undefined; localPlan.value = undefined; await load()
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}

async function ask(message?: string,contextReferences:ResourceRef[]=references.value,sharedProjectId=shareProject.value,expectedQuestionId?:string) {
  const text = message ?? question.value.trim()
  if (!text || pending.value || loading.value || !ready.value || deleted.value) return
  error.value = ''
  question.value = ''
  pending.value = text
  reply.begin()
  emit('busy', true)
  void scroll(true)
  try {
    const answer = await askFollowUp(props.contractId, text,contextReferences,event=>{reply.receive(event);void scroll()},expectedQuestionId)
    reply.complete(answer.text)
    messages.value.push({ question: text, answer: answer.text,pendingQuestion:answer.pendingQuestion,references:answer.references, actions:answer.actions, recordedAt: new Date().toISOString() })
    if(answer.actions?.length === 1)openActualForm(answer.actions[0])
    if(sharedProjectId)await sharing.share(sharedProjectId,text,answer.text,answer.references||contextReferences)
    try { await recordConversationActivity(props.historyKind, props.contractId) }
    catch (failure) { error.value = '回复已保存，最近对话更新失败：' + errorMessage(failure) }
  } catch (failure) {
    reply.fail()
    error.value = errorMessage(failure)
    if (expectedQuestionId) { try { messages.value = await loadFollowUpChat(props.contractId) } catch { messages.value = [] } }
    else question.value = text
  } finally {
    pending.value = ''
    emit('busy', savingActual.value)
    void scroll()
  }
}
</script>

<template>
  <section class="follow-up-chat" :class="{ 'follow-up-chat-inline': !!composerTarget }" aria-label="合同跟进对话">
    <div class="admin-section-toolbar">
      <ElButton v-if="ready && historyKind !== 'CONTRACT_DRAFT'" text :disabled="loading || !!pending" @click="organizing = true">整理对话</ElButton>
      <ElButton v-if="ready && plan?.nodes.some(n => n.canEditActual && n.state !== 'STOPPED' && (n.kind === 'DELIVERY' || n.kind === 'PAYMENT'))" text :disabled="loading || !!pending" @click="openActualForm()">修改履约记录</ElButton>
      <ElButton v-if="ready && historyKind !== 'CONTRACT_DRAFT'" text type="danger" :disabled="loading || !!pending" @click="changeDeleted(true)">删除对话</ElButton>
    </div>
    <template v-if="deleted"><ElAlert title="这段跟进对话已删除" type="info" :closable="false" /><ElButton :disabled="loading" @click="changeDeleted(false)">恢复跟进对话</ElButton></template>
    <ElButton v-if="error && !ready && !deleted && !loading" @click="load()">重新读取对话</ElButton>
    <div v-if="ready && (messages.length || pending)" ref="history" class="follow-up-chat-history">
      <div v-for="({source: message, prompt: userText, answer}, index) in transcript" :key="index" class="follow-up-chat-turn">
        <AgentMessage role="user" label="你"><span class="follow-up-user-label">你</span><UserMessage class="contract-message-text" :text="userText" /></AgentMessage>
        <AgentMessage role="assistant" label="脉络助手">
        <MessageMarkdown class="contract-message-text" :text="answer" />
        <div v-if="message.actions?.length" class="follow-up-form-actions">
          <ElButton v-for="action in message.actions" :key="action.nodeId" :disabled="!!pending" @click="openActualForm(action)">核对并修改 · {{ action.label }}</ElButton>
        </div>
        <ReferenceSources :references="message.references" />
        <SpeechPlayback v-if="index<messages.length-1 || reply.active || !reply.audioState || reply.audioState==='stopped' || reply.audioError" :context-key="contractId" :text="answer" :disabled="!!pending" />
        </AgentMessage>
      </div>
      <div v-if="pending && reply.active" class="follow-up-chat-turn">
        <AgentMessage role="user" label="你"><span class="follow-up-user-label">你</span><UserMessage class="contract-message-text" :text="pending" /></AgentMessage>
        <AgentMessage role="assistant" label="脉络助手">
        <ReplyProgress :text="reply.text" :status="reply.status" :active="reply.active" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" />
        </AgentMessage>
      </div>
    </div>
    <ReplyProgress v-if="!reply.active && reply.audioState" :text="error && reply.phase !== 'complete' ? reply.text : ''" :status="reply.status" :active="false" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" />
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <ContractFollowUpPriorities v-if="plan && !deleted" :plan="plan" :disabled="loading || !!pending" :show-archive="!isRecordedAcceptance(receipt?.plan, receipt?.nodeId)"
      @edit="id => openActualForm(undefined, id)" />
    <ContractActualReceipt v-if="receipt && !deleted" :plan="receipt.plan" :node-id="receipt.nodeId" @dismiss="receipt = undefined" />
    <p v-if="sharing.warning.value" role="alert">{{sharing.warning.value}}<ElButton link :loading="sharing.sharing.value" @click="sharing.retry">重试项目共享</ElButton></p>
    <Teleport :to="composerTarget ?? 'body'" :disabled="!composerTarget">
      <PendingQuestionPanel v-if="latestQuestion && !deleted && !pending && !loading" :session-id="contractId" :question="latestQuestion" :submit="answerPending" />
      <AgentComposer v-if="ready && !deleted" v-model="question" v-model:references="references" v-model:share-project="shareProject" :context-key="contractId" :max-length="16000" label="合同消息"
        :speech-context="['合同履约对话',...messages.slice(-2).map(message=>message.question),speechContext].filter(Boolean).join('\n').slice(-2800)" placeholder="询问合同内容或履约情况…" :disabled="loading || !!pending" :busy="!!pending" @send="ask" />
    </Teleport>
    <ConversationOrganizer v-if="organizing" :kind="historyKind" :subject-id="contractId" title="合同履约跟进对话" @close="organizing = false" @saved="organizing = false" />
    <ContractChatActualForm v-if="editingActual" :contract-id="contractId" :node-id="targetNode" :proposal="actualProposal" @close="editingActual = false" @changed="actualSaved" @busy="formBusy" />
  </section>
</template>

<style scoped>
.follow-up-chat, .follow-up-chat-composer { display: grid; gap: var(--space-2); }
.follow-up-chat-composer .el-button { justify-self: end; }
.follow-up-chat-history { max-height: 440px; overflow-y: auto; display: grid; gap: 24px; padding: 4px 2px; }
.follow-up-chat-turn { display: grid; gap: 18px; min-width: 0; }
.follow-up-user-label { flex-basis: 100%; text-align: right; color: var(--muted); font-size: 11px; }
.follow-up-chat-history :deep(.agent-message-user .contract-message-text) { max-width: 88%; background: var(--brand-soft); border: 1px solid color-mix(in srgb, var(--brand) 12%, var(--line)); }
.follow-up-chat-history :deep(.agent-message-assistant .agent-message-content) { padding-left: 25px; }
.follow-up-form-actions { display: flex; gap: 8px; flex-wrap: wrap; margin: 12px 0; }
.follow-up-chat-inline .follow-up-chat-history { max-height: none; overflow: visible; }
</style>

