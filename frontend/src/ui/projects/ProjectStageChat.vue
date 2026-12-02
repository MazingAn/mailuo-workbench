<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, RouterLink, useRoute } from 'vue-router'
import { ElButton, ElInput, ElMessage } from 'element-plus'
import { ChevronLeft } from 'lucide-vue-next'
import AgentComposer from '../../agent/AgentComposer.vue'
import AgentMessage from '../../agent/AgentMessage.vue'
import UserMessage from '../../agent/UserMessage.vue'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import ReferenceSources from '../../agent/ReferenceSources.vue'
import SpeechPlayback from '../../agent/SpeechPlayback.vue'
import ReplyProgress from '../../agent/ReplyProgress.vue'
import { useReplyStream } from '../../application/reply-stream'
import { projectTranscript } from '../../application/dsh-transcript.mjs'
import { projectActions } from '../../application/projects'
import { takeStageLaunch } from '../../application/business-conversation'
import { mergedStageRecord } from '../../application/stage-record'
import { viewer } from '../../application/session'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { confirmAction } from '../primitives/confirm-action'
import type { ExecutionView, StageCoachInput, StageTopic, StageTopicRequest, StageTopicTurn, StageSourceRef } from '../../api/projects'

const route = useRoute()
const project = computed(() => String(route.params.id)), stage = computed(() => String(route.params.stageId))
const topic = shallowRef<StageTopic>(), execution = shallowRef<ExecutionView>()
const loading = ref(false), pending = ref(''), saving = ref(false), error = ref(''), question = ref('')
const history = ref<HTMLElement>(), reply = reactive(useReplyStream()), retry = shallowRef<StageTopicRequest>()
const review = ref<{turn:StageTopicTurn; evidence:string; note:string}>()
const step = computed(() => execution.value?.plan.steps.find(row => row.id === stage.value))
const last = computed(() => topic.value?.turns.at(-1))
const transcript = computed(() => projectTranscript(topic.value?.turns || [], turn =>
  turn.intent === 'start' ? '带我办理这个阶段' : turn.question, turn => turn.reply.answer))
const busy = computed(() => loading.value || !!pending.value || saving.value)
const changes = computed(() => {
  const form = review.value, current = step.value
  if (!form || !current) return false
  return (!!form.turn.reply.evidenceDraft && form.evidence.trim() !== (current.evidence || '').trim())
    || (!!form.turn.reply.noteDraft && form.note.trim() !== (current.note || '').trim())
})
let generation = 0
async function scrollDown() {
  await nextTick()
  if (history.value) history.value.scrollTop = history.value.scrollHeight
}
function clear() {
  topic.value = undefined; execution.value = undefined; review.value = undefined; retry.value = undefined
}
function report(failure:unknown) {
  if (failure instanceof WorkstationError && [400,401,403,404,409,422].includes(failure.status)) clear()
  error.value = errorMessage(failure)
}
async function load(launch?: ReturnType<typeof takeStageLaunch>) {
  const token = ++generation, projectId = project.value, stageId = stage.value
  clear(); error.value = ''; question.value = ''; pending.value = ''; saving.value = false
  reply.fail(); reply.audioState = ''; reply.audioError = ''
  loading.value = !!viewer.value
  if (!viewer.value) return
  try {
    const [plan, conversation] = await Promise.all([projectActions.execution(projectId), projectActions.stageTopic(projectId, stageId)])
    if (token !== generation) return
    if (!plan.plan.steps.some(row => row.id === stageId)) throw new Error('阶段已变更，请返回项目重新选择')
    execution.value = plan; topic.value = conversation; loading.value = false
    if (launch?.question) await send(launch.question,undefined,undefined,launch.selectedSources)
    else if (launch && !conversation.turns.length) await start()
    else await scrollDown()
  } catch (failure) {
    if (token === generation) { report(failure); if (launch?.question) question.value = launch.question }
  } finally { if (token === generation) loading.value = false }
}
watch([project, stage, viewer], () => {
  void load(takeStageLaunch(project.value,stage.value))
}, {immediate:true,flush:'sync'})
onBeforeUnmount(() => { ++generation })
async function leave() {
  if (!viewer.value) return true
  if (saving.value) { ElMessage.info('正在保存阶段记录'); return false }
  if (!review.value || !changes.value) return true
  try {
    await confirmAction('离开后将放弃本次编辑，可以重新打开原草稿。','离开阶段对话',{confirmButtonText:'离开',cancelButtonText:'继续核对'})
    return true
  } catch { return false }
}
onBeforeRouteLeave(leave)
onBeforeRouteUpdate((to,from) => to.params.id !== from.params.id || to.params.stageId !== from.params.stageId ? leave() : true)

async function send(text:string, intent?:StageCoachInput['intent'], original?:StageTopicRequest, selectedSources?:StageSourceRef[]) {
  if (!text.trim() || busy.value || !topic.value) return
  const token = generation
  const input = original || {id:crypto.randomUUID(), after:last.value?.id || null, question:text.trim(), intent, selectedSources}
  pending.value = intent === 'start' ? '带我办理这个阶段' : text
  question.value = ''; error.value = ''; retry.value = undefined; reply.begin()
  void scrollDown()
  try {
    const result = await projectActions.askStageTopic(project.value,stage.value,input)
    if (token !== generation) return
    topic.value = result
    const answer = result.turns.at(-1)
    if (answer) reply.complete([answer.reply.answer,answer.reply.nextQuestion].filter(Boolean).join('\n'))
  } catch (failure) {
    if (token !== generation) return
    reply.fail(); report(failure)
    if (topic.value) { retry.value = input; if (!intent) question.value = text }
  } finally {
    if (token === generation) { pending.value = ''; void scrollDown() }
  }
}
function start() {
  if (!topic.value) return
  return send('请带我办理「'+topic.value.title+'」阶段。请结合当前项目材料和已登记的阶段情况，指出已知事实和依据，说明下一步该找谁核对哪件事，只追问一个尚未解决的问题。','start')
}
function prepareRecord() {
  const update = question.value.trim()
  return send(update || '请根据本阶段引用的项目资料和我已补充的事实整理办理记录，列出尚待核实的事项。', update ? 'record' : 'recordHistory')
}
function beginReview(turn:StageTopicTurn) {
  if (!execution.value?.canManage || execution.value.plan.version !== turn.version) return
  review.value = {turn,evidence:mergedStageRecord(turn.base.evidence,turn.reply.evidenceDraft),
    note:mergedStageRecord(turn.base.note,turn.reply.noteDraft)}
  void scrollDown()
}
async function save() {
  const form = review.value
  if (!form || busy.value || !changes.value || !execution.value?.canManage) return
  const token = generation, projectId = project.value, stageId = stage.value
  saving.value = true; error.value = ''
  try {
    const [plan, authorized] = await Promise.all([projectActions.execution(projectId),projectActions.stageTopic(projectId,stageId)])
    if (token !== generation) return
    const source = authorized.turns.find(row => row.id === form.turn.id)
    if (!source || !plan.canManage || plan.plan.version !== form.turn.version || authorized.version !== form.turn.version) {
      throw new WorkstationError(409,'阶段记录或资料权限已有变化，请重新载入并整理草稿')
    }
    const steps = plan.plan.steps.map(row => row.id !== stageId ? row : {...row,
      evidence:source.reply.evidenceDraft ? form.evidence.trim() || null : row.evidence,
      note:source.reply.noteDraft ? form.note.trim() || null : row.note})
    const saved = await projectActions.saveExecution(projectId,{version:plan.plan.version,historical:plan.plan.historical,steps})
    if (token !== generation) return
    execution.value = saved; review.value = undefined
    ElMessage.success('阶段办理记录已保存')
  } catch (failure) { if (token === generation) report(failure) }
  finally { if (token === generation) saving.value = false }
}
</script>

<template>
  <main class="stage-chat" aria-label="项目阶段办理对话">
    <header>
      <RouterLink class="back" :to="{name:'project-detail',params:{id:project},query:{step:'execution',stage}}"><ChevronLeft/>返回当前阶段</RouterLink>
      <div v-if="topic"><small>{{ topic.projectName }}</small><h1>{{ topic.title }} · 阶段办理</h1></div>
    </header>
    <div ref="history" class="history" aria-label="本阶段问答" tabindex="0">
      <p v-if="loading" role="status">正在读取当前阶段…</p>
      <ElButton v-if="topic && !topic.turns.length && !busy && !error" @click="start">开始办理这个阶段</ElButton>
      <template v-for="{source:turn,prompt,answer:body} in transcript" :key="turn.id">
        <AgentMessage role="user"><UserMessage :text="prompt" /></AgentMessage>
        <p v-if="turn.selectedSources?.length" class="chosen-sources">引用资料 · {{turn.selectedSources.map(ref => topic?.sources.find(s => s.id===ref.id && s.version===ref.version)?.title).filter(Boolean).join('、')}}</p>
        <AgentMessage role="assistant" label="项目阶段智能体">
          <MessageMarkdown :text="body" />
          <figure v-for="source in turn.reply.sources.filter(s=>s.quote)" :key="source.id"><figcaption>《{{source.title}}》</figcaption><blockquote>{{source.quote}}</blockquote></figure>
          <ReferenceSources :references="turn.reply.sources.map(s=>({kind:'DOCUMENT',id:s.id}))"/>
          <p v-if="turn.reply.nextQuestion" class="follow-up">{{turn.reply.nextQuestion}}</p>
          <ElButton v-if="execution?.canManage && turn.version===execution.plan.version && (turn.reply.evidenceDraft || turn.reply.noteDraft)"
            link :disabled="busy || !!review" @click="beginReview(turn)">核对办理草稿</ElButton>
          <SpeechPlayback v-if="turn.id !== last?.id || !reply.audioState || reply.audioState === 'stopped' || reply.audioError"
            :context-key="project+'/'+stage" :text="[turn.reply.answer,turn.reply.nextQuestion].filter(Boolean).join('\n')" :disabled="busy"/>
        </AgentMessage>
      </template>
      <AgentMessage v-if="pending" role="user"><UserMessage :text="pending"/></AgentMessage>
      <p v-if="pending" role="status">正在核对当前阶段和项目资料…</p>
      <ReplyProgress v-if="!pending && reply.audioState && topic?.turns.length" text="" status="" :active="false" :audio-state="reply.audioState" :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio"/>
      <p v-if="error" role="alert">{{error}}
        <ElButton v-if="retry && !busy" link @click="send(retry.question,retry.intent,retry)">重试本轮</ElButton>
        <ElButton v-else-if="!busy" link @click="load()">重新载入</ElButton></p>
      <section v-if="review" aria-label="核对办理草稿" class="draft">
        <strong>核对办理草稿</strong>
        <label v-if="review.turn.reply.evidenceDraft">成果依据<ElInput v-model="review.evidence" type="textarea" :autosize="{minRows:3,maxRows:8}" maxlength="3000"/></label>
        <label v-if="review.turn.reply.noteDraft">阶段说明<ElInput v-model="review.note" type="textarea" :autosize="{minRows:2,maxRows:8}" maxlength="3000"/></label>
        <div><ElButton :disabled="busy" @click="review=undefined">取消</ElButton><ElButton type="primary" :disabled="!changes || busy || review.evidence.length>3000 || review.note.length>3000" @click="save">确认保存到当前阶段</ElButton></div>
      </section>
    </div>
    <footer v-if="topic">
      <ElButton v-if="execution?.canManage && last && !review" link :disabled="busy" @click="prepareRecord">整理成办理记录</ElButton>
      <AgentComposer v-model="question" :key="project+'/'+stage" :max-length="16000" :context-key="project+'/'+stage" :allow-resource-picker="false"
        :speech-context="[topic.title,last?.reply.nextQuestion].filter(Boolean).join('\n')" :disabled="busy || !!review" :busy="!!pending"
        placeholder="说说办理进展，或回答当前阶段的问题…" label="阶段办理消息" @send="text => send(text)" />
    </footer>
  </main>
</template>

<style scoped>
.stage-chat{height:100%;min-height:0;max-width:820px;margin:auto;display:flex;flex-direction:column;padding:0 clamp(8px,3vw,32px) 10px;gap:8px}
header{flex:none;display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:4px 12px;padding:8px 0;border-bottom:1px solid var(--line)}
.back{display:inline-flex;align-items:center;font-size:13px;text-decoration:none;color:var(--muted)}.back svg{width:16px}
header h1{font-size:17px;margin:2px 0 0}header small,figcaption{font-size:12px;color:var(--muted)}
.history{flex:1;min-height:0;overflow:auto;display:flex;flex-direction:column;align-items:stretch;gap:14px;padding:7px 3px}
.chosen-sources{margin:0;font-size:12px;color:var(--muted)}.history>.el-button{align-self:flex-start}figure{margin:8px 0}blockquote{border-left:2px solid var(--line);margin:5px 0;padding-left:10px;font-size:13px}
footer,.draft{display:grid;gap:6px;min-width:0}footer{flex:none}footer>.el-button{justify-self:start}
.draft{padding:12px;border:1px solid var(--line);border-radius:8px}.draft label{display:grid;gap:5px}[role=alert]{color:var(--el-color-danger)}
</style>
