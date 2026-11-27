<script setup lang="ts">
import {computed} from 'vue'
import {Volume2,Play,Pause,Square,RotateCcw,LoaderCircle,Check} from 'lucide-vue-next'
const props=withDefaults(defineProps<{phase:string;disabled?:boolean;idleLabel?:string}>(),{idleLabel:'朗读'})
defineEmits<{toggle:[];stop:[];replay:[]}>()
const idle=computed(()=>!props.phase||props.phase==='idle')
const finished=computed(()=>props.phase==='finished')
const waiting=computed(()=>['warming','recovering','generating','buffering','stopping'].includes(props.phase))
const status=computed(()=>props.phase==='recovering'?'正在恢复语音服务':props.phase==='warming'?'语音服务正在预热':props.phase==='paused'?'已暂停':finished.value?'朗读完成':props.phase==='stopping'?'正在停止':waiting.value?'准备语音':props.phase==='error'?'朗读未完成':'正在朗读')
const label=computed(()=>idle.value?props.idleLabel:finished.value?'重新朗读':props.phase==='paused'?'继续朗读':props.phase==='error'?'重试朗读':'暂停朗读')
</script>
<template>
  <div class="speech-controls" :class="{'is-idle':idle,'is-finished':finished,'is-error':phase==='error'}" role="group" aria-label="语音播放">
    <span v-if="!idle" class="speech-controls-status">
      <LoaderCircle v-if="waiting" class="speech-controls-spinner" :size="14" aria-hidden="true" />
      <Check v-else-if="finished" :size="14" aria-hidden="true" />
      <span v-else-if="phase==='playing'" class="speech-output-bars" aria-hidden="true"><i/><i/><i/></span>
      <Pause v-else-if="phase==='paused'" :size="13" aria-hidden="true" />
      <Volume2 v-else :size="14" aria-hidden="true" />
      {{status}}
    </span>
    <button type="button" class="speech-control-main" :disabled="disabled||phase==='stopping'" :aria-label="label" @click="finished?$emit('replay'):$emit('toggle')">
      <RotateCcw v-if="finished" :size="14" aria-hidden="true" />
      <Volume2 v-else-if="idle||phase==='error'" :size="14" aria-hidden="true" />
      <Play v-else-if="phase==='paused'" :size="14" aria-hidden="true" />
      <Pause v-else :size="14" aria-hidden="true" />{{label}}
    </button>
    <template v-if="!idle&&!finished">
      <button type="button" class="speech-control-stop" :disabled="disabled||phase==='stopping'" aria-label="停止朗读" @click="$emit('stop')"><Square :size="13" aria-hidden="true" />停止朗读</button>
      <button v-if="phase==='paused'" type="button" :disabled="disabled" aria-label="重新朗读" @click="$emit('replay')"><RotateCcw :size="13" aria-hidden="true" />重新朗读</button>
    </template>
  </div>
</template>
<style scoped>
.speech-controls{display:inline-flex;align-items:center;flex-wrap:wrap;gap:5px;max-width:100%;padding:5px 6px 5px 11px;margin:8px 0 0;border:1px solid var(--line);border-radius:10px;background:var(--surface);font-size:12px;line-height:1.4}
.speech-controls-status{display:inline-flex;align-items:center;gap:6px;color:var(--muted);padding-right:8px;margin-right:3px;border-right:1px solid var(--line);white-space:nowrap}
.speech-controls-status>svg,.speech-output-bars{color:var(--success)}
.speech-controls button{appearance:none;display:inline-flex;align-items:center;justify-content:center;gap:5px;min-height:29px;padding:4px 8px;border:0;border-radius:6px;background:transparent;font:inherit;color:var(--muted);cursor:pointer;white-space:nowrap;transition:background .15s,color .15s}
.speech-controls button:hover{background:var(--surface-quiet);color:var(--text)}
.speech-controls button:focus-visible{outline:2px solid var(--brand);outline-offset:2px}
.speech-controls button:disabled{opacity:.5;cursor:default}
.speech-controls .speech-control-main{background:var(--brand-soft);color:var(--brand);font-weight:550}
.speech-controls .speech-control-main:hover{background:var(--surface-hover)}
.speech-controls .speech-control-stop:hover{background:color-mix(in srgb,var(--el-color-danger) 8%,white);color:var(--el-color-danger)}
.speech-controls.is-idle,.speech-controls.is-finished{border-color:transparent;background:transparent;padding:0;gap:6px}
.is-idle .speech-control-main,.is-finished .speech-control-main{background:transparent;color:var(--muted);font-weight:400}
.is-idle .speech-control-main{border:1px solid var(--line);background:var(--surface);padding-inline:9px}
.is-idle .speech-control-main:hover,.is-finished .speech-control-main:hover{background:var(--brand-soft);color:var(--brand)}
.is-finished .speech-controls-status{border:0;font-size:11px}
.is-error .speech-controls-status{color:var(--warning)}
.is-error .speech-controls-status>svg{color:var(--warning)}
.speech-output-bars{display:flex;align-items:center;gap:2px;height:14px}.speech-output-bars i{width:2px;height:6px;border-radius:2px;background:currentColor;animation:speech-bars 1s ease-in-out infinite}.speech-output-bars i:nth-child(2){height:12px;animation-delay:.18s}.speech-output-bars i:nth-child(3){height:9px;animation-delay:.36s}
.speech-controls-spinner{animation:speech-spin 1.1s linear infinite}@keyframes speech-spin{to{transform:rotate(360deg)}}@keyframes speech-bars{50%{transform:scaleY(.45)}}
@media(max-width:520px){.speech-controls{gap:3px;padding-left:8px}.speech-controls-status{padding-right:5px;margin-right:0}.speech-controls button{padding-inline:6px}}
@media(prefers-reduced-motion:reduce){.speech-output-bars i,.speech-controls-spinner{animation:none}.speech-controls button{transition:none}}
</style>
