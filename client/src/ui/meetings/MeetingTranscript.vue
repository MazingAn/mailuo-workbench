<script setup lang="ts">
import {computed,nextTick,ref,watch} from 'vue'
import {AudioLines,Star,Search} from 'lucide-vue-next'
import {meetings} from '../../application/meetings'
import {errorMessage} from '../../api/workstation'
import type {Meeting} from '../../api/meetings'
const props=defineProps<{meeting:Meeting;live:boolean}>()
const emit=defineEmits<{updated:[meeting:Meeting]}>()
const query=ref(''),onlyMarked=ref(false),selected=ref(''),pending=ref(''),error=ref('')
const filterText=computed(()=>query.value.trim().toLocaleLowerCase())
const list=computed(()=>props.meeting.segments.filter(s=>(!onlyMarked.value||s.highlighted)&&(s.text+' '+s.speaker).toLocaleLowerCase().includes(filterText.value)))
const nodes=new Map<string,HTMLElement>()
function bind(id:string,el:unknown){if(el instanceof HTMLElement)nodes.set(id,el);else nodes.delete(id)}
async function reveal(id:string){
  if(!props.meeting.segments.some(s=>s.id===id))return
  query.value='';onlyMarked.value=false;selected.value=id;await nextTick()
  nodes.get(id)?.focus({preventScroll:true});nodes.get(id)?.scrollIntoView({block:'nearest'})
}
async function mark(id:string,marked:boolean){
  pending.value=id;error.value=''
  try{emit('updated',await meetings.highlight(props.meeting.id,id,marked))}
  catch(e){error.value=errorMessage(e)}finally{pending.value=''}
}
function search(keyword:string){onlyMarked.value=false; query.value=keyword; selected.value=''; void nextTick(()=>scroller.value?.scrollIntoView({block:'nearest'}))}
const scroller=ref<HTMLElement>()
watch(()=>props.meeting.segments.length,async(count,previous)=>{
  const area=scroller.value
  if(!props.live || count<=previous || !area || filterText.value || onlyMarked.value || area.scrollHeight-area.scrollTop-area.clientHeight>36)return
  await nextTick();area.scrollTop=area.scrollHeight
})
const palette=['#e8edff','#dcf2ed','#fbe8de','#f1e8fc']
function avatarColor(name:string) {
  const person=props.meeting.participants?.findIndex(p=>p.name===name) ?? -1
  return palette[(person<0?(name.codePointAt(0)??0):person)%palette.length]
}
function matches(text:string){
  const start=filterText.value ? text.toLocaleLowerCase().indexOf(filterText.value) : -1
  return start<0?[text]:[text.slice(0,start),text.slice(start,start+query.value.trim().length),text.slice(start+query.value.trim().length)]
}
defineExpose({reveal,search})
</script>
<template>
  <section class="meeting-card meeting-script">
    <header class="meeting-panel-head"><h2><AudioLines/> {{live?'实时转写':'发言原文'}} <small>{{meeting.segments.length}} 段</small></h2>
      <div class="meeting-controls"><label class="meeting-search-field"><Search/><input v-model="query" type="search" aria-label="搜索发言" placeholder="搜索发言"></label>
        <button class="meeting-icon" :aria-pressed="onlyMarked" title="只看重点" aria-label="只看重点" @click="onlyMarked=!onlyMarked"><Star :size="16"/></button></div>
    </header>
    <p v-if="error" role="alert" class="meeting-error">{{error}}</p>
    <div ref="scroller" class="meeting-transcript-scroll" :aria-label="live?'实时转写发言':'发言原文'" tabindex="0">
      <p v-if="!list.length" class="meeting-empty"><AudioLines/>{{meeting.segments.length?'没有符合条件的发言':'开启转写或添加手记后，发言记录会显示在这里。'}}</p>
      <ol v-else class="meeting-transcript"><li v-for="s in list" :key="s.id" :ref="el=>bind(s.id,el)" tabindex="-1" :class="{target:selected===s.id}">
        <span class="meeting-avatar" :style="{backgroundColor:avatarColor(s.speaker||'现场')}">{{(s.speaker||'现场').slice(0,1)}}</span>
        <div><header><strong>{{s.speaker||'现场发言'}}</strong><time :datetime="s.recordedAt" title="记录时间">{{new Date(s.recordedAt).toLocaleTimeString('zh-CN',{hour12:false})}}</time><small v-if="s.highlighted" class="mark-label">重点</small>
            <button class="meeting-icon" :aria-label="s.highlighted?'取消重点':'标记重点'" :aria-pressed="!!s.highlighted" :disabled="!!pending" @click="mark(s.id,!s.highlighted)"><Star :size="15"/></button></header>
          <p><template v-for="(part,i) in matches(s.text)" :key="i"><mark v-if="i===1">{{part}}</mark><template v-else>{{part}}</template></template></p>
        </div>
      </li></ol>
    </div><slot/>
  </section>
</template>
