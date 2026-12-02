<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElButton } from 'element-plus'
import { Cpu } from '@element-plus/icons-vue'
import { errorMessage } from '../../api/workstation'
import { meetings } from '../../application/meetings'
import { useMeetingBudget } from '../../application/meeting-budget'
import AdminPage from '../primitives/AdminPage.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import SystemSettingsNav from '../SystemSettingsNav.vue'
import MeetingBudgetSummary from './MeetingBudgetSummary.vue'
const {budget,error,refresh}=useMeetingBudget()
const daily=ref<string|number>(''),warning=ref<string|number>(''),baseVersion=ref(-1),saving=ref(false),saveError=ref(''),notice=ref('')
const pending=computed(()=>budget.value && (Number(daily.value)!==budget.value.dailyLimit || Number(warning.value)!==budget.value.warningPercent))
function loadForm(){
  if(!budget.value)return
  daily.value=String(budget.value.dailyLimit);warning.value=String(budget.value.warningPercent);baseVersion.value=budget.value.version
  saveError.value='';notice.value=''
}
watch(budget,(value,old)=>{
  if(!value)return
  if(!old || (old.version!==value.version && Number(daily.value)===old.dailyLimit && Number(warning.value)===old.warningPercent))loadForm()
})
async function save(){
  if(!budget.value?.canManage || saving.value)return
  const dailyLimit=Number(daily.value),warningPercent=Number(warning.value)
  if(String(daily.value).trim()==='' || !Number.isSafeInteger(dailyLimit) || dailyLimit<0 || dailyLimit>1000000000 ||
     !Number.isInteger(warningPercent) || warningPercent<1 || warningPercent>99){saveError.value='请输入有效的每日额度与 1 至 99 之间的预警百分比。';return}
  saving.value=true;saveError.value='';notice.value=''
  try{
    budget.value=await meetings.updateBudget({dailyLimit,warningPercent,version:baseVersion.value})
    loadForm();notice.value='会议额度设置已保存。'
  }catch(failure){saveError.value=errorMessage(failure);await refresh()}
  finally{saving.value=false}
}
</script>
<template>
  <AdminPage aria-label="公司会议额度">
    <AdminPageToolbar title="系统配置" title-id="meeting-budget-title" :icon="Cpu">
      <template #actions><ElButton @click="$router.push({name:'company-model-usage'})">用量与费用</ElButton><ElButton @click="refresh">刷新用量</ElButton></template>
      <template #sections><SystemSettingsNav /></template>
    </AdminPageToolbar>
    <div class="budget-scroll">
      <p v-if="error" role="alert">{{error}} <ElButton link @click="refresh">重新读取</ElButton></p>
      <p v-if="!budget && !error" role="status">正在读取会议额度…</p>
      <div v-if="budget" class="budget-grid">
        <section aria-label="今日会议用量"><MeetingBudgetSummary :budget="budget"/></section>
        <form v-if="budget.canManage" @submit.prevent="save">
          <h2>额度设置</h2><p>排期、实时分析和纪要共用此额度，每日按上海时间零点重新计算。</p>
          <label for="meeting-limit">每日会议额度</label>
          <div class="budget-field"><input id="meeting-limit" v-model="daily" type="number" min="0" max="1000000000" step="1" required :disabled="saving"><span>Token</span></div>
          <small>设为 0 将暂停会议模型调用；录音转写仍可使用。</small>
          <label for="meeting-warning">预警阈值</label>
          <div class="budget-field"><input id="meeting-warning" v-model="warning" type="number" min="1" max="99" step="1" required :disabled="saving"><span>%</span></div>
          <small>已用、在途及待核实额度合计达到此比例时，会议页会显示预警。</small>
          <p v-if="baseVersion!==budget.version" role="status">设置已由其他管理员更新。<ElButton link @click="loadForm">载入最新设置</ElButton></p>
          <p v-if="saveError" class="save-error" role="alert">{{saveError}}</p>
          <div class="budget-actions"><ElButton type="primary" native-type="submit" :disabled="!pending || baseVersion!==budget.version" :loading="saving">保存设置</ElButton><span role="status">{{notice}}</span></div>
        </form>
      </div>
    </div>
  </AdminPage>
</template>
<style scoped>
.budget-scroll{min-height:0;overflow:auto;padding:clamp(12px,2vw,24px)}
.budget-grid{max-width:1100px;display:grid;grid-template-columns:minmax(270px,1.25fr) minmax(250px,1fr);align-items:start;gap:18px}
.budget-grid section,.budget-grid form{min-width:0;border:1px solid #dce2ec;border-radius:8px;padding:clamp(14px,2vw,22px);background:#fff}
.budget-grid h2{font-size:16px;margin:0}.budget-grid form p,.budget-grid small{font-size:13px;color:#53627b;margin:7px 0}.budget-grid form label{display:block;margin:14px 0 4px;font-size:13px;font-weight:600}
.budget-field{display:flex;align-items:center;gap:8px}.budget-field input{width:min(225px,80%);min-width:0;height:34px;border:1px solid #b7c2d3;border-radius:5px;padding-inline:8px;font:inherit;color:inherit}
.budget-field span,.budget-actions span{font-size:12px}.budget-grid form .save-error{color:#a02d27}.budget-actions{margin-top:18px;display:flex;align-items:center;gap:10px}
@media(max-width:950px){.budget-grid{grid-template-columns:minmax(0,1fr)}}
</style>
