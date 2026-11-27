import { readonly, shallowRef, watch } from 'vue'
import { speechVoiceApi } from '../api/speech-voice'
import type { SpeechVoice } from '../api/speech-voice'
import { viewer, withSession } from './session'

const configured = shallowRef<SpeechVoice>()
export const companySpeechVoice = readonly(configured)
watch(() => viewer.value?.employeeId, () => { configured.value = undefined })
export async function loadCurrentSpeechVoice() {
  const value = await withSession(speechVoiceApi.current)
  configured.value = value
  return value
}
export const loadSpeechVoiceSettings = () => withSession(speechVoiceApi.settings)
export async function saveCompanySpeechVoice(speaker: string, version: number) {
  const value = await withSession(() => speechVoiceApi.save(speaker, version))
  configured.value = value
  return value
}
