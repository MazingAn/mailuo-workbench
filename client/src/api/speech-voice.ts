import { command } from './workstation'

export interface SpeechVoice { id: string; speaker: string; label: string; instruction: string; version: number }
export interface SpeechVoiceSettings { current: SpeechVoice; options: { id: string; label: string; description: string }[]; previewText:string }
export const speechVoiceApi = {
  current: () => command<SpeechVoice>('speech_voice_configuration', { operation: 'current' }),
  settings: () => command<SpeechVoiceSettings>('speech_voice_configuration', { operation: 'settings' }),
  save: (speaker: string, version: number) => command<SpeechVoice>('speech_voice_configuration', { operation: 'save', input: { speaker, version } }),
  cancelPreview: (requestId:string)=>command<{cancelled:boolean}>('speech_voice_configuration',{operation:'cancel-preview',input:{requestId}}),
}
