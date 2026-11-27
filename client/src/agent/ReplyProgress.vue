<script setup lang="ts">
import {LoaderCircle} from 'lucide-vue-next'
import SpeechControls from './SpeechControls.vue'
import SpeechNotice from './SpeechNotice.vue'
import MessageMarkdown from './MessageMarkdown.vue'
defineProps<{text:string;status:string;active:boolean;audioState:string;audioError:string;paused:boolean}>()
defineEmits<{toggleAudio:[];stopAudio:[];replayAudio:[]}>()
</script>
<template><div class="reply-progress" :aria-busy="active">
  <MessageMarkdown v-if="text" :text="text" />
  <p v-if="active" class="reply-status" role="status"><LoaderCircle :size="13" aria-hidden="true" />{{status}}</p>
  <SpeechControls v-if="audioState && audioState!=='stopped' && !audioError" :phase="paused?'paused':audioState" @toggle="$emit('toggleAudio')" @stop="$emit('stopAudio')" @replay="$emit('replayAudio')" />
  <SpeechNotice v-if="audioError" title="朗读未完成" :message="audioError"><span>文字回复不受影响，可通过本条回复的朗读按钮重试。</span></SpeechNotice>
</div></template>
<style scoped>.reply-status{display:flex;gap:7px;align-items:center;color:var(--muted);font-size:12px;margin:10px 0 4px}.reply-status svg{animation:reply-spin 1.2s linear infinite}@keyframes reply-spin{to{transform:rotate(360deg)}}@media(prefers-reduced-motion:reduce){.reply-status svg{animation:none}}</style>
