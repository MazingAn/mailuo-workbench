<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { ElButton } from 'element-plus'
import { CalendarRange, ChevronRight, Plus, RefreshCw, Sparkles, ListChecks, ArrowRight, AudioLines, Clock3, CheckCircle2, FileText, Search } from 'lucide-vue-next'
import { viewer } from '../../application/session'
import { personalMeetingReview } from '../../application/meeting-personal-review'
import type { Meeting } from '../../api/meetings'
import { errorMessage } from '../../api/workstation'
import { displayTime, meetingStatus, meetings } from '../../application/meetings'
import MeetingBudgetIndicator from './MeetingBudgetIndicator.vue'
import MeetingPlanner from './MeetingPlanner.vue'
import PersonalCalendar from './PersonalCalendar.vue'
import './meetings.css'
const router=useRouter(), rows=ref<Meeting[]>([]), loading=ref(false), error=ref(''), planning=ref(false), filter=ref('')
const showCalendar=ref(false), hasMore=ref(false)
const tabs=[['','全部'],['PERSONAL','与我有关'],['SCHEDULED','待开始'],['IN_PROGRESS','进行中'],['DRAFT','待确认'],['CONFIRMED','已派发']]
const tab=ref('')
const personal = computed(() => new Map(rows.value.map(m => [m.id, personalMeetingReview(m,viewer.value?.employeeId)])))
const shown = computed(() => rows.value.filter(m => {
  if (!m.topic.includes(filter.value.trim())) return false
  if (tab.value === 'PERSONAL') {
    const review = personal.value.get(m.id)
    return !!review && (review.mine.length > 0 || review.mentions.length > 0)
  }
  return !tab.value || m.status === tab.value || (tab.value === 'DRAFT' && m.status === 'CONFIRMING')
}))
const focus=computed(()=>rows.value.find(m=>m.status==='DRAFT') ?? rows.value.find(m=>m.status==='IN_PROGRESS'))
const todayKey=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'})
const today=computed(()=>rows.value.filter(m=>todayKey.format(new Date(m.startAt))===todayKey.format(new Date())).sort((a,b)=>Date.parse(a.startAt)-Date.parse(b.startAt)))
async function load(more=false) {
  loading.value=true;error.value=''
  try{
    const page=await meetings.list(more?rows.value.length:0)
    rows.value=more?[...new Map([...rows.value,...page].map(m=>[m.id,m])).values()]:page
    hasMore.value=page.length===30
  }catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}
}
const dateHeading=new Intl.DateTimeFormat('zh-CN',{month:'long',day:'numeric',weekday:'long',timeZone:'Asia/Shanghai'})
const clock=new Intl.DateTimeFormat('zh-CN',{hour:'2-digit',minute:'2-digit',hour12:false,timeZone:'Asia/Shanghai'})
function tile(status:Meeting['status']){return status==='CONFIRMED'?CheckCircle2:status==='DRAFT'||status==='CONFIRMING'?FileText:CalendarRange}
function hostName(meeting:Meeting){return meeting.participants?.find(p=>p.id===meeting.hostId)?.name}
onMounted(load)
</script>
<template>
  <section class="meeting-page meeting-overview admin-theme">
    <header class="meeting-row meeting-title"><div><h1>{{planning?'预约会议':showCalendar?'个人日历':'智能会议'}}</h1><p>{{planning?'检查参会人的日历与待办，再选定时间和议程。':showCalendar?'管理个人忙时，排期时自动避开。':'从预约、现场记录到纪要和待办'}}</p></div>
      <div v-if="!planning" class="meeting-controls"><MeetingBudgetIndicator/><ElButton :icon="CalendarRange" @click="showCalendar=!showCalendar">{{showCalendar?'返回会议列表':'我的日历占用'}}</ElButton>
        <ElButton type="primary" :icon="Plus" @click="planning=true;showCalendar=false">安排会议</ElButton></div></header>
    <MeetingPlanner v-if="planning" @cancel="planning=false" @created="router.push({name:'meeting-detail',params:{id:$event.id}})"/>
    <PersonalCalendar v-else-if="showCalendar"/>
    <template v-else>
      <section v-if="focus" class="meeting-focus">
        <div><span class="meeting-focus-label"><Sparkles/> {{focus.minutes?'AI 纪要待核对':meetingStatus[focus.status]}}</span><h2>{{focus.topic}}</h2>
          <p v-if="focus.minutes">{{focus.minutes.decisions.length}} 项决策 · {{focus.minutes.actions.length}} 项待办建议 · 主持人确认后派发</p>
          <p v-else>{{focus.segments.length}} 段发言 · {{new Set([focus.hostId,...focus.participantIds]).size}} 位参会人</p>
          <RouterLink :to="{name:'meeting-detail',params:{id:focus.id}}"><ArrowRight/> {{focus.minutes?'审阅纪要':'进入会议'}}</RouterLink></div>
        <aside class="meeting-brief"><strong><AudioLines/> 会议记录<small>{{focus.segments.length}} 段</small></strong>
          <div v-if="focus.segments.length" class="meeting-wave" aria-hidden="true"><i v-for="s in focus.segments.slice(-40)" :key="s.id" :style="{height:Math.min(26,4+Math.sqrt(s.text.length)*2)+'px'}"/></div>
          <span><Clock3/> {{displayTime(focus.startAt)}}</span></aside>
      </section>
      <div class="meeting-dashboard">
        <section class="meeting-card meeting-index">
          <header class="meeting-panel-head"><h2>我的会议</h2><div class="meeting-controls"><label class="meeting-search-field"><Search/><input v-model="filter" type="search" placeholder="搜索会议主题" aria-label="搜索会议主题"></label>
            <ElButton :icon="RefreshCw" aria-label="刷新" :loading="loading" @click="load()"/></div></header>
          <div class="meeting-tabs" aria-label="筛选会议"><button v-for="item in tabs" :key="item[0]" :aria-pressed="item[0]===tab" @click="tab=item[0]">{{item[1]}}</button></div>
          <div class="meeting-index-list">
            <p v-if="error" role="alert" class="meeting-error">{{error}}</p>
            <p v-else-if="loading" role="status" class="meeting-empty">正在读取会议…</p>
            <p v-else-if="!shown.length" class="meeting-empty">{{filter?'没有匹配的会议':'暂无会议'}}</p>
            <RouterLink v-for="item in shown" :key="item.id" :to="{name:'meeting-detail',params:{id:item.id}}" class="meeting-list-link">
              <span class="meeting-tile" :data-status="item.status"><component :is="tile(item.status)"/></span><div><strong>{{item.topic}}</strong><small>{{displayTime(item.startAt)}} — {{clock.format(new Date(item.endAt))}}<template v-if="hostName(item)"> · {{hostName(item)}}</template> · {{new Set([item.hostId,...item.participantIds]).size}} 人</small><small v-if="personal.get(item.id)?.mine.length">派给我 {{personal.get(item.id)?.mine.length}} 项待办</small><small v-if="personal.get(item.id)?.mentions.length">原文含我姓名 {{personal.get(item.id)?.mentions.length}} 段</small></div>
              <span class="meeting-status" :data-status="item.status">{{meetingStatus[item.status]}}</span><ChevronRight :size="15"/></RouterLink>
            <ElButton v-if="hasMore" :loading="loading" @click="load(true)">加载更多会议</ElButton>
          </div>
        </section>
        <aside class="meeting-stack"><section class="meeting-card meeting-today"><header class="meeting-panel-head"><h2><CalendarRange/> 今日日程</h2><button class="meeting-link" @click="showCalendar=true">个人日历</button></header>
          <p class="meeting-day">{{dateHeading.format(new Date())}}</p><p v-if="!today.length" class="meeting-card-body meeting-muted">当前列表中没有今天的会议</p>
          <RouterLink v-for="m in today" :key="m.id" :to="{name:'meeting-detail',params:{id:m.id}}" class="meeting-day-entry"><time>{{clock.format(new Date(m.startAt))}}</time><span>{{m.topic}}<small>{{[m.location,Math.round((Date.parse(m.endAt)-Date.parse(m.startAt))/60000)+' 分钟'].filter(Boolean).join(' · ')}}</small></span></RouterLink>
        </section><section class="meeting-card"><header class="meeting-panel-head"><h2><ListChecks/> 会议待办</h2></header><div class="meeting-card-body"><p class="meeting-muted">查看会议派发给你的任务及办理进度。</p><RouterLink class="meeting-link" :to="{name:'my-tasks'}"><ArrowRight/> 打开我的待办</RouterLink></div></section></aside>
      </div>
    </template>
  </section>
</template>
