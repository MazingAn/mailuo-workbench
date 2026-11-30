<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElButton } from 'element-plus'
import { Trash2 } from 'lucide-vue-next'
import type { CalendarEntry } from '../../api/meetings'
import { errorMessage } from '../../api/workstation'
import { dateInput, displayTime, meetings } from '../../application/meetings'
import { confirmAction } from '../primitives/confirm-action'
const now=new Date(); now.setMinutes(Math.ceil(now.getMinutes()/15)*15,0,0)
const month=ref(dateInput(now).slice(0,7)), rows=ref<CalendarEntry[]>([])
const title=ref(''), start=ref(dateInput(now)), end=ref(dateInput(new Date(+now+3600000)))
const request=ref(crypto.randomUUID()), error=ref(''), busy=ref(''), loading=ref(false)
watch([title,start,end],()=>{request.value=crypto.randomUUID()},{flush:'sync'})
let generation=0
async function load(){
  const token=++generation
  if(!/^\d{4}-\d{2}$/.test(month.value)){rows.value=[];loading.value=false;return}
  loading.value=true;error.value=''
  const first=new Date(month.value+'-01T00:00'), next=new Date(first)
  next.setMonth(next.getMonth()+1)
  try{const entries=await meetings.calendar(first.toISOString(),next.toISOString());if(generation===token)rows.value=entries}
  catch(failure){if(generation===token){error.value=errorMessage(failure);rows.value=[]}}
  finally{if(generation===token)loading.value=false}
}
watch(month,load,{immediate:true})
async function add(){
  if(busy.value)return
  const from=new Date(start.value), to=new Date(end.value)
  if(!Number.isFinite(+from)||!Number.isFinite(+to)||to<=from){error.value='请选择有效的开始和结束时间。';return}
  busy.value='add';error.value=''
  try{
    await meetings.addBusy({id:request.value,title:title.value.trim()||'个人忙时',startAt:from.toISOString(),endAt:to.toISOString()})
    const target=start.value.slice(0,7)
    if(month.value===target)await load();else month.value=target
    title.value='';request.value=crypto.randomUUID()
  }catch(failure){error.value=errorMessage(failure)}finally{busy.value=''}
}
async function remove(entry:CalendarEntry){
  if(busy.value)return
  try{await confirmAction('该时段将恢复为可排期时间。','移除日历占用？',{confirmButtonText:'移除占用'})}catch{return}
  busy.value=entry.id;error.value=''
  try{await meetings.removeBusy(entry.id);await load()}catch(failure){error.value=errorMessage(failure)}finally{busy.value=''}
}
</script>
<template>
  <section class="meeting-card">
    <h2>我的日历占用</h2><p class="meeting-muted">排期会避开你的忙时，其他参会人无法查看占用名称。</p>
    <fieldset class="meeting-fields" :disabled="!!busy">
      <label>占用名称<input v-model="title" maxlength="120" placeholder="例如：客户外出、项目交付"></label>
      <div class="meeting-fields-inline"><label>开始时间<input v-model="start" type="datetime-local"></label><label>结束时间<input v-model="end" type="datetime-local"></label></div>
      <div><ElButton type="primary" :disabled="!!busy" :loading="busy==='add'" @click="add">添加占用</ElButton></div>
    </fieldset>
    <div class="meeting-row"><h3>已登记占用</h3><label>查看月份<input type="month" v-model="month" :disabled="!!busy"></label></div>
    <p v-if="error" class="meeting-error" role="alert">{{error}} <ElButton size="small" @click="load">刷新列表</ElButton></p>
    <p v-if="loading" role="status">正在读取日历…</p>
    <p v-else-if="!error&&!rows.length" class="meeting-muted">本月尚无个人忙时</p>
    <div v-for="entry in rows" :key="entry.id" class="meeting-row">
      <div><strong>{{entry.title}}</strong><p class="meeting-muted">{{displayTime(entry.startAt)}} — {{displayTime(entry.endAt)}}</p></div>
      <ElButton :icon="Trash2" :disabled="!!busy" @click="remove(entry)">移除占用</ElButton>
    </div>
  </section>
</template>
