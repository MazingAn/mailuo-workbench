<script setup lang="ts">
import { computed } from 'vue'
import MessageMarkdown from './MessageMarkdown.vue'
const props=defineProps<{text:string}>()
const parts=computed(()=>{
  const files:{name:string;text:string}[]=[]
  const text=props.text.replace(/<对话附件 文件名="([^"]*)">\n?([\s\S]*?)\n?<\/对话附件>/g,(_,name,content)=>{files.push({name,text:content});return ''}).replace(/\n（附件较长，仅提供前12000字）/g,'').trim()
  return {text,files}
})
</script>
<template><div class="user-message"><MessageMarkdown :text="parts.text" /><details v-for="(file,index) in parts.files" :key="index"><summary>附件：{{file.name}}</summary><pre>{{file.text}}</pre></details></div></template>
<style scoped>.user-message{min-width:0;overflow-wrap:anywhere}.user-message details{margin-top:8px;font-size:12px}.user-message summary{cursor:pointer;color:var(--el-color-primary)}.user-message pre{max-height:220px;overflow:auto;white-space:pre-wrap;font:inherit;line-height:1.6}</style>
