<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { AtSign, Paperclip, SendHorizontal, Sparkles, X } from 'lucide-vue-next'
import { ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus'
import type { StageSourceChoice, StageSourceRef } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'

const props = defineProps<{projectId:string; stageId:string; members:{id:string;name:string}[]; busy:boolean}>()
const emit = defineEmits<{ask:[text:string, sources:StageSourceRef[]]}>()
const text = ref(''), input = ref<HTMLInputElement>(), reading = ref(false), error = ref('')
const files = ref<StageSourceChoice[]>([]), selected = ref<StageSourceChoice[]>([])
function attach(file:StageSourceChoice) {
  if (selected.value.length < 4 && !selected.value.some(row=>row.id===file.id)) selected.value.push(file)
}
function memberLabel(member:{id:string;name:string}) {
  return props.members.some(row=>row.id!==member.id && row.name===member.name) ? member.name+'（'+member.id+'）' : member.name
}
function submit() {
  if (props.busy || (!text.value.trim() && !selected.value.length)) return
  emit('ask',text.value.trim() || '请核对所选资料与本阶段的办理事项。',selected.value.map(({id,version})=>({id,version})))
}
let generation = 0
watch([()=>props.projectId,()=>props.stageId,viewer],(_,__,cleanup)=>{
  generation++; cleanup(()=>{generation++})
  text.value=''; files.value=[]; selected.value=[]; error.value=''; reading.value=false
},{immediate:true})
async function listFiles(open:boolean) {
  if (!open) return
  const token = ++generation
  files.value=[]; error.value=''; reading.value=true
  try {
    const result = await projectActions.stageTopic(props.projectId,props.stageId)
    if (token===generation) files.value = result.sources
  } catch (failure) {if(token===generation) error.value=errorMessage(failure)}
  finally {if(token===generation) reading.value=false}
}
function insert(value:string) {
  const el=input.value
  if (!el) return
  const start=el.selectionStart ?? text.value.length, end=el.selectionEnd ?? start
  if (text.value.length-end+start+value.length>2000) return
  text.value=text.value.slice(0,start)+value+text.value.slice(end)
  void nextTick(()=>{el.focus();el.setSelectionRange(start+value.length,start+value.length)})
}
</script>
<template>
  <form class="stage-launch" aria-label="发起阶段对话" @submit.prevent="submit">
    <div v-if="selected.length" class="selected-sources" aria-label="已引用的阶段资料">
      <button v-for="file in selected" :key="file.id" type="button" :aria-label="'移除引用 '+file.title" @click="selected=selected.filter(row=>row.id!==file.id)"><Paperclip/>{{file.title}} · V{{file.version}}<X/></button>
    </div>
    <Sparkles class="spark" aria-hidden="true"/>
    <input ref="input" v-model="text" maxlength="2000" aria-label="阶段问题" placeholder="开始对话，例如：“帮我整理本阶段还缺哪些材料？”" :disabled="busy"/>
    <ElDropdown trigger="click" @visible-change="listFiles" @command="attach">
      <button type="button" class="accessory" aria-label="引用阶段资料" title="引用阶段资料"><Paperclip/></button>
      <template #dropdown><ElDropdownMenu class="quick-choices">
        <ElDropdownItem v-if="reading || error || !files.length" disabled>{{reading?'正在读取资料…':error || '本阶段暂无可引用的资料'}}</ElDropdownItem>
        <ElDropdownItem v-for="file in files" :key="file.id" :command="file" :disabled="selected.length>=4 || selected.some(s=>s.id===file.id)">
          <span class="quick-source"><strong>{{file.title}} · V{{file.version}}</strong><small>{{file.preview}}</small><small v-if="files.some(row=>row.id!==file.id && row.title===file.title)">编号 {{file.id}}</small></span>
        </ElDropdownItem>
      </ElDropdownMenu></template>
    </ElDropdown>
    <ElDropdown trigger="click" @command="(name:string)=>insert('@'+name+' ')">
      <button type="button" class="accessory" aria-label="引用项目成员姓名" title="引用项目成员姓名"><AtSign/></button>
      <template #dropdown><ElDropdownMenu class="quick-choices">
        <ElDropdownItem v-if="!members.length" disabled>暂无可引用的项目成员</ElDropdownItem>
        <ElDropdownItem v-for="member in members" :key="member.id" :command="memberLabel(member)">{{memberLabel(member)}}</ElDropdownItem>
      </ElDropdownMenu></template>
    </ElDropdown>
    <button class="send" :disabled="busy || (!text.trim() && !selected.length)" aria-label="发送到阶段对话" title="发送到阶段对话"><SendHorizontal/></button>
  </form>
</template>
<style scoped>
.selected-sources{display:flex;flex:0 0 100%;min-width:0;gap:4px;flex-wrap:wrap}.selected-sources button{display:inline-flex;max-width:100%;gap:4px;color:var(--brand);background:var(--brand-soft);border-radius:4px;font-size:12px;overflow-wrap:anywhere}.selected-sources svg{width:12px;height:12px;flex:none}.quick-source{display:grid;gap:2px;white-space:normal;overflow-wrap:anywhere;font-size:13px}.quick-source small{color:var(--muted);line-height:1.35}.stage-launch{flex:none;display:flex;flex-wrap:wrap;align-items:center;gap:12px;min-height:48px;border:1px solid var(--line);border-radius:9px;background:var(--surface);padding:6px 12px;box-sizing:border-box;row-gap:4px}
.stage-launch:focus-within{border-color:var(--brand)}.spark{color:var(--brand);width:20px;height:20px;flex:none}
input{flex:1;min-width:0;border:0;background:transparent;color:var(--text);font:inherit;font-size:14px;outline:none}
button{display:grid;place-items:center;border:0;background:transparent;cursor:pointer;color:var(--muted);padding:3px}.accessory:hover{color:var(--brand)}button svg{width:18px;height:18px}
.send{width:43px;height:32px;flex:none;border-radius:6px;background:var(--brand);color:white}.send:disabled{opacity:.55;cursor:default}.quick-choices{max-width:min(340px,90vw);max-height:280px;overflow:auto}
@container project-workspace (max-width:620px){.stage-launch{min-height:39px;gap:5px;padding:4px 7px}.spark{width:15px}.send{width:32px;height:27px}input{font-size:13px}}
</style>
