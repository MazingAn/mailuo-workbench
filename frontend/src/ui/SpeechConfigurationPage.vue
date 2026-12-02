<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElOption, ElSelect } from 'element-plus'
import { CircleCheck, RefreshCw, Settings } from 'lucide-vue-next'
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import SystemSettingsNav from './SystemSettingsNav.vue'
import SpeechPlayback from '../agent/SpeechPlayback.vue'
import { errorMessage } from '../api/workstation'
import type { SpeechVoiceSettings } from '../api/speech-voice'
import { loadSpeechVoiceSettings, saveCompanySpeechVoice } from '../application/speech-voice'

const settings = ref<SpeechVoiceSettings>(), selected = ref(''), busy = ref(false), error = ref(''), notice = ref('')
const pendingChange = computed(() => !!settings.value && selected.value !== settings.value.current.speaker)
const selectedVoice = computed(() => settings.value?.options.find(option => option.id === selected.value))
async function load() {
  busy.value = true; error.value = ''; notice.value = ''
  try { settings.value = await loadSpeechVoiceSettings(); selected.value = settings.value.current.speaker }
  catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(load)
async function save() {
  if (!settings.value || busy.value) return
  busy.value = true; error.value = ''; notice.value = ''
  try {
    settings.value.current = await saveCompanySpeechVoice(selected.value, settings.value.current.version)
    notice.value = '已保存为公司音色：' + settings.value.current.label
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>
<template>
  <AdminPage aria-label="公司统一语音配置">
    <AdminPageToolbar title="系统配置" title-id="speech-configuration-title" :icon="Settings">
      <template #actions><ElButton :icon="RefreshCw" :loading="busy" @click="load">刷新</ElButton></template>
      <template #sections><SystemSettingsNav /></template>
    </AdminPageToolbar>
    <section class="speech-settings">
      <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
      <p v-if="!settings && busy" role="status">正在读取音色配置…</p>
      <div v-if="settings" class="speech-fields">
        <header><h2>语音配置</h2><p>选择音色后可以先试听。保存后，全公司的对话从下一次朗读起使用该音色。</p></header>
        <div class="speech-choice">
          <label for="company-voice">候选音色</label>
          <div><ElSelect id="company-voice" v-model="selected" aria-label="候选音色" :disabled="busy" @change="notice = ''">
            <ElOption v-for="option in settings.options" :key="option.id" :value="option.id" :label="option.label" />
          </ElSelect>
          <p v-if="selectedVoice?.description" class="voice-description">{{ selectedVoice.description }}</p></div>
        </div>
        <div class="speech-preview">
          <SpeechPlayback v-if="selected" :key="'preview-'+selected" :context-key="'preview-'+selected" :preview-speaker="selected" :text="settings.previewText" :disabled="busy" />
          <span v-if="pendingChange" role="status">仅试听所选音色，尚未保存</span>
        </div>
      </div>
      <footer v-if="settings" class="speech-footer">
        <span class="current-voice" role="status"><CircleCheck :size="16" aria-hidden="true" />{{ notice || ('当前公司音色：' + settings.current.label) }}<small>版本 {{ settings.current.version }}</small></span>
        <div class="speech-actions">
          <ElButton v-if="pendingChange" text :disabled="busy" @click="selected = settings.current.speaker">撤销选择</ElButton>
          <ElButton type="primary" :loading="busy" :disabled="!pendingChange" @click="save">保存为公司音色</ElButton>
        </div>
      </footer>
    </section>
  </AdminPage>
</template>
<style scoped>
.speech-settings { display: flex; flex-direction: column; align-self: flex-start; width: min(100%, 760px); min-height: 0; gap: 12px; }
.speech-fields { min-height: 0; overflow: auto; display: grid; align-content: start; gap: var(--space-5); padding: 4px 2px; }
.speech-settings h2 { font-size: 17px; margin: 0 0 5px; }
.speech-settings p { color: var(--muted); font-size: 13px; line-height: 1.55; margin: 0; }
.speech-choice { display: grid; grid-template-columns: auto minmax(0,1fr); gap: 12px; align-items: start; }
.speech-choice label { line-height: var(--control-height); font-size: 13px; font-weight: 550; }
.speech-settings .voice-description { margin-top: 5px; font-size: 12px; }
.speech-preview,.speech-footer,.speech-actions,.current-voice { display:flex; align-items:center; flex-wrap:wrap; gap:8px; }
.speech-preview { font-size: 12px; color: var(--muted); }
.speech-footer { flex: none; justify-content: space-between; border-top: 1px solid var(--line); padding: 14px 0 4px; }
.current-voice { color: var(--success); font-size: 13px; }
.current-voice small { color: var(--muted); font-size: 12px; }
.speech-actions { margin-left: auto; }
.speech-actions :deep(.el-button + .el-button) { margin-left: 0; }
@media(max-width: 480px) { .speech-choice { grid-template-columns: 1fr; gap: 4px; } .speech-choice label {line-height: 1.5;} }
</style>
