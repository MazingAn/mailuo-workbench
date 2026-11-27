<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElOption, ElSelect } from 'element-plus'
import { Microphone } from '@element-plus/icons-vue'
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import SpeechPlayback from '../agent/SpeechPlayback.vue'
import { errorMessage } from '../api/workstation'
import type { SpeechVoiceSettings } from '../api/speech-voice'
import { loadSpeechVoiceSettings, saveCompanySpeechVoice } from '../application/speech-voice'

const settings = ref<SpeechVoiceSettings>(), selected = ref(''), busy = ref(false), error = ref(''), notice = ref('')
async function load() {
  busy.value = true; error.value = ''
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
    notice.value = '公司统一音色已保存，下次朗读生效。'
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>
<template>
  <AdminPage aria-label="公司统一语音配置">
    <AdminPageToolbar title="语音配置" title-id="speech-configuration-title" :icon="Microphone">
      <template #actions><ElButton @click="$router.push({ name: 'model-configuration' })">大模型配置</ElButton><ElButton :loading="busy" @click="load">刷新</ElButton></template>
    </AdminPageToolbar>
    <section class="speech-settings">
      <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
      <ElAlert v-if="notice" :title="notice" type="success" show-icon @close="notice = ''" />
      <template v-if="settings">
        <header><h2>公司统一音色</h2><p>普通对话、合同对话、项目对话及手动朗读共用一份设置。员工不能在单个对话里切换音色，本机显卡朗读也遵循此配置。</p></header>
        <div class="speech-current"><span>当前生效</span><strong>{{ settings.current.label }}</strong><small>配置版本 {{ settings.current.version }}</small></div>
        <label>选择统一音色<ElSelect v-model="selected" aria-label="公司统一音色" :disabled="busy"><ElOption v-for="option in settings.options" :key="option.id" :value="option.id" :label="option.label" /></ElSelect></label>
        <p class="speech-description">{{ settings.options.find(option => option.id === selected)?.description }}</p>
        <label>朗读风格<span class="speech-style">自然清晰 · 语速稍快 · 干练利落</span></label>
        <div class="speech-preview"><span>试听所选音色</span><SpeechPlayback v-if="selected" :key="'preview-'+selected" :context-key="'preview-'+selected" :preview-speaker="selected" :text="settings.previewText" :disabled="busy" /><small>试听不保存，也不改变公司当前生效音色。</small></div>
        <footer><small>保存后所有新朗读使用同一音色，正在播放的内容保持本条声线。</small><ElButton type="primary" :loading="busy" :disabled="selected === settings.current.speaker" @click="save">保存统一音色</ElButton></footer>
      </template>
    </section>
  </AdminPage>
</template>
<style scoped>
.speech-settings { display: grid; gap: 18px; width: 100%; min-width: 0; box-sizing: border-box; max-width: 760px; padding: 24px; overflow: auto; }
header h2 { font-size: 18px; margin: 0 0 8px; }header p,.speech-description,footer small { color: var(--muted); font-size: 12px; line-height: 1.8; margin: 0; }
.speech-current { display: flex; flex-wrap: wrap; align-items: center; gap: 14px; padding: 16px; background: var(--brand-soft); border-radius: 10px; font-size: 12px; }.speech-current strong { font-size: 15px; }.speech-current small { margin-left: auto; color: var(--muted); }
label { display: grid; gap: 8px; font-size: 13px; max-width: 420px; }.speech-style { color: var(--muted); font-size: 12px; }
.speech-description { margin-top: -10px; }.speech-preview { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; padding-top: 12px; font-size: 12px; border-top: 1px solid var(--line); }.speech-preview>small{flex-basis:100%;color:var(--muted)}footer { display: flex; align-items: center; gap: 18px; padding-top: 10px; }footer small { flex: 1; }
@media(max-width:600px) { .speech-settings { padding: 16px; }footer { align-items: flex-start; flex-direction: column; } }
</style>
