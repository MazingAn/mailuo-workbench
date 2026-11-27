<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTag, ElMessage } from 'element-plus'
import type { ProjectReview,ProjectMaterial } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import { confirmAction } from '../primitives/confirm-action'
const props=defineProps<{projectId:string;canManage:boolean}>()
const form=ref<ProjectReview>(),documents=shallowRef<ProjectMaterial[]>([]),loading=ref(false),saving=ref(false),dirty=ref(false),error=ref('')
const fields=[['expected','原定目标与交付'],['actual','实际结果与差异'],['causes','问题与成因'],['lessons','可复用经验'],['actions','后续改进行动']] as const
async function load(){loading.value=true;error.value='';try{form.value=await projectActions.review(props.projectId);documents.value=await projectActions.materials(props.projectId);dirty.value=false}catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}}
onMounted(load)
async function save(published:boolean){if(!form.value||saving.value)return;saving.value=true;error.value='';try{const {version,expected,actual,causes,lessons,actions,documentIds}=form.value;form.value=await projectActions.saveReview(props.projectId,{version,expected,actual,causes,lessons,actions,documentIds,published});dirty.value=false;ElMessage.success(published?'项目复盘已确认发布':'复盘内容已保存')}catch(failure){error.value=errorMessage(failure)}finally{saving.value=false}}
async function leave(){if(!viewer.value||!dirty.value)return true;if(saving.value)return false;try{await confirmAction('复盘修改尚未保存，是否离开？','离开项目复盘',{confirmButtonText:'离开',cancelButtonText:'继续编辑'});return true}catch{return false}}
onBeforeRouteLeave(leave);onBeforeRouteUpdate(leave)
</script>
<template><section class="project-retrospective" aria-label="项目复盘">
  <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon /><p v-if="loading" role="status">正在读取复盘…</p>
  <template v-if="form"><div class="admin-section-toolbar"><h3>项目复盘</h3><ElTag effect="plain">{{form.published?'已确认发布':'整理中'}}</ElTag></div><p class="retrospective-note">结合原定目标、实际交付与资料证据整理。发布表示经办人已核对，不会自动修改项目或合同状态。</p>
    <label v-for="[code,label] in fields" :key="code">{{label}}<ElInput v-model="form[code]" type="textarea" :rows="3" :aria-label="label" :disabled="!canManage||saving" @input="dirty=true" /></label>
    <label>引用项目资料<ElSelect v-model="form.documentIds" multiple filterable aria-label="复盘引用资料" :disabled="!canManage||saving" @change="dirty=true"><ElOption v-for="doc in documents" :key="doc.id" :value="doc.id" :label="doc.title" /></ElSelect></label>
    <div v-if="canManage" class="admin-toolbar-actions"><ElButton :disabled="saving" @click="load">重新读取</ElButton><ElButton :loading="saving" @click="save(false)">保存复盘</ElButton><ElButton type="primary" :loading="saving" @click="save(true)">核对并发布复盘</ElButton></div>
  </template>
</section></template>
<style scoped>.project-retrospective{display:grid;gap:16px;max-width:950px}.project-retrospective label{display:grid;gap:7px;font-size:13px}.retrospective-note{color:var(--muted);font-size:13px}</style>
