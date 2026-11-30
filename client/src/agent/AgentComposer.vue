<script setup lang="ts">
import { ArrowUp, Mic, Plus, Volume2, X } from 'lucide-vue-next'
import { ElButton, ElInput, ElDropdown, ElDropdownMenu, ElDropdownItem, ElMessage, ElCheckbox, ElSelect, ElOption } from 'element-plus'
import { computed, nextTick, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import SpeechInput from './SpeechInput.vue'
import SpeechNotice from './SpeechNotice.vue'
import { speechOutputRoute, localSpeechGpu, loadSpeechCapabilities } from '../application/speech'
import { companySpeechVoice, loadCurrentSpeechVoice } from '../application/speech-voice'
import { readChatAttachment } from '../application/chat-attachments'
import type { ChatAttachment } from '../api/chat-attachments'
import { errorMessage } from '../api/workstation'
import type { ResourceRef } from '../api/resources'
import {primeReplyAudio,replyAutoRead} from '../application/reply-speech'
import ResourcePicker from './ResourcePicker.vue'

const value = defineModel<string>({ required: true })
const references=defineModel<ResourceRef[]>('references',{default:()=>[]})
const shareProject=defineModel<string>('shareProject',{default:''})
const projectRefs=computed(()=>references.value.filter(reference=>reference.kind==='PROJECT'))
watch(projectRefs, projects => { if (shareProject.value && !projects.some(project => project.id === shareProject.value)) shareProject.value = '' })
const props = withDefaults(defineProps<{ disabled?: boolean; busy?: boolean; placeholder: string; maxLength: number; label?: string; contextKey?: string; speechContext?:string; allowResourcePicker?: boolean }>(), { label: '合同消息', allowResourcePicker: true })
const emit = defineEmits<{ send: [message: string, references: ResourceRef[], shareProjectId: string] }>()
const form = ref<HTMLFormElement>()
const speech = ref<InstanceType<typeof SpeechInput>>()
const voiceActive = computed(() => speech.value?.active ?? false)
const voiceProcessing = computed(() => speech.value?.processing ?? false)
const voiceCanSend = computed(() => speech.value?.canSend ?? false)
const picker = ref<HTMLInputElement>(), attachments = shallowRef<ChatAttachment[]>([]), readingFile = ref(false), speechBusy = ref(false), error = ref('')
let submitted: { message: string; source: string } | undefined
function canLeave() { if (!speechBusy.value && !readingFile.value) return true; ElMessage.info('请先发送或取消录音，或等附件读取完成'); return false }
onBeforeRouteLeave(canLeave); onBeforeRouteUpdate(canLeave)
watch(() => props.contextKey, () => { if (!props.busy) attachments.value = []; error.value = '' })
watch(() => props.busy, (busy, previous) => {
  if (!previous || busy) return
  if (submitted && value.value === submitted.message) value.value = submitted.source || '请分析以下附件'
  else if (!value.value.trim()) attachments.value = []
  submitted = undefined
})
defineExpose({
  focus: () => form.value?.querySelector('textarea')?.focus(),
  draftAttachments: () => [...attachments.value],
  restoreDraftAttachments: (files: ChatAttachment[]) => { attachments.value = [...files] },
})

function send() {
  if (props.disabled || props.busy || readingFile.value || speechBusy.value) return
  const text = value.value.trim() || (attachments.value.length ? '请分析以下附件' : '')
  if (!text) return
  const message = [text, ...attachments.value.map(file => `\n<对话附件 文件名="${file.filename.replaceAll('"', '')}">\n${file.text}\n</对话附件>${file.truncated ? '\n（附件较长，仅提供前12000字）' : ''}`)].join('\n')
  if (message.length > props.maxLength) { error.value = '消息与附件内容过长，请减少附件或缩短文字后发送'; return }
  submitted = { message, source: value.value }; error.value = ''; emit('send', message,[...references.value],shareProject.value)
}
function submit() { primeReplyAudio();if (voiceActive.value) void speech.value?.send(); else send() }
async function fileSelected(event: Event) {
  const input = event.target as HTMLInputElement, file = input.files?.[0]; input.value = ''
  if (!file || props.disabled || props.busy || readingFile.value) return
  if (attachments.value.length >= 3) { error.value = '每次最多附加3个文件'; return }
  readingFile.value = true; error.value = ''
  try { attachments.value = [...attachments.value, await readChatAttachment(file)] }
  catch (failure) { error.value = errorMessage(failure) }
  finally { readingFile.value = false }
}
function insertSpeech(text: string) { value.value = value.value ? value.value + '\n' + text : text; void nextTick(() => form.value?.querySelector('textarea')?.focus()) }
async function sendSpeech(text: string) {
  const context = props.contextKey
  insertSpeech(text)
  await nextTick()
  if (context === props.contextKey) send()
}
function outputRoute(command: string) {if(command==='auto'){replyAutoRead.value=!replyAutoRead.value;return}speechOutputRoute.value = command === 'local' && localSpeechGpu.value ? 'local' : 'server' }
async function speechSettings(visible: boolean) { if (visible) { try { await Promise.all([loadSpeechCapabilities(),loadCurrentSpeechVoice()]) } catch (failure) { error.value = errorMessage(failure) } } }

function keyDown(event: Event) {
  if (!(event instanceof KeyboardEvent) || event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  submit()
}
</script>

<template>
  <form ref="form" class="agent-composer mw-composer" :class="{'is-voice':voiceActive}" aria-label="发送消息" @submit.prevent="submit">
    <ElInput v-show="!voiceActive" v-model="value" type="textarea" :autosize="{ minRows: 1, maxRows: 4 }" resize="none" :maxlength="maxLength"
      :aria-label="label" :placeholder="placeholder" :disabled="disabled" @keydown="keyDown" />
    <SpeechInput ref="speech" :context="[speechContext,value].filter(Boolean).join('\n').slice(-3000)" :context-key="contextKey" :disabled="disabled || busy || readingFile" @submit="sendSpeech" @insert="insertSpeech" @busy="speechBusy = $event" />
    <div v-if="attachments.length" class="composer-attachments"><span v-for="(file,index) in attachments" :key="index">{{ file.filename }}{{ file.truncated ? ' · 节选' : '' }}<ElButton text circle :icon="X" :aria-label="'移除附件：'+file.filename" :disabled="disabled || busy" @click="attachments = attachments.filter((_,at) => at !== index)" /></span></div>
    <p v-if="readingFile" role="status">正在读取附件…</p><SpeechNotice v-if="error" title="消息暂未发送" :message="error" />
    <div class="agent-composer-tools">
      <input ref="picker" type="file" accept=".pdf,.docx,.txt,.md,.csv,.json,.log" hidden @change="fileSelected" />
      <ElButton class="composer-tool" text :icon="Plus" aria-label="添加对话附件" title="添加对话参考文件" :disabled="disabled || busy || readingFile || speechBusy" @click="picker?.click()"><span class="tool-label">附件</span></ElButton>
      <ResourcePicker v-if="allowResourcePicker" v-model="references" :disabled="disabled || busy || readingFile || speechBusy" />
      <ElDropdown trigger="click" popper-class="admin-theme" @command="outputRoute" @visible-change="speechSettings">
        <ElButton class="composer-tool" text :icon="Volume2" aria-label="朗读方式" :title="speechOutputRoute === 'server' ? '朗读默认使用服务器' : '朗读使用本机显卡'"><span class="tool-label">朗读</span></ElButton>
        <template #dropdown><ElDropdownMenu><ElDropdownItem disabled>统一音色：{{ companySpeechVoice?.label || '正在读取公司配置…' }}</ElDropdownItem><ElDropdownItem command="auto" divided>{{replyAutoRead?'✓ ':''}}随回复朗读</ElDropdownItem><ElDropdownItem command="server" divided>{{ speechOutputRoute === 'server' ? '✓ ' : '' }}服务器朗读（默认）</ElDropdownItem><ElDropdownItem command="local" :disabled="!localSpeechGpu">{{ speechOutputRoute === 'local' ? '✓ ' : '' }}本机显卡朗读{{ localSpeechGpu ? '' : '（未检测到显卡）' }}</ElDropdownItem></ElDropdownMenu></template>
      </ElDropdown>
      <slot />
      <div class="agent-composer-actions">
        <ElButton class="agent-mic" text circle :icon="voiceActive?X:Mic" :aria-label="voiceActive?'取消语音输入':'语音输入'" :aria-pressed="voiceActive"
          :title="voiceActive?'取消本次语音，恢复文字输入':'语音输入'" :disabled="disabled || busy || readingFile" @click="voiceActive?speech?.cancel():speech?.start()" />
        <ElButton class="agent-send" type="primary" native-type="submit" :icon="ArrowUp" :loading="busy || voiceProcessing"
          :disabled="disabled || readingFile || (voiceActive ? !voiceCanSend : (!value.trim() && !attachments.length))" aria-label="发送" :title="voiceActive?'结束录音，识别纠正后发送':'回车发送，⇧ + 回车换行'"><span class="tool-label">发送</span></ElButton>
      </div>
    </div>
    <div v-if="projectRefs.length" class="composer-sharing"><ElCheckbox :model-value="!!shareProject" :disabled="disabled || busy" @change="value=>shareProject=value?projectRefs[0]!.id:''">把本轮讨论共享到项目</ElCheckbox><ElSelect v-if="shareProject && projectRefs.length>1" v-model="shareProject" aria-label="共享讨论的项目" :disabled="disabled || busy"><ElOption v-for="reference in projectRefs" :key="reference.id" :value="reference.id" :label="'已引用项目 '+(projectRefs.indexOf(reference)+1)" /></ElSelect><small>共享讨论供项目成员参考，业务状态仍以已确认记录为准。</small></div>
  </form>
</template>

<style scoped>
.agent-composer { padding: 10px 11px 8px; border: 1px solid var(--el-border-color); border-radius: 13px;
  background: var(--el-bg-color); box-shadow: 0 3px 15px #1d2d1e0c; }
.agent-composer:focus-within { border-color: var(--el-color-primary-light-3); }
.agent-composer :deep(.el-textarea__inner) { box-shadow: none; padding: 2px 1px; background: transparent; font-size: 13px; line-height: 1.7; }
.agent-composer-tools { display: flex; flex-wrap:wrap; justify-content: flex-start; gap: 7px; align-items: center; margin-top: 11px; }
.agent-composer-actions { margin-left:auto;display:flex;align-items:center;gap:7px;flex-shrink:0; }
.agent-composer-actions .agent-send { display:inline-flex;align-items:center;justify-content:center;white-space:nowrap;margin-left:0;border-radius:6px;width:auto;min-width:34px;height:34px;min-height:34px;padding:0 10px; }
.agent-composer-actions .agent-mic {width:34px;height:34px;min-height:34px;border-radius:9px;color:var(--muted)}
.is-voice .agent-mic{color:var(--brand);background:var(--brand-soft);border:1px solid var(--line)}
.is-voice .agent-mic:hover{color:var(--el-color-danger)}
.composer-attachments { display:flex;flex-wrap:wrap;gap:6px;margin-top:8px;font-size:12px; }
.composer-attachments > span { display:inline-flex;align-items:center;padding:0 5px;border:1px solid var(--line);border-radius:6px;max-width:100%;overflow-wrap:anywhere; }
.composer-error { color:var(--el-color-danger);font-size:12px; }
.composer-sharing{display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin-top:8px}.composer-sharing small{color:var(--muted);font-size:11px}
</style>
