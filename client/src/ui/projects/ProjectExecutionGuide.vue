<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElInput } from 'element-plus'
import { useRouter } from 'vue-router'
import AgentComposer from '../../agent/AgentComposer.vue'
import AgentMessage from '../../agent/AgentMessage.vue'
import UserMessage from '../../agent/UserMessage.vue'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import ReferenceSources from '../../agent/ReferenceSources.vue'
import ReplyProgress from '../../agent/ReplyProgress.vue'
import SpeechPlayback from '../../agent/SpeechPlayback.vue'
import type { ExecutionStep, StageCoachInput, StageCoachReply, StageGuide } from '../../api/projects'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { projectActions } from '../../application/projects'
import { projectTranscript } from '../../application/dsh-transcript.mjs'
import PendingQuestionPanel from '../../agent/PendingQuestionPanel.vue'
import { useReplyStream } from '../../application/reply-stream'
import { primeReplyAudio } from '../../application/reply-speech'

const props = defineProps<{
  projectId: string; step: ExecutionStep; guide?: StageGuide; owner: string
  planVersion: number; savedStage: boolean; canEdit: boolean; active: boolean; saving: boolean
}>()
type RecordDraft = Pick<ExecutionStep, 'evidence' | 'note'>
const emit = defineEmits<{ adopt: [id: string, patch: Partial<RecordDraft>] }>()
type Turn = { question: string; displayQuestion: string; reply: StageCoachReply; version: number; original: string; base: RecordDraft; evidence: string; note: string }
function newSession() {
  return reactive({ question: '', turns: [] as Turn[], review: undefined as Turn | undefined, error: '' })
}
const router = useRouter()
const sessions = new Map<string, ReturnType<typeof newSession>>()
const session = shallowRef(newSession())
const transcript = computed(() => projectTranscript(session.value.turns, row => row.displayQuestion, row => row.reply.answer))
const stageQuestion = computed(() => {
  const last = session.value.turns.at(-1)?.reply
  if (!last?.historyId || !last.nextQuestion) return null
  return {id: last.historyId, question: last.nextQuestion, options: [], multiSelect: false as const}
})
async function answerStage(value: string) {
  if (!stageQuestion.value || pending.value || !props.active || props.saving) throw new Error('阶段问题已更新')
  await ask(value)
  if (session.value.error) throw new Error(session.value.error)
}
const pending = ref(''), reply = reactive(useReplyStream())
const coachPanel = ref<HTMLElement>(), historyPanel = ref<HTMLElement>()
const instructions = ref<HTMLElement>()
let generation = 0
const stageLabel = { TODO: '待开始', IN_PROGRESS: '进行中', BLOCKED: '受阻', DONE: '已完成', SKIPPED: '已跳过' }
const stageDraft = computed(() => {
  const { title, state, plannedOn, completedOn, evidence, note } = props.step
  return { title, state, plannedOn, completedOn, evidence, note }
})
const original = computed(() => JSON.stringify([stageDraft.value, props.step.ownerId]))
const stale = computed(() => !!session.value.review && (session.value.review.version !== props.planVersion || session.value.review.original !== original.value))
const overLimit = computed(() => {
  const review = session.value.review
  return !!review && (review.evidence.length > 3000 || review.note.length > 3000)
})
const changes = computed(() => {
  const patch: Partial<RecordDraft> = {}
  const review = session.value.review
  if (!review) return patch
  for (const field of ['evidence', 'note'] as const) {
    if (!review.reply[field === 'evidence' ? 'evidenceDraft' : 'noteDraft']) continue
    const text = review[field].trim() || null
    if (text !== (props.step[field]?.trim() || null)) patch[field] = text
  }
  return patch
})
const known = computed(() => [
  ['执行状态', stageLabel[props.step.state]], ['负责人', props.owner],
  ['计划日期', props.step.plannedOn], ['完成日期', props.step.completedOn],
  ['成果依据', props.step.evidence], ['阶段说明', props.step.note],
].filter(([, value]) => value))
const gaps = computed(() => {
  const missing: string[] = []
  if (!props.step.evidence && props.step.state !== 'SKIPPED') missing.push(props.guide?.evidence || '请找出能核对办理结果的交付物、材料编号或确认记录。')
  if (props.step.state === 'DONE' && !props.step.completedOn) missing.push('补上实际完成日期。')
  if (['BLOCKED', 'SKIPPED'].includes(props.step.state) && !props.step.note) missing.push('请说明具体原因，以及已联系谁处理。')
  return missing
})
function stopReply() {
  ++generation
  if (pending.value && !session.value.question) session.value.question = pending.value
  pending.value = ''
  reply.fail()
  reply.audioError = ''
}
watch([() => props.projectId, () => props.step.id, () => props.active], () => {
  stopReply()
  const key = JSON.stringify([props.projectId, props.step.id])
  const found = sessions.get(key) ?? newSession()
  sessions.set(key, found)
  session.value = found
}, { immediate: true, flush: 'sync' })
watch(() => props.planVersion, () => {
  for (const stage of sessions.values()) stage.review = undefined
  if (pending.value) stopReply()
}, { flush: 'sync' })
onBeforeUnmount(() => { ++generation })
async function revealLatest() {
  await nextTick()
  const panel = historyPanel.value
  if (panel) panel.scrollTop = panel.scrollHeight
}
function mergedText(existing: string | null, suggestion: string | null) {
  if (!suggestion) return ''
  const previous = existing ?? ''
  const sourceLabels = /^(?:(?:经办人原话(?:（待核对）)?|经办人前次反馈|未保存草稿|阶段记录|《[^》\n]+》(?:（来件原记）)?)[：:]\s*)+/u
  const sentences = (line: string) => line.trim().replace(sourceLabels, '').match(/[^。！？!?]+[。！？!?]*/gu) ?? []
  const sentenceKey = (sentence: string) => sentence.trim().replace(/[。！？!?]+$/u, '').trim()
  const known = new Set(previous.split(/\r?\n/u).flatMap(sentences).map(sentenceKey))
  const additions: string[] = []
  for (const row of suggestion.split(/\r?\n/u)) {
    const fresh: string[] = []
    for (const sentence of sentences(row)) {
      const key = sentenceKey(sentence)
      if (!key || known.has(key)) continue
      known.add(key)
      fresh.push(sentence)
    }
    const label = row.trim().match(sourceLabels)?.[0] ?? ''
    if (fresh.length) additions.push(label + fresh.join('').trim())
  }
  return [previous, ...additions].filter(Boolean).join('\n')
}
function cancelDraft() {
  const turn = session.value.review
  if (!turn) return
  turn.evidence = mergedText(turn.base.evidence, turn.reply.evidenceDraft)
  turn.note = mergedText(turn.base.note, turn.reply.noteDraft)
  session.value.review = undefined
}
function adopt() {
  const review = session.value.review
  if (!review || !props.canEdit || stale.value || overLimit.value || props.saving || !props.active) return
  const patch = changes.value
  if (!Object.keys(patch).length) return
  emit('adopt', props.step.id, patch)
  session.value.review = undefined
}
async function ask(message: string, displayQuestion = message, intent?: StageCoachInput['intent']) {
  if (!message.trim() || pending.value || !props.savedStage || !props.active || props.saving) return
  const token = ++generation, current = session.value, snapshot = original.value, version = props.planVersion
  const draft = { ...stageDraft.value }
  const history = current.turns.slice(-4).map(turn => ({
    question: turn.question, nextQuestion: turn.reply.nextQuestion, contextKey: turn.reply.contextKey,
    historyId: turn.reply.historyId, answer: turn.reply.answer,
  }))
  pending.value = displayQuestion
  current.question = ''; current.error = ''
  reply.begin()
  void revealLatest()
  try {
    const result = await projectActions.coachStage(props.projectId, props.step.id, {
      question: message, intent, draft, history,
    })
    if (token !== generation) return
    const previousScope = current.turns.at(-1)?.reply.contextKey
    if (previousScope && previousScope !== result.contextKey) {
      current.turns = []
      current.review = undefined
    }
    const base = { evidence: draft.evidence, note: draft.note }
    const turn = { question: message, displayQuestion, reply: result, version, original: snapshot, base,
      evidence: mergedText(base.evidence, result.evidenceDraft), note: mergedText(base.note, result.noteDraft) }
    current.turns.push(turn)
    reply.complete([result.answer, result.nextQuestion].filter(Boolean).join('\n'))
    current.review = props.canEdit && (result.evidenceDraft || result.noteDraft) ? turn : undefined
  } catch (failure) {
    if (token !== generation) return
    reply.fail()
    if (failure instanceof WorkstationError && [401, 403, 404, 409].includes(failure.status)) {
      sessions.clear()
      current.turns = []
      current.review = undefined
      sessions.set(props.step.id, current)
    }
    current.error = errorMessage(failure)
    current.question = message
  } finally {
    if (token === generation) {
      pending.value = ''
      if (props.active) void revealLatest()
    }
  }
}
function start() {
  primeReplyAudio()
  const request = `请带我办理「${props.step.title}」阶段。先从本项目材料找出一条与这个阶段有关的已知事实，指出来自哪份材料。接着告诉我该找谁、一起核对或办理哪件事。只追问材料和已有记录里还没说清的一件事。没有可用材料时，从已登记的阶段情况开始。`
  void ask(request, `带我办理「${props.step.title}」阶段`, 'start')
  coachPanel.value?.scrollIntoView({ block: 'start' })
}
function prepareRecord() {
  const update = session.value.question.trim()
  const prompt = update || '请根据本阶段引用的项目资料和我已补充的事实整理办理记录，列出尚待核实的事项。'
  void ask(prompt, update || '整理本阶段办理记录', update ? 'record' : 'recordHistory')
}
function fullChat() {
  return router.push({ name: 'general-chat', query: { project: props.projectId, stage: props.step.id } })
}
</script>

<template>
  <section class="stage-guide" aria-label="阶段办理指引">
    <header><div class="stage-title"><h3>{{ step.title }}</h3><span class="stage-state" :data-state="step.state">{{ stageLabel[step.state] }}</span></div><p>{{ guide?.goal || step.guidance || '先明确本项行动要交付的结果和核对方式。' }}</p></header>
    <div class="stage-context" :class="{ 'has-contract': !!$slots.contracts }">
      <section class="stage-evidence"><h4>{{ gaps.length ? '待补依据' : '核对依据' }}<span v-if="gaps.length">（{{ gaps.length }}）</span></h4>
        <ul v-if="gaps.length"><li v-for="gap in gaps" :key="gap">{{ gap }}</li></ul>
        <p v-else>{{ step.state === 'SKIPPED' ? '保存前核对跳过原因。' : (guide?.evidence || '核对记录中的材料、确认人和结论。') }}</p>
      </section>
      <slot name="contracts" />
    </div>
    <div v-if="savedStage || guide" class="stage-actions">
      <ElButton v-if="savedStage && !session.turns.length" type="primary" :disabled="saving || !!pending" @click="start">带我办理这个阶段</ElButton>
      <ElButton v-else-if="savedStage" :disabled="saving" @click="coachPanel?.scrollIntoView({block:'start'})">继续阶段问答</ElButton>
      <ElButton v-if="guide" @click="instructions?.focus(); instructions?.scrollIntoView({block:'nearest'})">查看办理清单</ElButton>
    </div>
    <template v-if="guide">
      <section class="stage-instructions"><h4 ref="instructions" tabindex="-1">办理顺序</h4><ol><li v-for="action in guide.actions" :key="action">{{ action }}</li></ol>
        <p><strong>找谁核实</strong> {{ guide.contact }}</p>
      </section>
      <details class="stage-reference"><summary>查看完成标准与填写示例</summary>
        <p><strong>完成标准</strong> {{ guide.completion }}</p><p><strong>填写示例</strong> {{ guide.example }}</p>
      </details>
    </template>
    <div class="stage-check">
      <div><h4>当前办理记录</h4><dl><template v-for="[label, value] in known" :key="label!"><dt>{{ label }}</dt><dd>{{ value }}</dd></template></dl></div>
    </div>
    <section ref="coachPanel" class="stage-coach" aria-label="项目阶段智能体">
      <div class="stage-coach-heading"><h4>项目阶段智能体</h4>
        <ElButton v-if="savedStage" link title="进入当前阶段对话" :disabled="saving || !!pending" @click="fullChat">讨论当前阶段</ElButton>
      </div>
      <p v-if="!savedStage">保存新阶段后，可以请智能体结合项目资料引导办理。</p>
      <template v-else>
        <div v-if="!session.turns.length && !pending" class="stage-start">
          <p>可以从第一步开始，也可以直接说说你已经做了什么、还有哪里拿不准。</p>
        </div>
        <div v-if="session.turns.length || pending" ref="historyPanel" class="stage-history" aria-label="本阶段问答" tabindex="0">
          <div v-for="({source: turn, prompt: userText, answer}, index) in transcript" :key="index" class="stage-turn">
            <AgentMessage role="user"><UserMessage class="contract-message-text" :text="userText" /></AgentMessage>
            <AgentMessage role="assistant" label="项目阶段智能体">
              <MessageMarkdown :text="answer" />
              <figure v-for="source in turn.reply.sources.filter(item => item.quote).slice(0, 2)" :key="source.id" class="stage-source-quote">
                <figcaption>材料原文 · 《{{ source.title }}》</figcaption><blockquote>{{ source.quote }}</blockquote>
              </figure>
              <p v-if="turn.reply.sources.length && !turn.reply.sources.some(item => item.quote)" class="stage-sources">项目资料 · {{ turn.reply.sources.map(item => item.title).join('、') }}</p>
              <p v-if="turn.reply.nextQuestion && (!stageQuestion || index !== transcript.length - 1)" class="stage-question"><strong>下一步</strong> {{ turn.reply.nextQuestion }}</p>
              <ReferenceSources :references="turn.reply.sources.map(item => ({kind:'DOCUMENT', id:item.id}))" />
              <ElButton v-if="canEdit && turn.version === planVersion && (turn.reply.evidenceDraft || turn.reply.noteDraft) && session.review !== turn" link @click="session.review = turn">核对办理草稿</ElButton>
              <SpeechPlayback v-if="active && (index < session.turns.length - 1 || !reply.audioState || reply.audioState === 'stopped' || reply.audioError)"
                :context-key="step.id" :text="[turn.reply.answer, turn.reply.nextQuestion].filter(Boolean).join('\n')" :disabled="!!pending" />
            </AgentMessage>
          </div>
          <AgentMessage v-if="pending" role="user"><UserMessage class="contract-message-text" :text="pending" /></AgentMessage>
          <p v-if="pending" role="status">正在核对当前阶段和项目资料…</p>
        </div>
        <ReplyProgress v-if="active && !pending && reply.audioState" text="" status="" :active="false" :audio-state="reply.audioState"
          :audio-error="reply.audioError" :paused="reply.paused" @toggle-audio="reply.toggleAudio" @stop-audio="reply.stopAudio" @replay-audio="reply.replayAudio" />
        <section v-if="canEdit && session.review" class="stage-draft" aria-label="核对办理草稿">
          <h4>核对办理草稿</h4><p>可直接编辑合并后的文字。采用后填入下方办理记录，保存执行进度后生效。</p>
          <label v-if="session.review.reply.evidenceDraft">成果依据草稿<ElInput v-model="session.review.evidence" type="textarea" :autosize="{minRows:3,maxRows:9}" maxlength="3000" aria-label="成果依据草稿" /></label>
          <label v-if="session.review.reply.noteDraft">办理说明草稿<ElInput v-model="session.review.note" type="textarea" :autosize="{minRows:2,maxRows:7}" maxlength="3000" aria-label="办理说明草稿" /></label>
          <p v-if="stale" role="status">当前阶段记录已有改动，请取消草稿，按最新记录重新提问。</p>
          <p v-else-if="overLimit" role="status">合并后的文字超过上限，请将每项编辑到 3000 字以内。</p>
          <p v-else-if="!Object.keys(changes).length" role="status">草稿与当前办理记录相同，可继续编辑。</p>
          <div class="stage-draft-actions"><ElButton :disabled="saving" @click="cancelDraft">取消草稿</ElButton>
            <ElButton type="primary" :disabled="saving || stale || overLimit || !Object.keys(changes).length" @click="adopt">采用草稿到办理记录</ElButton></div>
        </section>
        <ElAlert v-if="session.error" type="error" :title="session.error" :closable="false" show-icon />
        <PendingQuestionPanel v-if="active && stageQuestion && !pending && !saving" :session-id="projectId + '/' + step.id"
          :question="stageQuestion" :submit="answerStage" />
        <div v-if="canEdit && session.turns.length && !session.review" class="stage-record-action">
          <ElButton :disabled="!!pending || saving" @click="prepareRecord">{{ session.question.trim() ? '连同这条补充整理办理记录' : '整理成办理记录' }}</ElButton>
        </div>
        <AgentComposer v-if="active" :key="step.id" v-model="session.question" :max-length="16000" :context-key="projectId + '/' + step.id"
          :speech-context="[step.title, guide?.goal, session.turns.at(-1)?.reply.nextQuestion].filter(Boolean).join('\n')" :allow-resource-picker="false"
          :disabled="saving || !!pending" :busy="!!pending" placeholder="说说办理进展，或回答智能体的问题…" label="阶段办理消息" @send="message => ask(message)" />
      </template>
    </section>
  </section>
</template>

<style scoped>
.stage-guide,.stage-coach,.stage-turn,.stage-draft{display:grid;gap:12px;min-width:0}
.stage-guide h3,.stage-guide h4,.stage-guide p,.stage-guide ol,.stage-guide ul,.stage-guide dl,.stage-guide dd{margin:0}
.stage-title{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
.stage-guide h3{font-size:19px}.stage-guide h4{font-size:14px}.stage-guide p,.stage-guide li,.stage-guide dl{font-size:13px;line-height:1.65;overflow-wrap:anywhere}
.stage-guide header p,.stage-instructions ol,.stage-reference p,.stage-check dl,.stage-check ul,.stage-check p{margin-top:5px}
.stage-guide ol,.stage-guide ul{padding-inline-start:20px}.stage-instructions li+li{margin-top:4px}
.stage-instructions p{margin-top:8px}.stage-reference summary{width:fit-content;cursor:pointer;color:var(--el-color-primary);font-size:13px}
.stage-check{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,200px),1fr));gap:14px;padding:14px;background:var(--el-fill-color-light);border-radius:8px}
.stage-check dl{display:grid;grid-template-columns:max-content minmax(0,1fr);gap:3px 9px}.stage-check dt{color:var(--muted)}
.stage-coach{padding:16px;border:1px solid var(--line);border-radius:10px}.stage-coach-heading,.stage-start,.stage-draft-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.stage-coach-heading,.stage-start{justify-content:space-between}.stage-start p{flex:1 1 200px;color:var(--muted)}
.stage-history{display:grid;gap:16px;min-width:0;max-height:min(440px,55vh);overflow-y:auto;overscroll-behavior:contain}.stage-question{padding:8px 12px;background:var(--brand-soft);border-radius:6px}.stage-sources{color:var(--muted)}
.stage-source-quote{margin:8px 0;padding-inline-start:10px;border-inline-start:2px solid var(--line)}.stage-source-quote figcaption{color:var(--muted);font-size:12px}.stage-source-quote blockquote{margin:4px 0;font-size:13px;line-height:1.6;white-space:pre-wrap}
.stage-draft{padding:14px;border-inline-start:3px solid var(--brand);background:var(--el-fill-color-light);border-radius:4px}
.stage-draft label{display:grid;gap:4px;font-size:13px}.stage-draft-actions{justify-content:flex-end}.stage-draft-actions :deep(.el-button){margin:0}
.stage-record-action{display:flex;justify-content:flex-end}
.stage-guide { padding: clamp(14px, 1.4vw, 22px); background: var(--surface); border: 1px solid var(--line); border-radius: 9px; }
.stage-title h3 { font-size: 21px; }
.stage-title { justify-content: flex-start; }
.stage-state { padding: 2px 8px; border-radius: 5px; background: var(--surface-quiet); color: var(--muted); font-size: 12px; }
.stage-state[data-state="IN_PROGRESS"] { color: var(--brand); background: var(--brand-soft); }
.stage-state[data-state="DONE"] { color: var(--el-color-success-dark-2); background: var(--el-color-success-light-9); }
.stage-state[data-state="BLOCKED"] { color: var(--el-color-warning-dark-2); background: var(--el-color-warning-light-9); }
.stage-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.stage-actions :deep(.el-button + .el-button) { margin-left: 0; }
.stage-guide header p { color: var(--muted); }
.stage-context { display: grid; gap: 12px; min-width: 0; }
.stage-context.has-contract { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.stage-evidence { padding: 12px 14px; border: 1px solid var(--line); border-radius: 7px; }
.stage-evidence h4 { border-bottom: 1px solid var(--line); padding-bottom: 8px; }
.stage-evidence li { padding: 7px 0; }
.stage-evidence li::marker { color: var(--warning); }
.stage-evidence p { padding-top: 7px; }
.stage-instructions, .stage-check { padding: 12px 0 0; border-top: 1px solid var(--line); border-radius: 0; background: transparent; }
@container project-workspace (max-width: 1040px) {
  .stage-context.has-contract { grid-template-columns: minmax(0, 1fr); }
}
</style>
