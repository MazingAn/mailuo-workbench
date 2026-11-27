<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTable, ElTableColumn, ElTag, ElMessage } from 'element-plus'
import type { KnowledgeSpace, ProjectMaterial } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { errorMessage } from '../../api/workstation'
import AdminDrawer from '../primitives/AdminDrawer.vue'
const props=defineProps<{projectId:string;space:KnowledgeSpace;canManage:boolean}>()
const rows=shallowRef<ProjectMaterial[]>([]),chosen=shallowRef<File>(),selected=shallowRef<ProjectMaterial>(),open=ref(false),busy=ref(false),loading=ref(false),error=ref('')
const title=ref(''),section=ref(props.space.sections[0]?.code||''),summary=ref(''),tags=ref(''),picker=ref<HTMLInputElement>()
async function load(){loading.value=true;error.value='';try{rows.value=await projectActions.materials(props.projectId)}catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}}
onMounted(load)
function selectFile(event:Event){chosen.value=(event.target as HTMLInputElement).files?.[0];if(chosen.value&&!title.value)title.value=chosen.value.name.replace(/\.[^.]+$/,'')}
async function upload(){if(!chosen.value||busy.value)return;busy.value=true;error.value='';try{await projectActions.uploadMaterial(props.projectId,chosen.value,{title:title.value,section:section.value,summary:summary.value||null,tags:tags.value.split(/[,，]/).map(t=>t.trim()).filter(Boolean)});chosen.value=undefined;title.value='';summary.value='';tags.value='';if(picker.value)picker.value.value='';await load();ElMessage.success('项目资料已保存，原件完整保留')}catch(failure){error.value=errorMessage(failure)}finally{busy.value=false}}
async function download(row:ProjectMaterial){busy.value=true;error.value='';try{const bytes=await projectActions.downloadMaterial(props.projectId,row.id);const url=URL.createObjectURL(new Blob([bytes],{type:'application/octet-stream'}));const link=document.createElement('a');link.href=url;link.download=row.filename;link.click();setTimeout(()=>URL.revokeObjectURL(url),30000)}catch(failure){error.value=errorMessage(failure)}finally{busy.value=false}}
</script>
<template>
  <section class="project-materials" aria-label="项目资料上传与查看">
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <div v-if="canManage" class="material-upload">
      <h3>补充项目资料</h3><p>新项目或过往项目都可上传。每次上传独立保留原件，文件与合同原件不相互覆盖。扫描件、图片和表格请补充人工摘要。</p>
      <label>选择文件<input ref="picker" type="file" accept=".pdf,.docx,.txt,.md,.csv,.json,.log,.xlsx,.png,.jpg,.jpeg" aria-label="选择项目资料文件" :disabled="busy" @change="selectFile" /></label>
      <div class="material-fields"><label>资料标题<ElInput v-model="title" aria-label="项目资料标题" :disabled="busy" /></label><label>知识分区<ElSelect v-model="section" aria-label="资料知识分区" :disabled="busy"><ElOption v-for="part in space.sections" :key="part.code" :value="part.code" :label="part.name" /></ElSelect></label></div>
      <label>人工摘要<ElInput v-model="summary" type="textarea" :rows="3" aria-label="项目资料摘要" :disabled="busy" placeholder="这份资料说明什么，哪些内容需要重点核对" /></label>
      <label>标签<ElInput v-model="tags" aria-label="项目资料标签" :disabled="busy" placeholder="用逗号分隔，例如验收、交付、历史问题" /></label>
      <ElButton type="primary" :disabled="!chosen||!title.trim()||!section" :loading="busy" @click="upload">上传到项目</ElButton>
    </div>
    <div class="admin-section-toolbar"><h3>已存资料</h3><ElButton :loading="loading" :disabled="busy" @click="load">刷新资料</ElButton></div>
    <ElTable class="admin-table" :data="rows" row-key="id" empty-text="尚无项目资料">
      <ElTableColumn label="资料" min-width="230"><template #default="{row}"><strong>{{row.title}}</strong><small class="material-meta">{{row.filename}} · {{new Date(row.uploadedAt).toLocaleDateString('zh-CN')}}</small></template></ElTableColumn>
      <ElTableColumn label="分区与标签" min-width="180"><template #default="{row}">{{space.sections.find(s=>s.code===row.section)?.name||row.section}}<div><ElTag v-for="tag in row.tags" :key="tag" effect="plain" size="small">{{tag}}</ElTag></div></template></ElTableColumn>
      <ElTableColumn label="操作" width="190"><template #default="{row}"><ElButton link @click="selected=row as ProjectMaterial;open=true">查看摘要</ElButton><ElButton link :disabled="busy" @click="download(row as ProjectMaterial)">下载原件</ElButton></template></ElTableColumn>
    </ElTable>
    <AdminDrawer v-model="open" title="项目资料" size="min(680px,95vw)" modal-class="admin-theme"><template v-if="selected"><h2>{{selected.title}}</h2><p class="material-meta">{{selected.filename}} · 资料版本 {{selected.version}}</p><h3>人工摘要</h3><p class="material-text">{{selected.summary||'未填写'}}</p><ElAlert v-if="selected.extractionNote" :title="selected.extractionNote" type="info" :closable="false" /><h3>正文节选</h3><p class="material-text">{{selected.excerpt||'未提取正文，可下载原件核对'}}</p></template></AdminDrawer>
  </section>
</template>
<style scoped>
.project-materials{display:grid;gap:16px}.material-upload{display:grid;gap:14px;padding:20px;border:1px solid var(--line);border-radius:10px}.material-upload p,.material-meta{color:var(--muted);font-size:12px}.material-upload label{display:grid;gap:6px;font-size:13px}.material-fields{display:grid;grid-template-columns:1fr 1fr;gap:16px}.material-upload>.el-button{justify-self:start}.material-meta{display:block;margin-top:4px}.material-text{white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.7}.material-upload :deep(input[type=file]){padding:8px}@media(max-width:850px){.material-fields{grid-template-columns:1fr}}
</style>
