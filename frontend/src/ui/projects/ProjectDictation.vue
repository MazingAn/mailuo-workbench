<script setup lang="ts">
import {ref} from 'vue'
import {Mic, Check, X} from 'lucide-vue-next'
import SpeechInput from '../../agent/SpeechInput.vue'
defineProps<{label?:string; contextKey:string; context?:string; disabled?:boolean}>()
const emit = defineEmits<{text:[value:string]; busy:[active:boolean]}>()
const speech = ref<InstanceType<typeof SpeechInput>>()
</script>
<template>
  <div class="project-dictation">
    <SpeechInput ref="speech" :context-key="contextKey" :context="context" :disabled="disabled"
      form-input @submit="emit('text',$event)" @insert="emit('text',$event)" @busy="emit('busy',$event)" />
    <button v-if="!speech?.active" type="button" :disabled="disabled" @click="speech?.start()"><Mic/>{{label || '语音补充'}}</button>
    <template v-else>
      <button type="button" :disabled="!speech?.canSend || speech?.processing" @click="speech?.send()"><Check/>完成录入</button>
      <button type="button" @click="speech?.cancel()"><X/>取消录音</button>
    </template>
  </div>
</template>
<style scoped>
.project-dictation button {display:inline-flex;align-items:center;gap:5px;padding:5px 8px;border:0;border-radius:5px;background:var(--surface-quiet);color:var(--brand);font:inherit;font-size:13px;cursor:pointer}
.project-dictation button:disabled {opacity:.55}
.project-dictation svg {width:15px;height:15px}
</style>
