<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { ElButton } from 'element-plus'
import type { Meeting } from '../../api/meetings'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { meetings } from '../../application/meetings'
import MeetingRoom from './MeetingRoom.vue'
import './meetings.css'
const props=defineProps<{id:string}>()
const meeting=ref<Meeting>(), error=ref(''), loading=ref(false)
let revision=0, timer:ReturnType<typeof setTimeout>|undefined
function update(value:Meeting){
  if(value.id===props.id && (!meeting.value || value.version >= meeting.value.version))meeting.value=value
}
async function load(){
  if(timer)clearTimeout(timer)
  const token=++revision;error.value='';loading.value=true
  try{const value=await meetings.detail(props.id);if(token===revision)update(value)}
  catch(failure){
    if(token===revision){
      error.value=errorMessage(failure)
      if(failure instanceof WorkstationError && [401,403,404].includes(failure.status))meeting.value=undefined
    }
  }finally{
    if(token===revision){
      loading.value=false
      if(meeting.value && meeting.value.status!=='CONFIRMED')timer=setTimeout(load,8000)
    }
  }
}
watch(()=>props.id,()=>{meeting.value=undefined;void load()},{immediate:true})
onBeforeUnmount(()=>{revision++;if(timer)clearTimeout(timer)})
</script>
<template>
  <section class="meeting-page meeting-detail admin-theme">
    <RouterLink v-if="!meeting" class="meeting-back" :to="{name:'meetings'}">返回所有会议</RouterLink>
    <p v-if="error" class="meeting-error" role="alert">{{error}} <ElButton size="small" @click="load">重新读取</ElButton></p>
    <p v-if="loading && !meeting" role="status">正在读取会议…</p>
    <MeetingRoom v-if="meeting" :key="meeting.id" :meeting="meeting" @updated="update" @refresh="load"/>
  </section>
</template>
