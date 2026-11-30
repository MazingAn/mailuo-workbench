<script setup lang="ts">
import { computed, ref } from 'vue'
import { Gauge, TriangleAlert } from 'lucide-vue-next'
import { ElButton } from 'element-plus'
import { RouterLink } from 'vue-router'
import { useMeetingBudget } from '../../application/meeting-budget'
import AdminDialog from '../primitives/AdminDialog.vue'
import MeetingBudgetSummary from './MeetingBudgetSummary.vue'
const opened=ref(false)
const {budget,error,refresh}=useMeetingBudget()
const state=computed(()=>error.value?'UNAVAILABLE':budget.value?.status)
const label=computed(()=>{
  if(state.value==='WARNING')return '会议额度预警'
  if(state.value==='EXHAUSTED')return '会议额度已用尽'
  if(state.value==='UNAVAILABLE')return '会议额度待核对'
  return '会议额度'
})
function open(){opened.value=true;void refresh()}
</script>
<template>
  <button type="button" class="budget-trigger" :data-state="state" aria-label="会议额度" aria-haspopup="dialog" :title="label" @click="open">
    <component :is="state==='WARNING'||state==='EXHAUSTED'?TriangleAlert:Gauge" :size="15" aria-hidden="true"/><span aria-live="polite">{{label}}</span>
  </button>
  <AdminDialog v-model="opened" title="会议额度" width="min(440px, calc(100vw - 24px))" destroy-on-close>
    <p v-if="error" role="alert">{{error}} <ElButton link @click="refresh">重新读取</ElButton></p>
    <MeetingBudgetSummary v-if="budget" :budget="budget"/>
    <p v-else-if="!error" role="status">正在读取用量…</p>
    <template #footer><RouterLink v-if="budget?.canManage" class="settings-link" :to="{name:'meeting-budget-settings'}" @click="opened=false">管理会议额度</RouterLink>
      <ElButton @click="opened=false">关闭</ElButton></template>
  </AdminDialog>
</template>
<style scoped>
.budget-trigger{display:inline-flex;align-items:center;justify-content:center;gap:5px;white-space:nowrap;color:#52617a;background:transparent;border:1px solid #dce2ec;border-radius:6px;padding:5px 9px;font:inherit;font-size:12px;line-height:18px;cursor:pointer}
.budget-trigger:hover{border-color:#8298de;color:#294694}.budget-trigger[data-state="WARNING"]{color:#84530b;border-color:#e2c37d;background:#fff6df}
.budget-trigger[data-state="EXHAUSTED"]{color:#912e26;border-color:#ecc1bc;background:#fff3f1}.settings-link{margin-right:12px;color:#3453bb}
</style>
