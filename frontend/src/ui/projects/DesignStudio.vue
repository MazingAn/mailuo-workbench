<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { BookOpen, FilePenLine, FileText, GitFork, MessageSquare, Send } from 'lucide-vue-next'
import { designWork } from '../../application/project-design'
import { designOutlines, applySection, sectionRange } from '../../application/design-document'
import type { DesignMode, DesignTurn } from '../../api/project-design'
import { errorMessage } from '../../api/workstation'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import DesignPaper from './DesignPaper.vue'
import ProjectDictation from './ProjectDictation.vue'
import { confirmAction } from '../primitives/confirm-action'
const props = defineProps<{
  projectId: string
  projectName: string
  mode: DesignMode
  body: string
  title: string
  version: number
  disabled: boolean
}>()
const emit = defineEmits<{
  'update:body': [value: string]
  'update:title': [value: string]
  busy: [value: boolean]
  save: []
}>()
const outline = computed(() => designOutlines[props.mode]),
  chapter = ref(0),
  section = computed(() => outline.value[chapter.value])
const manual = ref(false),
  history = ref<DesignTurn[]>([]),
  prompt = ref(''),
  error = ref(''),
  status = ref(''),
  loading = ref(false),
  sending = ref(false),
  recording = ref(false),
  loaded = ref(false)
const canvasVisible = ref(!!props.body.trim())
watch(
  () => props.body,
  (text, old) => {
    if (text && !old) canvasVisible.value = true
  },
)
const proposal = ref<DesignTurn>(),
  mobilePane = ref<'paper' | 'chat'>('chat'),
  sheet = ref<HTMLElement>(),
  composerInput = ref<HTMLTextAreaElement>()
const proposedBody = computed(() =>
  proposal.value
    ? applySection(
        props.body,
        proposal.value.section,
        proposal.value.insertText,
        !proposal.value.insertText.startsWith('~~~design-map'),
      )
    : props.body,
)
async function reveal(turn: DesignTurn) {
  canvasVisible.value = true
  proposal.value = props.body.includes(turn.insertText) ? undefined : turn
  manual.value = false
  mobilePane.value = 'paper'
  await nextTick()
  const area = sheet.value
  if (!area) return
  const target = turn.insertText.startsWith('~~~design-map')
    ? [...area.querySelectorAll('figure')].find((f) => f.textContent?.includes(turn.section))
    : [...area.querySelectorAll('h2')].find((h) => h.textContent === turn.section)
  if (target) area.scrollTop += target.getBoundingClientRect().top - area.getBoundingClientRect().top - 16
}
const log = ref<HTMLElement>(),
  locked = computed(() => props.disabled || loading.value || sending.value || recording.value)
let epoch = 0,
  retry: { key: string; id: string } | undefined
const templateName = computed(() => (props.mode === 'architect' ? '架构设计方案' : '开发实施方案'))
async function scroll() {
  await nextTick()
  if (log.value) log.value.scrollTop = log.value.scrollHeight
}
async function load() {
  const token = ++epoch
  loading.value = true
  loaded.value = false
  error.value = ''
  history.value = []
  status.value = ''
  try {
    const turns = await designWork.topic(props.projectId, props.mode)
    if (token === epoch) {
      history.value = turns
      loaded.value = true
      await scroll()
    }
  } catch (e) {
    if (token === epoch) error.value = errorMessage(e)
  } finally {
    if (token === epoch) loading.value = false
  }
}
watch(
  () => [props.projectId, props.mode],
  () => {
    chapter.value = 0
    prompt.value = ''
    proposal.value = undefined
    mobilePane.value = 'chat'
    retry = undefined
    void load()
  },
  { immediate: true },
)
watch(
  () => sending.value || recording.value,
  (v) => emit('busy', v),
  { flush: 'sync' },
)
onBeforeUnmount(() => {
  epoch++
  emit('busy', false)
})
defineExpose({
  hasChanges: computed(() => !!prompt.value.trim()),
  discard: () => {
    prompt.value = ''
  },
})
type Intent = 'auto' | 'draft' | 'diagram'
function submitKey(event: KeyboardEvent) {
  if (event.isComposing || event.keyCode === 229 || event.shiftKey || event.altKey) return
  event.preventDefault()
  void send('auto')
}
async function send(intent: Intent) {
  if (locked.value || !loaded.value) return
  const text = prompt.value.trim()
  if (intent === 'auto' && !text) return
  const question =
    text ||
    (intent === 'draft'
      ? '按当前项目起草“' + section.value.title + '”。'
      : '根据当前方案绘制“' + section.value.title + '”的关系图。')
  const scopedQuestion = question + (intent === 'auto' ? '' : '\n章节要求：' + section.value.focus)
  const key = JSON.stringify([
    props.projectId,
    props.mode,
    section.value.title,
    scopedQuestion,
    intent,
    props.body,
  ])
  if (!retry || retry.key !== key) retry = { key, id: crypto.randomUUID() }
  const token = epoch
  sending.value = true
  error.value = ''
  status.value = ''
  try {
    const turn = await designWork.consult(props.projectId, {
      mode: props.mode,
      turnId: retry.id,
      intent,
      question: scopedQuestion,
      section: section.value.title,
      body: props.body,
    })
    if (token !== epoch) return
    if (!history.value.some((t) => t.id === turn.id)) history.value.push(turn)
    window.dispatchEvent(new Event('design-topic-updated'))
    prompt.value = ''
    retry = undefined
    await scroll()
    if (turn.insertText) await reveal(turn)
  } catch (e) {
    if (token === epoch) error.value = errorMessage(e)
  } finally {
    if (token === epoch) sending.value = false
  }
}
async function apply(turn: DesignTurn, saveVersion = false) {
  if (locked.value || !turn.insertText || props.body.includes(turn.insertText)) return
  const isDiagram = turn.insertText.startsWith('~~~design-map\n')
  const range = sectionRange(props.body, turn.section)
  const replace = !!range && !isDiagram
  if (replace) {
    try {
      await confirmAction(
        '将用这份建议替换「' + turn.section + '」的现有正文。本节插图和其他章节会保留。',
        '更新方案章节',
      )
    } catch {
      return
    }
  }
  const updated = applySection(props.body, turn.section, turn.insertText, replace)
  if (updated.length > 60000) {
    error.value = '插入后超过设计文档长度限制，请先整理正文'
    return
  }
  emit('update:body', updated)
  if (!props.title.trim()) emit('update:title', (props.projectName + ' · ' + templateName.value).slice(0, 160))
  proposal.value = undefined
  manual.value = false
  status.value = '已采用到方案草稿'
  if (saveVersion) {
    await nextTick()
    emit('save')
  }
}
</script>
<template>
  <div class="studio-wrap">
    <nav class="mobile-panes" aria-label="设计工作区">
      <button :aria-pressed="mobilePane === 'chat'" @click="mobilePane = 'chat'">专题对话</button
      ><button
        :aria-pressed="mobilePane === 'paper'"
        @click="() => {
          canvasVisible = true
          mobilePane = 'paper'
        }"
      >
        方案文档
      </button>
    </nav>
    <div class="studio" :data-pane="mobilePane" :class="{ solo: !canvasVisible }">
      <section class="paper-pane" aria-label="方案预览">
        <header class="pane-head">
          <span><BookOpen />方案文档</span
          ><button
            type="button"
            :aria-pressed="manual"
            :disabled="locked"
            @click="() => {
              proposal = undefined
              manual = !manual
            }"
          >
            <FilePenLine />{{ manual ? '返回预览' : '编辑正文' }}
          </button>
        </header>
        <div v-if="proposal" class="proposal-bar">
          <span>待采用 · {{ proposal.section }}</span
          ><button :disabled="locked" @click="apply(proposal)">
            {{
              proposal.insertText.startsWith('~~~design-map')
                ? '插图到方案'
                : sectionRange(body, proposal.section)
                  ? '更新本节正文'
                  : '采用到方案'
            }}</button
          ><button :disabled="locked" @click="apply(proposal, true)">采用并保存</button
          ><button :disabled="locked" @click="proposal = undefined">收起建议</button>
        </div>
        <div ref="sheet" class="paper-scroll">
          <input
            class="paper-title"
            :value="title"
            :placeholder="projectName + ' · ' + templateName"
            aria-label="文档标题"
            maxlength="160"
            :disabled="locked"
            @input="emit('update:title', ($event.target as HTMLInputElement).value)"
          />
          <textarea
            v-show="manual"
            class="source-editor"
            aria-label="设计正文"
            :value="body"
            maxlength="60000"
            :disabled="locked"
            @input="emit('update:body', ($event.target as HTMLTextAreaElement).value)"
          />
          <template v-if="!manual"
            ><DesignPaper v-if="proposedBody.trim()" :body="proposedBody" />
            <div v-else class="outline">
              <p>选择要讨论的章节</p>
              <button
                v-for="(item, i) in outline"
                :key="item.title"
                type="button"
                :class="{ chosen: i === chapter }"
                :disabled="locked"
                @click="chapter = i"
              >
                <FileText /><span
                  ><strong>{{ item.title }}</strong
                  ><small>{{ item.focus }}</small></span
                >
              </button>
            </div></template
          >
        </div>
        <footer class="source-tools"><slot /></footer>
      </section>
      <section class="topic-pane" aria-label="方案专题对话">
        <header class="pane-head">
          <span><MessageSquare />方案专题对话</span
          ><button
            type="button"
            class="canvas-toggle"
            @click="() => {
              canvasVisible = !canvasVisible
              mobilePane = canvasVisible ? 'paper' : 'chat'
            }"
          >
            <BookOpen />{{ canvasVisible ? '收起文档' : '打开方案文档' }}
          </button>
        </header>
        <label class="chapter"
          >当前章节<select v-model="chapter" :disabled="locked">
            <option v-for="(item, i) in outline" :key="item.title" :value="i">{{ item.title }}</option>
          </select></label
        >
        <div ref="log" class="turns" role="log" aria-label="设计讨论记录">
          <small v-if="history.length >= 40">最近 40 轮讨论</small>
          <p v-if="loading">正在读取专题…</p>
          <div v-else-if="!history.length" class="opening">
            <strong>一起设计{{ projectName }}</strong>
            <p>{{ section.focus }}</p>
            <div class="starter">
              <button
                type="button"
                v-for="(item, i) in outline.slice(0, 3)"
                :key="item.title"
                :disabled="locked"
                @click="() => {
                  chapter = i
                  prompt = item.focus
                  composerInput?.focus()
                }"
              >
                {{ item.title }}
              </button>
            </div>
          </div>
          <article v-for="turn in history" :key="turn.id">
            <div class="user-turn">
              <small>我 · {{ turn.section }}</small>
              <p>{{ turn.question.split('\n章节要求：')[0] }}</p>
            </div>
            <div class="assistant-turn">
              <small>设计助手</small>
              <details v-if="turn.insertText && turn.answer.length > 100" class="turn-note">
                <summary>查看设计说明</summary>
                <MessageMarkdown :text="turn.answer" />
              </details>
              <MessageMarkdown v-else :text="turn.answer" /><template v-if="turn.insertText"
                ><button type="button" class="artifact-card" :disabled="locked" @click="reveal(turn)">
                  <component :is="turn.insertText.startsWith('~~~design-map') ? GitFork : FileText" /><span
                    ><strong>{{ turn.section }}</strong
                    ><small
                      >{{ turn.insertText.startsWith('~~~design-map') ? '设计图' : '章节草稿' }} ·
                      {{ body.includes(turn.insertText) ? '查看已采用内容' : '预览建议' }}</small
                    ></span
                  >
                </button></template
              >
            </div>
          </article>
        </div>
        <div class="composer">
          <p v-if="error" role="alert">
            {{ error }} <button type="button" :disabled="locked" @click="load">重读专题</button>
          </p>
          <p v-if="status || sending" role="status">{{ sending ? '设计助手正在生成…' : status }}</p>
          <textarea
            ref="composerInput"
            v-model="prompt"
            aria-label="设计问题"
            :disabled="locked"
            maxlength="3600"
            rows="2"
            :placeholder="'讨论' + section.title + '，或提出修改意见…'"
            @keydown.enter="submitKey"
          />
          <div class="compose-buttons">
            <button :disabled="locked || !loaded" @click="send('draft')"><FileText />起草本章</button
            ><button :disabled="locked || !loaded" @click="send('diagram')"><GitFork />生成设计图</button
            ><button
              class="send"
              aria-label="发送设计问题"
              :disabled="locked || !loaded || !prompt.trim()"
              @click="send('auto')"
            >
              <Send />
            </button>
          </div>
          <ProjectDictation
            label="口述问题"
            :context-key="projectId + '/design-topic/' + mode"
            :context="prompt"
            :disabled="disabled || sending || loading"
            @busy="recording = $event"
            @text="(value) => (prompt = [prompt, value].filter(Boolean).join(' ').slice(0, 3600))"
          />
        </div>
      </section>
    </div>
  </div>
</template>
<style scoped>
.studio-wrap {
  container-type: inline-size;
  margin: 14px 0;
}
.studio {
  display: grid;
  grid-template-columns: minmax(0, 1.12fr) minmax(0, 1fr);
  border: 1px solid #cedbd4;
  border-radius: 12px;
  overflow: hidden;
  background: #fff;
  color: #253b32;
}
.paper-pane,
.topic-pane {
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.topic-pane {
  border-left: 1px solid #d6dfd9;
  background: #f8faf8;
}
.pane-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  border-bottom: 1px solid #e1e6e2;
  min-height: 46px;
  background: #f4f7f4;
}
.pane-head span,
.studio button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.pane-head span {
  font-weight: 650;
}
.studio svg {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
}
.studio button,
.studio select {
  font: inherit;
  cursor: pointer;
  color: inherit;
}
.pane-head button,
.compose-buttons button,
.adopt,
.composer [role='alert'] button {
  font-size: 13px;
  background: white;
  border: 1px solid #cddad2;
  border-radius: 6px;
  padding: 5px 8px;
}
.studio button:disabled {
  opacity: 0.52;
  cursor: default;
}
.paper-scroll {
  padding: 20px;
  min-height: 230px;
  max-height: 60vh;
  overflow: auto;
}
.paper-title {
  width: 100%;
  padding: 0 0 10px;
  border: 0;
  border-bottom: 1px solid #dee5df;
  font: 650 20px/1.4 system-ui;
  color: #1f3c32;
}
.source-editor,
.composer textarea {
  font: inherit;
  line-height: 1.65;
  width: 100%;
  box-sizing: border-box;
  resize: vertical;
}
.source-editor {
  margin-top: 12px;
  min-height: 240px;
  border: 1px solid #c7d8cf;
  border-radius: 6px;
  padding: 10px;
}
.outline p,
.pane-head small,
.user-turn small,
.assistant-turn small {
  color: #587065;
  font-size: 12px;
}
.outline button {
  width: 100%;
  text-align: left;
  border: 0;
  border-bottom: 1px solid #e1e8e3;
  padding: 10px 5px;
  background: transparent;
}
.outline button.chosen {
  color: #12634c;
}
.outline small {
  display: block;
  color: #5d6e65;
  font-size: 12px;
  margin-top: 2px;
}
.source-tools {
  margin-top: auto;
  padding: 10px 14px;
  border-top: 1px solid #e2e7e3;
}
.chapter {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  padding: 8px 14px;
  color: #586b60;
}
.chapter select {
  background: white;
  border: 1px solid #d5ded8;
  border-radius: 5px;
  padding: 4px;
}
.turns {
  flex: 1 1 220px;
  min-height: 140px;
  overflow: auto;
  padding: 4px 14px 10px;
  max-height: 48vh;
}
.opening {
  margin: 12px 0 18px;
}
.opening p,
.user-turn p {
  margin: 4px 0;
  white-space: pre-wrap;
}
.user-turn {
  margin: 10px 0 12px 18px;
  background: #e5efe8;
  border-radius: 9px 9px 2px 9px;
  padding: 7px 10px;
}
.assistant-turn {
  font-size: 14px;
  padding-bottom: 10px;
}
.assistant-turn small {
  font-weight: 650;
}
.assistant-turn .design-paper {
  border-left: 2px solid #bdd2c7;
  padding-left: 10px;
  margin: 8px 0;
}
.composer {
  margin: 0 10px 10px;
  border: 1px solid #c5d4ca;
  border-radius: 9px;
  background: white;
  padding: 8px;
}
.composer textarea {
  border: 0;
  padding: 4px;
  background: white;
  color: inherit;
}
.compose-buttons {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 4px 0;
}
.compose-buttons .send {
  margin-left: auto;
  background: #245842;
  color: #fff;
  border-color: #245842;
}
.composer [role='alert'] {
  color: #853d34;
}
.composer p {
  font-size: 13px;
  margin: 2px 0 6px;
}
@container (max-width:680px) {
  .studio {
    grid-template-columns: minmax(0, 1fr);
  }
  .topic-pane {
    border-left: 0;
    border-top: 1px solid #d5ded7;
  }
  .paper-scroll {
    min-height: 80px;
    max-height: 340px;
    padding: 14px;
  }
  .turns {
    max-height: 360px;
  }
  .outline button {
    padding: 6px;
  }
  .outline small {
    display: none;
  }
}
.studio-wrap {
  margin: 0;
}
.studio {
  height: auto;
  border: 0;
  border-radius: 0;
  grid-template-columns: minmax(0, 1.2fr) minmax(0, 1fr);
}
.paper-pane {
  background: #f4f5f3;
}
.topic-pane {
  background: white;
}
.pane-head {
  background: #fff;
  border-bottom: 1px solid #eaedea;
  padding: 9px 18px;
}
.paper-scroll {
  background: #fff;
  flex: 1;
  min-height: 0;
  max-height: none;
  margin: 16px clamp(8px, 2vw, 28px) 10px;
  padding: clamp(14px, 2.5vw, 38px);
  border: 1px solid #e3e6e2;
  border-radius: 3px;
  box-shadow: 0 2px 8px #1a342b08;
}
.paper-title {
  border-radius: 0;
  color: #1d3028;
  font-size: clamp(18px, 1.5vw, 24px);
}
.paper-title::placeholder {
  color: #42564c;
}
.outline button {
  justify-content: flex-start;
  align-items: flex-start;
  gap: 10px;
  border-radius: 0;
  padding: 12px 0;
}
.outline strong {
  font-size: 14px;
}
.outline small {
  color: #63736b;
  font-size: 13px;
  font-weight: 400;
}
.source-tools {
  padding: 8px 14px;
  background: #f4f5f3;
}
.chapter {
  padding: 9px 18px;
}
.turns {
  max-height: none;
  min-height: 0;
  flex: 1;
  padding: 10px clamp(12px, 2vw, 26px);
}
.opening {
  margin: clamp(12px, 6vh, 64px) auto 10px;
  max-width: 330px;
}
.opening strong {
  font-size: 20px;
}
.opening p {
  color: #57685f;
  line-height: 1.7;
}
.user-turn {
  width: fit-content;
  max-width: 93%;
  margin-left: auto;
  border-radius: 14px 14px 4px 14px;
  background: #edf2ed;
}
.user-turn small,
.assistant-turn small {
  font-size: 11px;
}
.assistant-turn {
  line-height: 1.7;
}
.artifact-card {
  display: flex;
  width: 100%;
  max-width: 340px;
  text-align: left;
  justify-content: flex-start;
  gap: 10px !important;
  padding: 10px 12px;
  border: 1px solid #d4ded6;
  background: #f8faf7;
  border-radius: 9px;
  margin: 7px 0;
}
.artifact-card small {
  display: block;
}
.composer {
  border-radius: 14px;
  box-shadow: 0 2px 12px #18382908;
  margin: 10px 14px;
}
.proposal-bar {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
  padding: 7px 14px;
  background: #e8f1e9;
  color: #2d5440;
  font-size: 12px;
}
.proposal-bar span {
  margin-right: auto;
}
.proposal-bar button,
.mobile-panes button {
  padding: 4px 8px;
  border: 1px solid #c4d4c7;
  border-radius: 5px;
  background: white;
}
.mobile-panes {
  display: none;
}
.paper-scroll .design-paper {
  margin-top: 12px;
}
@container (max-width:680px) {
  .mobile-panes {
    display: flex;
    gap: 6px;
    padding: 6px 10px;
    background: white;
  }
  .mobile-panes [aria-pressed='true'] {
    background: #e8f0e8;
    color: #24523c;
  }
  .studio {
    grid-template-columns: minmax(0, 1fr);
    height: auto;
  }
  .studio[data-pane='chat'] .paper-pane,
  .studio[data-pane='paper'] .topic-pane {
    display: none;
  }
  .topic-pane {
    border: 0;
  }
  .paper-scroll {
    max-height: none;
  }
  .turns {
    max-height: none;
  }
  .outline small {
    display: block;
  }
}
.studio.solo {
  grid-template-columns: 1fr;
}
.studio.solo .paper-pane {
  display: none;
}
.studio.solo .topic-pane {
  border: 0;
}
.studio.solo .turns,
.studio.solo .composer,
.studio.solo .chapter {
  width: min(100% - 32px, 720px);
  align-self: center;
}
.studio.solo .opening {
  max-width: none;
  margin: clamp(16px, 10vh, 90px) 0 14px;
}
.studio.solo .opening strong {
  font-size: clamp(22px, 2.5vw, 32px);
  letter-spacing: -0.025em;
}
.starter {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}
.starter button {
  border: 1px solid #d6e1d8;
  background: #fff;
  padding: 5px 10px;
  border-radius: 12px;
  font-size: 13px;
}
.studio .compose-buttons {
  display: flex;
  align-items: center;
}
.composer {
  display: grid;
  grid-template-columns: auto auto;
}
.composer > textarea,
.composer > p {
  grid-column: 1/-1;
}
.composer > .compose-buttons {
  grid-column: 1/-1;
  grid-row: auto;
}
.composer > .project-dictation {
  justify-self: start;
}
.studio.solo .composer {
  margin-bottom: 22px;
}
@container (max-width:680px) {
  .studio .canvas-toggle {
    display: none;
  }
  .studio.solo[data-pane='paper'] .paper-pane {
    display: flex;
  }
}
.studio {
  grid-template-rows: minmax(0, 1fr);
}
.paper-pane,
.topic-pane {
  min-height: 0;
}
.composer,
.pane-head,
.chapter,
.source-tools,
.proposal-bar {
  flex-shrink: 0;
}
.studio .compose-buttons {
  grid-column: 1;
  grid-row: auto;
  flex-wrap: wrap;
}
.composer > .project-dictation {
  grid-column: 2;
  grid-row: auto;
  align-self: center;
  justify-self: end;
}
.composer {
  column-gap: 5px;
}
.compose-buttons .send {
  order: 4;
}
.turn-note summary {
  color: #486456;
  cursor: pointer;
  font-size: 13px;
  padding: 3px 0;
}
.studio-wrap{min-height:0;flex:1 1 0;display:flex;flex-direction:column;overflow:hidden}.studio{flex:1 1 0;min-height:0}.mobile-panes{flex:none}
@media(max-height:620px){.paper-scroll{margin:4px 8px;padding:9px 12px}.pane-head,.chapter{padding:3px 9px;min-height:26px}.composer,.studio.solo .composer{margin:3px 8px;padding:5px}.studio .opening{margin:8px auto}.source-tools{padding:3px 8px}.user-turn{margin-block:4px}}
.composer textarea{max-height:min(28vh,12rem);min-height:2.2em}
.composer p[role=alert]{max-height:4.5em;overflow:auto;overflow-wrap:anywhere}
@media(max-height:620px){.studio.solo .opening{margin:10px 0}.studio .starter{margin-top:6px}}
</style>
