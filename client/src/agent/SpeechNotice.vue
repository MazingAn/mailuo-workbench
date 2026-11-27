<script setup lang="ts">
import {computed} from 'vue'
import {CircleAlert} from 'lucide-vue-next'
const props=defineProps<{title:string;message:string}>()
const reason=computed(()=>{
  if(/(?:502|503|504|工作站请求失败|Failed to fetch|NetworkError)/i.test(props.message))return '语音服务暂时不可用，请稍后重试。'
  if(/(?:429|正在处理|正在被占用)/.test(props.message))return '语音服务正在处理其他任务，请稍后重试。'
  if(/(?:401|会话已失效|登录已变更)/.test(props.message))return '登录状态已失效，请重新登录后重试。'
  return props.message.replace(/\s*[（(]请求编号[^）)]*[）)]\s*/g,'').trim()
})
const showDetails=computed(()=>reason.value!==props.message)
</script>
<template>
  <div class="speech-notice" role="alert">
    <CircleAlert :size="17" class="speech-notice-icon" aria-hidden="true" />
    <div class="speech-notice-body"><p class="speech-notice-title">{{title}}</p><p class="speech-notice-reason">{{reason}}</p>
      <div v-if="$slots.default" class="speech-notice-actions"><slot /></div>
      <details v-if="showDetails"><summary>查看错误详情</summary><p>{{message}}</p></details>
    </div>
  </div>
</template>
<style scoped>
.speech-notice{display:flex;align-items:flex-start;gap:9px;max-width:100%;margin-top:10px;padding:11px 13px;border:1px solid color-mix(in srgb,var(--warning) 18%,var(--line));border-radius:9px;background:var(--warning-soft);color:var(--warning);font-size:12px;line-height:1.6;text-align:left}
.speech-notice-icon{flex:none;margin-top:2px}.speech-notice-body{min-width:0;flex:1}.speech-notice p{margin:0;overflow-wrap:anywhere}.speech-notice-title{font-weight:600;font-size:12px;color:var(--text)}.speech-notice-reason{margin-top:2px!important;color:var(--muted)}
.speech-notice-actions{display:flex;flex-wrap:wrap;align-items:center;gap:6px;margin-top:7px;color:var(--muted)}
.speech-notice-actions:deep(button){appearance:none;border:1px solid color-mix(in srgb,var(--warning) 20%,var(--line));border-radius:5px;background:var(--surface);color:var(--text);font:inherit;font-size:12px;line-height:1.5;padding:3px 8px;cursor:pointer}
.speech-notice details{margin-top:5px;color:var(--muted);font-size:11px}.speech-notice summary{width:fit-content;cursor:pointer}.speech-notice details p{padding:5px 0 0;font-family:var(--el-font-family)}
</style>
