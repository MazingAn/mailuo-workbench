<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElOption, ElSelect } from 'element-plus'
import { Microphone } from '@element-plus/icons-vue'
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import SpeechPlayback from '../agent/SpeechPlayback.vue'
import { errorMessage } from '../api/workstation'
import type { SpeechVoiceSettings } from '../api/speech-voice'
import { loadSpeechVoiceSettings, saveCompanySpeechVoice } from '../application/speech-voice'

const settings = ref<SpeechVoiceSettings>(), selected = ref(''), busy = ref(false), error = ref(''), notice = ref('')
const pendingChange = computed(() => !!settings.value && selected.value !== settings.value.current.speaker)
const selectedVoice = computed(() => settings.value?.options.find(option => option.id === selected.value))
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
        <header><h2>公司统一音色</h2><p>全员的普通对话、合同对话、项目对话和手动朗读使用此音色。</p></header>
        <div class="speech-current"><span>当前生效</span><strong>{{ settings.current.label }}</strong><small>配置版本 {{ settings.current.version }}</small></div>
        <div class="speech-choice">
          <label for="company-voice">选择音色 <span v-if="pendingChange" class="speech-pending" role="status">待保存</span></label>
          <ElSelect id="company-voice" v-model="selected" aria-label="公司统一音色" :disabled="busy" @change="notice = ''">
            <ElOption v-for="option in settings.options" :key="option.id" :value="option.id" :label="option.label" />
          </ElSelect>
          <p v-if="selectedVoice?.description">{{ selectedVoice.description }}</p>
          <p>朗读风格 · 自然清晰、语速稍快、干练利落</p>
        </div>
        <div class="speech-preview">
          <SpeechPlayback v-if="selected" :key="'preview-'+selected" :context-key="'preview-'+selected" :preview-speaker="selected" :text="settings.previewText" :disabled="busy" />
          <ElButton type="primary" :loading="busy" :disabled="!pendingChange" @click="save">保存统一音色</ElButton>
          <ElButton v-if="pendingChange" text :disabled="busy" @click="selected = settings.current.speaker">撤销选择</ElButton>
        </div>
        <p class="speech-scope">可先试听，保存后全公司从下一次朗读起使用所选音色。</p>
      </template>
    </section>
  </AdminPage>
</template>
<style scoped>
.speech-settings { display: grid; align-content: start; gap: 16px; width: 100%; min-width: 0; max-width: 710px; box-sizing: border-box; padding: 10px 0 18px; overflow: auto; }
.speech-settings h2 { font-size: 17px; margin: 0 0 5px; }
.speech-settings p { color: var(--muted); font-size: 13px; line-height: 1.55; margin: 0; }
.speech-current { display: flex; flex-wrap: wrap; align-items: baseline; gap: 8px 12px; padding: 12px 14px; background: var(--brand-soft); border-radius: 8px; font-size: 13px; }
.speech-current strong { font-size: 15px; }
.speech-current small { margin-left: auto; color: var(--muted); }
.speech-choice { display: grid; max-width: 460px; gap: 5px; }
.speech-choice label { display: flex; align-items: center; gap: 9px; font-size: 13px; font-weight: 550; }
.speech-pending { color: var(--brand); font-size: 12px; font-weight: 400; }
.speech-preview { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.speech-preview :deep(.el-button + .el-button) { margin-left: 0; }
.speech-settings .speech-scope { margin-top: -8px; font-size: 12px; }
</style>
