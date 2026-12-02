<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElButton, ElOption, ElSelect } from 'element-plus'
import { Plus, Trash2, CalendarRange, Sparkles, Info } from 'lucide-vue-next'
import type { Material, Meeting, MeetingPlan, Participant } from '../../api/meetings'
import { errorMessage } from '../../api/workstation'
import { dateInput, displayTime, materialUrl, meetings } from '../../application/meetings'
import { viewer } from '../../application/session'

const emit = defineEmits<{created:[meeting:Meeting];cancel:[]}>()
const location=ref(''), topic=ref(''), participantIds=ref<string[]>([]), duration=ref(30)
const materials=ref<Material[]>([]), people=ref<Participant[]>([]), names=new Map<string,string>()
const plan=ref<MeetingPlan>(), selected=ref(0), agenda=ref('')
const busy=ref(''), error=ref(''), lookupError=ref(''), requestId=ref(crypto.randomUUID())
const initial=new Date(); initial.setMinutes(Math.ceil((initial.getMinutes()+1)/15)*15,0,0)
const from=ref(dateInput(initial)), to=ref(dateInput(new Date(initial.getTime()+3*86400000)))
let sequence=0
const choices=computed(()=>[...new Map([...participantIds.value.map(id=>({id,name:names.get(id)??id})),...people.value].map(p=>[p.id,p])).values()])
async function lookup(query='') {
  const ticket=++sequence
  try {
    const found=await meetings.participants(query)
    if(ticket!==sequence)return
    people.value=found.filter(p=>p.id!==viewer.value?.employeeId)
    found.forEach(p=>names.set(p.id,p.name)); lookupError.value=''
  } catch(failure) { if(ticket===sequence)lookupError.value=errorMessage(failure) }
}
onMounted(()=>void lookup())
watch([topic, participantIds, duration, from, to, materials],()=>{plan.value=undefined;error.value=''}, {deep:true})
watch([plan, selected, agenda, location],()=>{requestId.value=crypto.randomUUID()})
async function recommend() {
  if(busy.value)return
  error.value=''
  const start=new Date(from.value), end=new Date(to.value)
  if(!topic.value.trim()||!Number.isFinite(+start)||!Number.isFinite(+end)||+end-+start<duration.value*60000){
    error.value='请填写主题，并选择能容纳会议时长的时间范围。';return
  }
  if(materials.value.some(m=>!m.title.trim()||!materialUrl(m.url))){error.value='请填写资料名称和有效的 HTTP 或 HTTPS 链接。';return}
  busy.value='plan'; plan.value=undefined
  try {
    const result=await meetings.plan({topic:topic.value.trim(),participantIds:participantIds.value,from:start.toISOString(),to:end.toISOString(),durationMinutes:duration.value,materials:materials.value})
    selected.value=0;agenda.value=result.agenda.join('\n');plan.value=result
    if(!result.slots.length)error.value='此时段没有可用时间，请调整参会人或扩大时间范围。'
  } catch(failure){error.value=errorMessage(failure)} finally{busy.value=''}
}
async function create() {
  const slot=plan.value?.slots[selected.value], items=agenda.value.split('\n').map(v=>v.trim()).filter(Boolean)
  if(!slot||busy.value)return
  if(!items.length){error.value='请至少填写一项会议议程。';return}
  busy.value='create';error.value=''
  try{
    emit('created',await meetings.create({requestId:requestId.value,topic:topic.value.trim(),participantIds:participantIds.value,
      location:location.value.trim() || undefined,startAt:slot.startAt,endAt:slot.endAt,agenda:items,materials:materials.value}))
  }catch(failure){error.value=errorMessage(failure)}finally{busy.value=''}
}
</script>
<template>
  <section class="meeting-plan-grid" aria-labelledby="planner-title">
    <div class="meeting-card"><header class="meeting-panel-head"><h2 id="planner-title"><CalendarRange/> 会议安排</h2><ElButton :disabled="!!busy" @click="emit('cancel')">取消</ElButton></header>
    <fieldset class="meeting-fields" :disabled="!!busy">
      <label>会议主题<input v-model="topic" maxlength="180" placeholder="填写本次要讨论的事项"></label>
      <label>参会人<ElSelect v-model="participantIds" :disabled="!!busy" multiple filterable remote :remote-method="lookup" placeholder="搜索参会人（主持人自动加入）" @visible-change="$event && lookup()">
        <ElOption v-for="person in choices" :key="person.id" :label="person.name" :value="person.id"/>
      </ElSelect></label>
      <p v-if="lookupError" class="meeting-error" role="alert">{{lookupError}} <button type="button" @click="lookup()">重新加载人员</button></p>
      <details class="meeting-plan-options"><summary>排期范围 · {{from.slice(5,10)}} 至 {{to.slice(5,10)}}，{{duration}} 分钟</summary>
      <div class="meeting-fields-inline"><label>最早开始<input type="datetime-local" v-model="from"></label><label>最晚结束<input type="datetime-local" v-model="to"></label>
        <label>会议时长<select v-model="duration"><option v-for="n in [15,30,45,60,90,120]" :key="n" :value="n">{{n}} 分钟</option></select></label></div>
      </details>
      <details class="meeting-plan-options"><summary>地点与会议资料{{materials.length ? "（"+materials.length+"）" : ""}}</summary>
      <label>地点或入会方式<input v-model="location" maxlength="400" placeholder="会议室或线上入会方式（可选）"></label>
      <div class="meeting-row"><h3>会议资料</h3><ElButton @click="materials.push({title:'',url:''})" :icon="Plus" :disabled="!!busy">添加链接</ElButton></div>
      <div class="meeting-material" v-for="(material,index) in materials" :key="index">
        <input v-model="material.title" aria-label="资料名称" placeholder="资料名称"><input v-model="material.url" type="url" aria-label="文档链接" placeholder="https://">
        <ElButton :icon="Trash2" :disabled="!!busy" aria-label="移除资料" @click="materials.splice(index,1)"/>
      </div>
      </details>
      <div><ElButton :type="plan?'default':'primary'" :loading="busy==='plan'" :disabled="!!busy" @click="recommend">推荐时间与议程</ElButton></div>
    </fieldset></div><aside v-if="plan || error" class="meeting-card meeting-suggestions"><header class="meeting-panel-head"><h2><Sparkles/> AI 排期建议</h2></header>

      <fieldset class="meeting-fields" :disabled="!!busy"><template v-if="plan">
        <h3>推荐时段</h3>
        <label v-for="(slot,i) in plan.slots" :key="slot.startAt" class="meeting-slot">
          <input type="radio" name="slot" :value="i" v-model="selected">
          <span><strong>{{displayTime(slot.startAt)}} — {{displayTime(slot.endAt)}}</strong><small>{{slot.reason}}</small></span>
        </label>
        <p v-if="plan.calendarSource || plan.taskSource" class="meeting-muted">{{plan.calendarSource}} {{plan.taskSource}}</p>
        <p v-if="plan.agendaNotice" class="meeting-banner" role="status"><Info/>{{plan.agendaNotice}}</p>
        <label>会议议程（每行一项）<textarea v-model="agenda" rows="4"/></label>
      </template>
    </fieldset>
    <p v-if="error" class="meeting-error" role="alert">{{error}}</p>
    <ElButton v-if="plan?.slots.length" type="primary" :loading="busy==='create'" :disabled="!!busy" @click="create">确认排期并创建会议</ElButton>
    </aside>
  </section>
</template>
