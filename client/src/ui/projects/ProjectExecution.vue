<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElDatePicker, ElInput, ElOption, ElSelect, ElProgress, ElTag, ElMessage } from 'element-plus'
import type { ExecutionStep, ExecutionView, PersonOption } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { viewer } from '../../application/session'
import { confirmAction } from '../primitives/confirm-action'
import { errorMessage } from '../../api/workstation'
const props=defineProps<{projectId:string;organizationId:string}>()
const view=shallowRef<ExecutionView>(),owners=shallowRef<PersonOption[]>([]),steps=ref<ExecutionStep[]>([]),historical=ref(false),selected=ref(''),loading=ref(false),saving=ref(false),error=ref(''),dirty=ref(false)
const labels={TODO:'待开始',IN_PROGRESS:'进行中',BLOCKED:'受阻',DONE:'已完成',SKIPPED:'已跳过'}
const states:Record<string,string>={NOT_STARTED:'尚未开始',IN_PROGRESS:'执行中',BLOCKED:'存在阻塞',COMPLETED:'执行完成'}
const current=computed(()=>steps.value.find(step=>step.id===selected.value))
function setView(value:ExecutionView){view.value=value;steps.value=structuredClone(value.plan.steps);historical.value=value.plan.historical;selected.value=value.nextStepId||value.plan.steps.at(-1)?.id||'';dirty.value=false}
async function load(){loading.value=true;error.value='';try{const result=await projectActions.execution(props.projectId);setView(result);if(result.canManage)owners.value=await projectActions.owners(props.organizationId)}catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}}
onMounted(load)
async function save(){if(!view.value||saving.value)return;saving.value=true;error.value='';try{setView(await projectActions.saveExecution(props.projectId,{version:view.value.plan.version,historical:historical.value,steps:steps.value}));ElMessage.success('执行进度已保存')}catch(failure){error.value=errorMessage(failure)}finally{saving.value=false}}
async function leave(){if(!viewer.value)return true;if(saving.value)return false;if(!dirty.value)return true;try{await confirmAction('执行进度尚未保存，离开后放弃本次修改。','离开执行引导',{confirmButtonText:'离开',cancelButtonText:'继续编辑'});return true}catch{return false}}
onBeforeRouteLeave(leave);onBeforeRouteUpdate(leave)
function stateChanged(){if(current.value&&current.value.state!=='DONE')current.value.completedOn=null;dirty.value=true}
function add(){steps.value.push({id:'action-'+crypto.randomUUID(),title:'后续行动',guidance:'填写具体结果和完成依据',state:'TODO',ownerId:owners.value[0]?.id||'',plannedOn:null,completedOn:null,evidence:null,note:null});selected.value=steps.value.at(-1)!.id;dirty.value=true}
defineExpose({dirty})
</script>
<template>
  <section class="project-execution" aria-label="项目执行引导">
    <p v-if="loading" role="status">正在读取执行计划…</p><ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <template v-if="view">
      <div class="execution-summary"><strong>{{states[view.state]}}</strong><ElProgress :percentage="view.progress" :stroke-width="8" /><ElCheckbox v-model="historical" :disabled="!view.canManage||saving" @change="dirty=true">补录过往项目</ElCheckbox></div>
      <p class="execution-hint">按模板阶段逐步执行，确认成果与依据后再完成。过往项目可以补录历史事实；执行进度不会自动改变合同履约状态。</p>
      <div class="execution-layout">
        <ol class="execution-steps"><li v-for="(step,index) in steps" :key="step.id"><button type="button" :aria-current="selected===step.id?'step':undefined" @click="selected=step.id"><span>{{index+1}}</span><strong>{{step.title}}</strong><ElTag effect="plain" size="small">{{labels[step.state]}}</ElTag></button></li></ol>
        <div v-if="current" class="execution-editor" @input="dirty=true">
          <h3>{{current.title}}</h3><p>{{current.guidance}}</p>
          <label>阶段名称<ElInput v-model="current.title" aria-label="阶段名称" :disabled="!view.canManage||saving" /></label>
          <label>执行状态<ElSelect v-model="current.state" aria-label="阶段执行状态" :disabled="!view.canManage||saving" @change="stateChanged"><ElOption v-for="(label,state) in labels" :key="state" :label="label" :value="state" /></ElSelect></label>
          <label>负责人<ElSelect v-model="current.ownerId" aria-label="阶段负责人" :disabled="!view.canManage||saving" @change="dirty=true"><ElOption v-for="person in owners" :key="person.id" :label="person.name" :value="person.id" /><ElOption v-if="!owners.some(person=>person.id===current?.ownerId)" :label="current.ownerId" :value="current.ownerId" /></ElSelect></label>
          <label>计划日期<ElDatePicker v-model="current.plannedOn" type="date" value-format="YYYY-MM-DD" aria-label="阶段计划日期" :disabled="!view.canManage||saving" @change="dirty=true" /></label>
          <label v-if="current.state==='DONE'">实际完成日期<ElDatePicker v-model="current.completedOn" type="date" value-format="YYYY-MM-DD" aria-label="阶段实际完成日期" :disabled="!view.canManage||saving" @change="dirty=true" /></label>
          <label>成果与核对依据<ElInput v-model="current.evidence" type="textarea" :rows="3" aria-label="阶段完成依据" :disabled="!view.canManage||saving" placeholder="例如交付物名称、资料编号、核对人或已确认结论" /></label>
          <label>说明／阻塞或跳过原因<ElInput v-model="current.note" type="textarea" :rows="2" aria-label="阶段说明" :disabled="!view.canManage||saving" /></label>
        </div>
      </div>
      <div v-if="view.canManage" class="admin-toolbar-actions"><ElButton :disabled="saving" @click="add">添加后续行动</ElButton><ElButton :disabled="saving" @click="load">重新读取</ElButton><ElButton type="primary" :loading="saving" @click="save">保存执行进度</ElButton></div>
    </template>
  </section>
</template>
<style scoped>
.project-execution{display:grid;gap:16px}.execution-summary{display:flex;align-items:center;gap:20px}.execution-summary .el-progress{flex:1}.execution-hint{color:var(--muted);font-size:13px}.execution-layout{display:grid;grid-template-columns:minmax(180px,30%) minmax(0,1fr);gap:24px}.execution-steps{list-style:none;padding:0;margin:0;display:grid;align-content:start;gap:8px}.execution-steps button{display:flex!important;width:100%;gap:8px;padding:12px!important}.execution-steps strong{flex:1;font-weight:500}.execution-steps button[aria-current=step]{background:var(--mw-hover)}.execution-editor{display:grid;gap:12px}.execution-editor label{display:grid;gap:6px;font-size:13px}.execution-editor :is(.el-select,.el-date-editor){width:100%}@media(max-width:850px){.execution-layout{grid-template-columns:1fr}.execution-steps{grid-template-columns:repeat(2,minmax(0,1fr))}.execution-summary{flex-wrap:wrap}}
</style>
