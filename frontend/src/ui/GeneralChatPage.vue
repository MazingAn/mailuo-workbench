<script setup lang="ts">
import { computed, inject, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, RouterLink, useRoute, useRouter } from 'vue-router'
import { ElButton, ElMessage } from 'element-plus'
import { generalConversations, type GeneralConversation, type NewGeneralTurn } from '../api/general-conversations'
import { errorMessage, WorkstationError } from '../api/workstation'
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
import { projectActions } from '../application/projects'
import { resourceActions } from '../application/resources'
import ChatActionCard from '../agent/ChatActionCard.vue'
import OfficeChatCard from '../agent/OfficeChatCard.vue'
import ContractProjectCard from '../agent/ContractProjectCard.vue'
import { confirmationIntent, unverifiedBusinessClaim } from '../application/chat-confirmation'
import { projectTranscript } from '../application/dsh-transcript.mjs'
import type { WorkstationProjection } from '../api/pending-input'
import PendingQuestionPanel from '../agent/PendingQuestionPanel.vue'
import ReplyProgress from '../agent/ReplyProgress.vue'

const route = useRoute(), router = useRouter()
const workspace = inject(workspaceSlotsKey)
const routeId = computed(() => typeof route.params.id === 'string' ? route.params.id : '')
const current = shallowRef<GeneralConversation>()
const pendingInput = shallowRef<WorkstationProjection | null>(null)
const pendingError = ref('')
const transcript = computed(() => projectTranscript(current.value?.turns || [], turn => turn.prompt,
  turn => turn.projection?.turnId === turn.id ? turn.projection.answer : turn.response, turn => turn.sessionEvents))
let pendingRead = 0
async function refreshPending(id: string) {
  const request = ++pendingRead
  pendingInput.value = null
  pendingError.value = ''
  try {
    const projection = await withSession(() => generalConversations.pending(id))
    if (!disposed && request === pendingRead && current.value?.id === id && projection?.turnId === current.value.turns.at(-1)?.id) pendingInput.value = projection
  } catch (failure) {
    if (!disposed && request === pendingRead && current.value?.id === id) pendingError.value = errorMessage(failure)
  }
}
async function answerPending(value: string, expectedId?: string) {
  if (sending.value || !pendingInput.value?.question || (expectedId && expectedId !== pendingInput.value.turnId)) throw new Error('待答问题已更新')
  await send(value, [], '', expectedId)
  if (sendError.value) throw new Error(sendError.value)
}
const prompt = ref(''), pendingPrompt = ref(''), unsaved = shallowRef<NewGeneralTurn>()
const sending = ref(false), loading = ref(false)
const readError = ref(''), sendFailure = shallowRef<unknown>()
const sendError = computed(() => sendFailure.value ? errorMessage(sendFailure.value) : '')
const modelAccessDenied = computed(() => {
  const error = sendFailure.value
  return error instanceof WorkstationError && error.code === 'INTENT_NOT_AUTHORIZED' ? error : undefined
})
const navigationLinks = computed(() => workspace?.navigationLinks.value ?? [])
const composer = ref<InstanceType<typeof AgentComposer>>(), history = ref<HTMLElement>()
const organizing = ref(false)
const references=ref<ResourceRef[]>([]),shareProject=ref(''),sharing=useProjectSharing()
const projectId = ref(''), projectName = ref(''), stageName = ref('')
const stageId = computed(() => typeof route.query.stage === 'string' ? route.query.stage : '')
const contextHeading = computed(() => {
  if (!projectId.value) return ''
  if (stageId.value) return stageName.value ? `阶段对话 · ${stageName.value}` : '阶段对话'
  return projectName.value ? `项目对话 · ${projectName.value}` : '项目对话'
})
watch(projectId, async (id, _, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  projectName.value = ''
  if (!id) return
  const labels = await resourceActions.labels([{kind:'PROJECT',id}]).catch(() => [])
  if (active) projectName.value = labels.find(label => label.reference.kind === 'PROJECT' && label.reference.id === id)?.title || ''
})
function returnToProject() {
  const tab = typeof route.query.fromTab === 'string' ? route.query.fromTab : 'execution'
  const stage = stageId.value || (typeof route.query.fromStage === 'string' ? route.query.fromStage : undefined)
  return router.push({name:'project-detail', params:{id:projectId.value}, query:{step:tab,stage}})
}
type ActionCard = { review(): void; confirm?(): Promise<void> }
const actionCards = new Map<string,ActionCard>()
function registerCard(id:string,card:unknown) {
  if(card)actionCards.set(id,card as ActionCard)
  else actionCards.delete(id)
}
let loadSequence = 0, disposed = false
let pendingCardScroll = '', followReply = true
const reply=reactive(useReplyStream())
const location = (id = '') => ({ name: 'general-chat', params: { id } })
const emptyChat = computed(() => !routeId.value && !current.value && !route.query.project && !loading.value && !sending.value && !readError.value && !sendError.value)

function reset() {
  pendingRead++; pendingInput.value = null; pendingError.value = ''
  pendingCardScroll = ''
  reply.fail();reply.text='';reply.audioState=''
  current.value = undefined; prompt.value = ''; pendingPrompt.value = ''; unsaved.value = undefined
  sendFailure.value = undefined; readError.value = ''
  references.value=[];shareProject.value='';projectId.value='';stageName.value=''
  sharing.reset()
}
async function load(id: string) {
  const sequence = ++loadSequence
  if (id && current.value?.id === id) return
  reset(); loading.value = !!id
  if (!id) {
    const project = route.query.project, stage = route.query.stage
    if (typeof project !== 'string') return
    projectId.value = project
    references.value = [{ kind: 'PROJECT', id: project }]
    if (typeof stage !== 'string') { shareProject.value = project; return }
    loading.value = true
    try {
      const execution = await projectActions.execution(project)
      if (disposed || sequence !== loadSequence) return
      const step = execution.plan.steps.find(item => item.id === stage)
      if (!step) throw new Error('项目执行阶段已更新，请返回执行引导重新选择')
      stageName.value = step.title
      prompt.value = `我正在办理「${step.title}」阶段。请结合当前项目和我引用的资料，帮我核对下一步要做什么、要找谁确认、要留下什么依据。`
    } catch (failure) {
      if (!disposed && sequence === loadSequence) readError.value = errorMessage(failure)
    } finally { if (sequence === loadSequence) loading.value = false }
    return
  }
  try {
    const organization = await readConversationOrganization('GENERAL', id)
    if (organization.state === 'DELETED') throw new Error('这条对话已删除，可到“对话历史”的已删除列表恢复')
    const item = await withSession(() => generalConversations.read(id))
    if (!disposed && sequence === loadSequence) {
      current.value = item
      void refreshPending(id)
      projectId.value = organization.projectId || ''
      references.value=organization.projectId?[{kind:'PROJECT',id:organization.projectId}]:[]
      const draft = workspace?.blockedChatDrafts.get(id)
      if (draft && draft.employeeId === viewer.value?.employeeId && draft.previousTurnId === item.turns.at(-1)?.id) {
        prompt.value = draft.text
        references.value = [...draft.references]
        shareProject.value = draft.shareProject
        await nextTick()
        if (disposed || sequence !== loadSequence || viewer.value?.employeeId !== draft.employeeId) return
        composer.value?.restoreDraftAttachments(draft.attachments)
      } else if (draft) workspace?.blockedChatDrafts.delete(id)
      if (projectId.value && stageId.value) {
        const execution = await projectActions.execution(projectId.value).catch(() => undefined)
        if (disposed || sequence !== loadSequence) return
        stageName.value = execution?.plan.steps.find(step => step.id === stageId.value)?.title || ''
      }
      await scrollDown()
    }
  } catch (error) { if (!disposed && sequence === loadSequence) readError.value = errorMessage(error) }
  finally { if (sequence === loadSequence) loading.value = false }
}
function nearBottom() {
  const element = history.value
  return !element || element.scrollHeight - element.clientHeight - element.scrollTop < 80
}
function trackScroll() { followReply = nearBottom() }
async function scrollDown(followUser = false) {
  await nextTick()
  const element = history.value
  if (element && (!followUser || followReply)) element.scrollTop = element.scrollHeight
}
function cardLoaded(id: string) {
  if (pendingCardScroll !== id) return
  pendingCardScroll = ''
  // The card emits before Vue lays out the fetched candidates. Measure the reader's
  // position against the short placeholder, then follow the expanded card once.
  if (followReply && nearBottom()) void scrollDown(true)
}
async function canNavigate() {
  if (!viewer.value) return true
  if (sending.value) { ElMessage.info('请等待本轮对话完成'); return false }
  const item = current.value
  const draft = item && workspace?.blockedChatDrafts.get(item.id)
  if (workspace && item && draft && draft.employeeId === viewer.value.employeeId) {
    const attachments = composer.value?.draftAttachments() ?? []
    if (prompt.value.trim() || attachments.length) {
      workspace.blockedChatDrafts.set(item.id, {
        ...draft, text: prompt.value, attachments, references: [...references.value], shareProject: shareProject.value,
      })
    } else workspace.blockedChatDrafts.delete(item.id)
  }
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
watch([routeId,()=>route.query.project,()=>route.query.stage], ([id]) => { void load(id) }, { immediate: true })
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
  pendingRead++; pendingInput.value = null; pendingError.value = ''
  refreshRecentConversations()
  if(turn.shareProjectId)await sharing.share(turn.shareProjectId,turn.prompt,turn.response,turn.references||[])
}
async function retrySave() {
  if (sending.value || !unsaved.value) return
  sending.value = true; sendFailure.value = undefined
  try { await storeReply() }
  catch (error) { sendFailure.value = error }
  finally { sending.value = false }
}
async function send(message?: string,contextReferences:ResourceRef[]=references.value,sharedProjectId=shareProject.value,expectedPreviousTurnId?:string) {
  const text = message ?? prompt.value.trim()
  const employeeId = viewer.value?.employeeId
  const associatedProjectId=typeof route.query.project==='string'?route.query.project:sharedProjectId
  if (!text || sending.value || loading.value || readError.value || unsaved.value) return
  const last=current.value?.turns.at(-1)
  const actionable = last?.parts?.filter(part => part.actionDraft) ?? []
  const choices = last?.actionDraft ? [last] : actionable
  const pending = choices.filter(part => confirmationIntent(text,part))
  if(pending.length > 1){sendFailure.value=new Error('这条答复里有多项待确认事项，请选择对应办理卡。');return}
  const target = pending[0]
  const intent=confirmationIntent(text,target)
  if(intent && target){
    const card=actionCards.get(target.id)
    if(!card){sendFailure.value=new Error('请重开对话，读取工作站办理卡后再确认。');return}
    sendFailure.value=undefined;prompt.value=''
    if(intent==='review' || !card.confirm){card.review();return}
    sending.value=true
    try{await card.confirm()}finally{sending.value=false}
    return
  }
  const selectedStage=typeof route.query.stage==='string'?route.query.stage:undefined
  pendingCardScroll = ''
  followReply = nearBottom()
  sending.value = true; sendFailure.value = undefined; pendingPrompt.value = text; prompt.value = '';reply.begin()
  try {
    if (!current.value) {
      const item = await withSession(() => generalConversations.create(conversationTitle(text)))
      if (disposed) return
      current.value = item
      await router.replace({...location(item.id),query:projectId.value ? {
        project:projectId.value, stage:selectedStage, fromTab:route.query.fromTab, fromStage:route.query.fromStage,
      } : undefined})
      if(associatedProjectId)await saveConversationOrganization('GENERAL',item.id,{version:0,category:null,projectId:associatedProjectId,state:'ACTIVE'})
      refreshRecentConversations()
    }
    const id = current.value.id
    await scrollDown(true)
    const hasExplicitReferences = contextReferences.some(ref => ref.kind !== 'PROJECT' || ref.id !== projectId.value)
    const answer = await withSession(() => generalConversations.ask(id, text,contextReferences,event=>{if(!disposed){reply.receive(event);void scrollDown(true)}},selectedStage,expectedPreviousTurnId,hasExplicitReferences))
    if (disposed) return
    workspace?.blockedChatDrafts.delete(id)
    reply.complete('committedTurn' in answer ? answer.committedTurn.projection?.answer ?? answer.response : answer.response)
    if ('committedTurn' in answer) {
      const turn = answer.committedTurn
      const item = current.value
      if (item?.id === id && !item.turns.some(existing => existing.id === turn.id)) {
        const linkCard = [turn,...(turn.parts || [])].find(part => part.actionDraft?.kind === 'CONTRACT_PROJECT')
        if (linkCard) pendingCardScroll = linkCard.id
        current.value = { ...item, updatedAt: turn.createdAt, turns: [...item.turns, turn] }
      }
      pendingRead++; pendingError.value = ''
      pendingInput.value = turn.projection?.turnId === turn.id ? turn.projection : null
      if (turn.projectionUnavailable) void refreshPending(id)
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
    if (!disposed && employeeId === viewer.value?.employeeId) {
      sendFailure.value = error
      if (!unsaved.value && !expectedPreviousTurnId) prompt.value = text
      if (workspace && employeeId && modelAccessDenied.value && current.value && !expectedPreviousTurnId && !unsaved.value) {
        workspace.blockedChatDrafts.set(current.value.id, {
          employeeId, previousTurnId: current.value.turns.at(-1)?.id,
          text, attachments: [], references: [...contextReferences], shareProject: sharedProjectId,
        })
      }
      if (expectedPreviousTurnId && current.value) void refreshPending(current.value.id)
    }
  } finally {
    pendingPrompt.value = ''; sending.value = false
    if (!disposed) { await scrollDown(true); composer.value?.focus() }
  }
}
</script>

<template>
  <ConversationHistoryPage v-if="route.query.manage === '1'" />
  <section v-else class="general-chat" :class="{ 'is-empty-chat': emptyChat }" aria-label="普通对话">
    <div ref="history" class="general-history" @scroll.passive="trackScroll">
      <header class="mw-thread-heading">
        <div><span v-if="current && contextHeading" class="chat-context">{{ contextHeading }}</span>
          <h1>{{ current?.title || contextHeading || (emptyChat ? '发起新对话' : '普通对话') }}</h1></div>
        <div class="chat-heading-actions"><ElButton v-if="projectId" text :disabled="sending" @click="returnToProject">{{ stageId ? '返回当前阶段' : '返回项目' }}</ElButton>
          <ElButton v-if="current" text :disabled="sending || !!unsaved" @click="organizing = true">整理对话</ElButton></div>
      </header>
      <p v-if="loading" role="status">正在读取对话…</p>
      <p v-else-if="readError" role="alert">{{ readError }} <ElButton link @click="load(routeId)">重试</ElButton></p>
      <p v-if="current?.hiddenTurns" role="status">有 {{current.hiddenTurns}} 轮对话引用的资料目前不可访问，相关内容暂不显示。</p>
      <template v-for="{source: turn, prompt: userText, answer} in transcript" :key="turn.id">
        <AgentMessage role="user"><UserMessage class="general-question" :text="userText" /></AgentMessage>
        <AgentMessage role="assistant">
          <ContractProjectCard v-if="turn.actionDraft?.kind==='CONTRACT_PROJECT'" :ref="card=>registerCard(turn.id,card)"
            :draft="turn.actionDraft" :conversation-id="routeId" :turn-id="turn.id" @loaded="cardLoaded(turn.id)" />
          <OfficeChatCard v-else-if="turn.actionDraft?.kind==='OFFICE_REQUEST'" :ref="card=>registerCard(turn.id,card)"
            :draft="turn.actionDraft" :conversation-id="routeId" :turn-id="turn.id" />
          <ChatActionCard v-else-if="turn.actionDraft" :ref="card=>registerCard(turn.id,card)" :draft="turn.actionDraft" :request-id="turn.id" />
          <section v-else-if="unverifiedBusinessClaim(turn)" class="unverified-turn" aria-label="历史答复缺少工作站回执"><strong>历史答复缺少工作站回执</strong><p>办理结果需到对应业务记录核对。</p><details><summary>查看当时的答复</summary><MessageMarkdown :text="answer" /></details></section>
          <MessageMarkdown v-else :text="answer" />
          <template v-for="part in turn.parts" :key="part.id">
            <ContractProjectCard v-if="part.actionDraft?.kind==='CONTRACT_PROJECT'" :ref="card=>registerCard(part.id,card)"
              :draft="part.actionDraft" :conversation-id="routeId" :turn-id="part.id" @loaded="cardLoaded(part.id)" />
            <OfficeChatCard v-else-if="part.actionDraft?.kind==='OFFICE_REQUEST'" :ref="card=>registerCard(part.id,card)"
              :draft="part.actionDraft" :conversation-id="routeId" :turn-id="part.id" />
            <ChatActionCard v-else-if="part.actionDraft" :ref="card=>registerCard(part.id,card)" :draft="part.actionDraft" :request-id="part.id" />
          </template>
          <ReferenceSources :references="turn.references" /><SpeechPlayback v-if="!turn.actionDraft && !unverifiedBusinessClaim(turn) && (turn.id!==current?.turns.at(-1)?.id || sending || !reply.audioState || reply.audioState==='stopped' || reply.audioError)" :context-key="current?.id" :text="answer" :disabled="sending" />
        </AgentMessage>
      </template>
      <AgentMessage v-if="pendingPrompt || unsaved" role="user"><UserMessage class="general-question" :text="pendingPrompt || unsaved?.prompt || ''" /></AgentMessage>
      <AgentMessage v-if="unsaved" role="assistant"><MessageMarkdown :text="unsaved.response" /></AgentMessage>
      <AgentMessage v-else-if="pendingPrompt || (sendError && reply.text)" role="assistant"><ReplyProgress :text="reply.text" :status="reply.status" :active="reply.active" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" /></AgentMessage>
      <ReplyProgress v-if="!pendingPrompt && !sendError && reply.audioState" text="" :status="reply.status" :active="false" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" />
      <section v-if="modelAccessDenied" class="model-access" aria-label="模型使用权限">
        <div role="alert">
          <strong>当前账号未获授权使用公司的默认模型</strong>
          <p>请联系管理员，在“大模型配置”的“员工授权”中为你的账号开通默认模型后重新发送。</p>
        </div>
        <template v-if="navigationLinks.length">
          <p>你可以直接打开以下工作台入口。</p>
          <nav aria-label="当前可用的工作台入口">
            <RouterLink v-for="link in navigationLinks" :key="link.label" :to="link.to">{{ link.label }}</RouterLink>
          </nav>
        </template>
        <p v-else>当前账号暂无可打开的工作台入口。</p>
        <small v-if="modelAccessDenied.requestId">请求编号 {{ modelAccessDenied.requestId }}</small>
      </section>
      <p v-else-if="sendError" class="general-error" role="alert">{{ unsaved ? '回复尚未保存。' : '' }}{{ sendError }}
        <ElButton v-if="unsaved" link :disabled="sending" @click="retrySave">重试保存</ElButton>
      </p>
    </div>
    <p v-if="sharing.warning.value" class="general-error" role="alert">{{sharing.warning.value}}<ElButton link :loading="sharing.sharing.value" @click="sharing.retry">重试项目共享</ElButton></p>
    <PendingQuestionPanel v-if="!sending && !unsaved && current && pendingInput?.question" :session-id="current.id"
      :question="pendingInput.question" :submit="answerPending" />
    <p v-if="pendingError && current" role="alert">待答问题读取失败。<ElButton link @click="refreshPending(current.id)">重试</ElButton></p>
    <AgentComposer ref="composer" v-model="prompt" v-model:references="references" v-model:share-project="shareProject" :busy="sending" :disabled="sending || loading || !!readError || !!unsaved"
      :speech-context="[current?.title,...(current?.turns.slice(-2)||[]).map(turn=>turn.prompt)].join('\n').slice(-2800)" :context-key="current?.id" :max-length="16000" label="普通消息" :placeholder="emptyChat ? '输入问题，或引用项目、合同和资料…' : '输入消息…'" @send="send" />
    <ConversationOrganizer v-if="organizing && current" kind="GENERAL" :subject-id="current.id" :title="current.title" @close="organizing = false" @saved="organizing = false; refreshRecentConversations()" />
  </section>
</template>

<style scoped>
.general-chat { margin: auto; height: 100%; max-width: 820px; min-height: 0; display: flex; flex-direction: column; padding: 0 clamp(6px, 3vw, 36px) 12px; gap: 14px; }
.general-history { flex: 1; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 18px; padding: 28px 4px 6px; }
.general-history .mw-thread-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px 16px; padding: 0 0 12px; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.chat-context { color: var(--muted); font-size: 13px; }
.chat-heading-actions { display: flex; flex-wrap: wrap; }
.is-empty-chat { justify-content: center; }
.is-empty-chat .general-history { flex: 0 0 auto; overflow: visible; padding: 0 3px; gap: 0; }
.is-empty-chat .mw-thread-heading { border: 0; padding: 0; }
@media (max-height: 480px) { .is-empty-chat { justify-content: flex-start; padding-top: 14px; } }
.general-question { width: fit-content; max-width: 90%; padding: 8px 12px; background: var(--mw-hover); border-radius: 12px 12px 3px; }
.unverified-turn { padding:12px 14px; border:1px solid var(--line); border-radius:8px; }
.unverified-turn p,.unverified-turn summary { color:var(--muted); margin:6px 0; }
.unverified-turn summary { cursor:pointer; }
.general-error { color: var(--el-color-danger); }
.model-access { padding: 14px 16px; border: 1px solid var(--line); border-radius: 8px; }
.model-access p { margin: 6px 0; }
.model-access nav { display: flex; flex-wrap: wrap; gap: 6px 16px; }
.model-access small { display: block; margin-top: 8px; color: var(--muted); overflow-wrap: anywhere; }
.model-access a { color: var(--el-color-primary); text-decoration: underline; text-underline-offset: 3px; }
</style>

