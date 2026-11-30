<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { Link2, X } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import AdminDialog from '../ui/primitives/AdminDialog.vue'
import type { ResourceLabel, ResourceRef, ResourceSearch } from '../api/resources'
import { resourceActions, resourceKey, resourceKindLabels } from '../application/resources'
import { errorMessage } from '../api/workstation'
const references=defineModel<ResourceRef[]>({required:true})
const props=defineProps<{disabled?:boolean}>()
const open=ref(false),query=ref(''),kind=ref(''),loading=ref(false),error=ref(''),result=shallowRef<ResourceSearch>(),labels=shallowRef<ResourceLabel[]>([])
let sequence=0,labelSequence=0
const selected=computed(()=>references.value.map(reference=>({reference,label:labels.value.find(label=>resourceKey(label.reference)===resourceKey(reference))})))
async function search(){if(!open.value)return;const request=++sequence;loading.value=true;error.value='';try{const page=await resourceActions.search(query.value,kind.value);if(request===sequence)result.value=page}catch(failure){if(request===sequence)error.value=errorMessage(failure)}finally{if(request===sequence)loading.value=false}}
watch([query,kind],(_,__,cleanup)=>{sequence++;const timer=setTimeout(()=>{void search()},250);cleanup(()=>clearTimeout(timer))})
watch(open,value=>{if(value)void search();else sequence++})
watch(references,async values=>{const request=++labelSequence;if(!values.length){labels.value=[];return}try{const current=await resourceActions.labels(values);if(request===labelSequence)labels.value=current}catch(failure){if(request===labelSequence)error.value=errorMessage(failure)}},{deep:true,immediate:true})
function select(label:ResourceLabel){if(props.disabled||references.value.length>=8||references.value.some(r=>resourceKey(r)===resourceKey(label.reference)))return;labels.value=[...labels.value,label];references.value=[...references.value,label.reference];open.value=false}
function remove(reference:ResourceRef){references.value=references.value.filter(item=>resourceKey(item)!==resourceKey(reference))}
</script>
<template>
  <div class="resource-picker">
    <ElButton class="composer-tool" text :icon="Link2" aria-label="引用资源" title="搜索并引用项目、合同、资料、客户、待办与流程" :disabled="disabled" @click="open=true"><span class="tool-label">引用</span></ElButton>
    <span v-for="item in selected" :key="resourceKey(item.reference)" class="resource-chip" :title="item.label?.title||'引用当前不可访问'"><small>{{resourceKindLabels[item.reference.kind]||item.reference.kind}}</small>{{item.label?.title||'待核对引用'}}<ElButton text circle :icon="X" :aria-label="'移除引用：'+(item.label?.title||resourceKindLabels[item.reference.kind])" :disabled="disabled" @click="remove(item.reference)" /></span>
    <AdminDialog v-model="open" title="引用资源" width="min(800px,95vw)" modal-class="admin-theme" append-to-body>
      <p class="resource-hint">可按名称、编号或标签查找。发送时会取回所选资料的最新摘要。</p>
      <div class="resource-search"><ElInput v-model="query" clearable aria-label="综合搜索资源" placeholder="搜索名称、编号或标签" /><ElSelect v-model="kind" clearable aria-label="引用资源类型" placeholder="全部资源"><ElOption v-for="value in result?.kinds||[]" :key="value" :value="value" :label="resourceKindLabels[value]||value" /></ElSelect></div>
      <ElAlert v-if="error" type="error" :title="error" :closable="false" />
      <ElTable :data="result?.items||[]" class="admin-table" :row-key="(row:ResourceLabel)=>resourceKey(row.reference)" empty-text="没有可访问的匹配资源" max-height="380">
        <ElTableColumn label="资源" min-width="260"><template #default="{row}"><strong>{{row.title}}</strong><small class="resource-detail">{{resourceKindLabels[row.reference.kind]||row.reference.kind}} · {{row.detail}}</small></template></ElTableColumn>
        <ElTableColumn label="标签" min-width="170"><template #default="{row}"><ElTag v-for="tag in row.tags" :key="tag" effect="plain" size="small">{{tag}}</ElTag></template></ElTableColumn>
        <ElTableColumn label="操作" width="100"><template #default="{row}"><ElButton link type="primary" :disabled="references.length>=8||references.some(item=>resourceKey(item)===resourceKey(row.reference))" @click="select(row as ResourceLabel)">{{references.some(item=>resourceKey(item)===resourceKey(row.reference))?'已引用':'引用'}}</ElButton></template></ElTableColumn>
      </ElTable><p v-if="loading" role="status">正在搜索资源标签…</p><p v-if="result?.hasMore" class="resource-hint">匹配项较多，请缩小搜索词或选择资源类型。</p>
    </AdminDialog>
  </div>
</template>
<style scoped>.resource-picker{display:contents}.resource-chip{display:inline-flex;align-items:center;gap:5px;max-width:230px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding-left:7px;border:1px solid var(--line);border-radius:6px;font-size:12px}.resource-chip small{color:var(--muted)}.resource-search{display:grid;grid-template-columns:minmax(0,1fr) 150px;gap:12px;margin:14px 0}.resource-detail{display:block;color:var(--muted);font-size:12px}.resource-hint{font-size:12px;color:var(--muted);line-height:1.7}</style>
