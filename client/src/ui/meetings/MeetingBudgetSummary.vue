<script setup lang="ts">
import { computed } from 'vue'
import type { MeetingBudget, MeetingOperation } from '../../api/meetings'
const props=defineProps<{budget:MeetingBudget}>()
const operations:{key:MeetingOperation;label:string}[]=[
  {key:'AGENDA',label:'排期议程'},{key:'INSIGHTS',label:'实时分析'},{key:'MINUTES',label:'会议纪要'}
]
const format=(value:number)=>value.toLocaleString('zh-CN')
const used=computed(()=>props.budget.inputTokens+props.budget.outputTokens)
const occupied=computed(()=>used.value+props.budget.heldTokens)
const percent=computed(()=>props.budget.dailyLimit===0 ? 0 : Math.min(100,occupied.value/props.budget.dailyLimit*100))
const audioTime=computed(()=>{
  const seconds=Math.round(props.budget.localAsrAudioMs/1000)
  return seconds<60 ? seconds+' 秒' : Math.floor(seconds/60)+' 分 '+seconds%60+' 秒'
})
</script>
<template>
  <div class="meeting-usage" :data-state="budget.status">
    <div class="usage-heading"><div><span>公司会议今日可用</span><p><strong>{{format(budget.remainingTokens)}}</strong> Token</p></div>
      <small>{{budget.day}} · 上海时间</small></div>
    <div class="usage-meter" aria-hidden="true"><i :style="{width:percent+'%'}" /></div>
    <p class="usage-caption">日上限 {{format(budget.dailyLimit)}} · 已用 {{format(used)}} · 在途及待核实 {{format(budget.heldTokens)}}</p>
    <p v-if="budget.status==='WARNING'" role="status" class="quota-alert">已达到 {{budget.warningPercent}}% 预警线。请联系模型管理员在会前核对余量。</p>
    <p v-if="budget.status==='EXHAUSTED'" role="status" class="quota-alert">当前可用额度为零。录音和发言保存可继续，额度恢复后可重试分析和纪要。</p>
    <table><caption>会议模型用量</caption><thead><tr><th>用途</th><th>调用次数</th><th>输入 Token</th><th>输出 Token</th></tr></thead>
      <tbody><tr v-for="operation in operations" :key="operation.key"><th>{{operation.label}}</th>
        <td>{{format(budget.byOperation[operation.key]?.calls??0)}}</td><td>{{format(budget.byOperation[operation.key]?.inputTokens??0)}}</td><td>{{format(budget.byOperation[operation.key]?.outputTokens??0)}}</td></tr></tbody>
    </table>
    <p class="local-speech"><strong>本地语音转写</strong><span>{{format(budget.localAsrChunks)}} 个录音块 · {{audioTime}} · 0 Token</span></p>
  </div>
</template>
<style scoped>
.meeting-usage{--usage-accent:#435fc9;color:#26334b;min-width:0;font-size:14px;line-height:1.5}
.meeting-usage[data-state="WARNING"]{--usage-accent:#96601b}.meeting-usage[data-state="EXHAUSTED"]{--usage-accent:#ad3731}
.usage-heading,.local-speech{display:flex;justify-content:space-between;align-items:center;gap:6px 16px;flex-wrap:wrap}
.usage-heading small,.usage-caption,.local-speech span{color:#56647b;font-size:12px}
.usage-heading p{margin:2px 0 0;font-size:12px}.usage-heading strong{font:650 clamp(23px,3vw,31px)/1.3 system-ui;font-variant-numeric:tabular-nums;color:#182744}
.usage-meter{height:5px;background:#e9edf3;border-radius:5px;margin:14px 0 6px;overflow:hidden}.usage-meter i{height:100%;display:block;background:var(--usage-accent)}
.usage-caption{margin:0}.quota-alert{padding:8px 10px;border-inline-start:3px solid var(--usage-accent);color:#74461b;background:#fff8ec}
.meeting-usage table{width:100%;border-collapse:collapse;margin:20px 0 10px;font-size:13px;font-variant-numeric:tabular-nums}
.meeting-usage caption{text-align:left;font-weight:650;margin-bottom:7px}.meeting-usage th,.meeting-usage td{padding:7px 3px;border-bottom:1px solid #e4e8f0;text-align:right}
.meeting-usage tbody th{font-weight:500}.meeting-usage th:first-child{text-align:left}.meeting-usage thead th{color:#5d6879;font-size:12px;font-weight:500}
.local-speech{margin:12px 0 0}.local-speech strong{font-size:13px;font-weight:600}
</style>
