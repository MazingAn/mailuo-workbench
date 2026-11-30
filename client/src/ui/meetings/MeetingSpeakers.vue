<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { UsersRound } from 'lucide-vue-next'
import { ElButton } from 'element-plus'
import type { Meeting, SpeakerGroup } from '../../api/meetings'

const props=defineProps<{meeting:Meeting;disabled:boolean}>()
const emit=defineEmits<{bind:[group:SpeakerGroup,participantId:string|null]}>()
const choices=ref<Record<string,string>>({})
const groups=computed(()=>props.meeting.speakerGroups??[])
const pending=computed(()=>groups.value.filter(group=>!group.participantId).length)
const editable=computed(()=>props.meeting.canBindSpeakers && ['IN_PROGRESS','DRAFT','SCHEDULED'].includes(props.meeting.status))
const examples=computed(()=>{
  const entries=new Map<string,{quote:string;count:number}>()
  for(const part of props.meeting.segments){
    if(!part.speakerGroupId)continue
    const seen=entries.get(part.speakerGroupId)
    if(seen)seen.count++
    else entries.set(part.speakerGroupId,{quote:part.text,count:1})
  }
  return entries
})
watch(()=>groups.value.map(g=>g.id+':'+g.revision).join('|'),(_,previous)=>{
  // Preserve unsaved selections for other voices when one identity is confirmed.
  const old=new Set(previous?.split('|')??[])
  for(const group of groups.value)if(!old.has(group.id+':'+group.revision))choices.value[group.id]=group.participantId??''
},{immediate:true})
</script>
<template>
  <section v-if="groups.length" class="meeting-card meeting-speakers" aria-labelledby="meeting-speakers-title">
    <div class="meeting-panel-head"><h2 id="meeting-speakers-title"><UsersRound/>发言人</h2><small>{{pending ? pending+' 组待确认' : '姓名已核对'}}</small></div>
    <p v-if="editable && pending" class="meeting-muted">根据发言核对姓名。确认一次即可应用到这一组的全部发言。</p>
    <div v-for="group in groups" :key="group.id" class="speaker-group">
      <div class="speaker-sample"><strong>{{group.label}}</strong><small>{{examples.get(group.id)?.count ?? 0}} 段</small>
        <p :title="examples.get(group.id)?.quote">{{examples.get(group.id)?.quote}}</p></div>
      <div v-if="editable" class="speaker-binding">
        <select v-model="choices[group.id]" :aria-label="group.label+'对应的参会人'" :disabled="disabled">
          <option value="">姓名待确认</option>
          <option v-for="p in meeting.participants" :key="p.id" :value="p.id">{{p.name}}{{meeting.participants?.some(other=>other.id!==p.id && other.name===p.name)?' · '+p.id:''}}</option>
        </select>
        <ElButton :disabled="disabled || choices[group.id]===(group.participantId??'')" :aria-label="'保存'+group.label+'的姓名'" @click="emit('bind',group,choices[group.id]||null)">确认</ElButton>
      </div>
      <span v-else>{{meeting.participants?.find(p=>p.id===group.participantId)?.name ?? '姓名待确认'}}</span>
    </div>
  </section>
</template>
<style scoped>
.meeting-speakers .speaker-group{padding:9px 0;display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap;border-bottom:1px solid var(--meeting-border)}
.speaker-group:last-child{border-bottom:0}.speaker-sample{min-width:0;flex:1 1 155px}
.speaker-sample small{margin-left:8px;color:#596980}.speaker-sample p{font-size:13px;color:#526079;margin:4px 0;display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;overflow-wrap:anywhere}
.speaker-binding{display:flex;align-items:center;gap:6px}.speaker-binding select{max-width:14em;min-height:30px;min-width:6em}
</style>
