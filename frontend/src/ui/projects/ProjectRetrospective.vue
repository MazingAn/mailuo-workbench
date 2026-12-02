<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { ElAlert, ElButton, ElInput, ElMessage, ElOption, ElSelect, ElTag } from 'element-plus'
import { FileText } from 'lucide-vue-next'
import type { ProjectReview, ProjectMaterial } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { confirmAction } from '../primitives/confirm-action'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = defineProps<{projectId:string; canManage:boolean}>()
const saved = shallowRef<ProjectReview>(), draft = ref<ProjectReview>(), documents = shallowRef<ProjectMaterial[]>([])
const editing = ref(false), loading = ref(false), saving = ref(false), dirty = ref(false), error = ref('')
const outdated = ref(false)
const fields = [['expected','原定目标与交付'],['actual','实际结果与差异'],['causes','问题与成因'],['lessons','可复用经验'],['actions','后续改进行动']] as const
const entries = computed(() => fields.filter(([key]) => saved.value?.[key]?.trim()))
const cited = computed(() => documents.value.filter(doc => saved.value?.documentIds.includes(doc.id)))
async function load() {
  loading.value = true
  error.value = ''
  try {
    const [review, materials] = await Promise.all([projectActions.review(props.projectId), projectActions.materials(props.projectId)])
    outdated.value = false
    saved.value = review
    documents.value = materials
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}
onMounted(load)
function edit() {
  if (!props.canManage || !saved.value) return
  if (!dirty.value) draft.value = {...saved.value, documentIds:[...saved.value.documentIds]}
  error.value = ''
  editing.value = true
}
watch(() => props.canManage, allowed => {
  if (!allowed) { editing.value = false; dirty.value = false; draft.value = undefined }
})
async function replaceOutdatedDraft() {
  try {
    await confirmAction('读取最新版本会放弃本次未保存的修改。','更新复盘版本',{confirmButtonText:'读取最新版本',cancelButtonText:'继续编辑'})
  } catch { return }
  await load()
  if (!error.value) { dirty.value = false; edit() }
}
async function save(published:boolean) {
  if (!draft.value || saving.value || !props.canManage) return
  saving.value = true
  error.value = ''
  try {
    const {version,expected,actual,causes,lessons,actions,documentIds} = draft.value
    saved.value = await projectActions.saveReview(props.projectId,{version,expected,actual,causes,lessons,actions,documentIds,published})
    dirty.value = false
    editing.value = false
    ElMessage.success(published ? '项目复盘已确认发布' : '复盘内容已保存')
  } catch (failure) {
    error.value = errorMessage(failure)
    outdated.value = failure instanceof WorkstationError && failure.status === 409
  }
  finally { saving.value = false }
}
async function leave() {
  if (!viewer.value) return true
  if (saving.value) return false
  if (!dirty.value) return true
  try {
    await confirmAction('离开后将放弃本次未保存的复盘修改。','离开项目复盘',{confirmButtonText:'离开',cancelButtonText:'继续编辑'})
    editing.value = false
    dirty.value = false
    return true
  } catch { return false }
}
onBeforeRouteLeave(leave)
onBeforeRouteUpdate(leave)
</script>
<template>
  <section class="project-retrospective" aria-label="项目复盘">
    <header class="review-heading"><h2>项目复盘</h2>
      <ElTag v-if="saved?.version" effect="light" size="small" :type="saved.published ? 'success' : 'info'">{{ saved.published ? '已确认发布' : '整理中' }}</ElTag>
      <ElButton v-if="canManage && saved" type="primary" @click="edit">{{dirty ? '继续编辑' : saved.version ? '编辑复盘' : '开始复盘'}}</ElButton>
    </header>
    <ElAlert v-if="error && !editing" :title="error" type="error" :closable="false" show-icon><ElButton v-if="!saved" link @click="load">重试</ElButton></ElAlert>
    <p v-if="loading" role="status">正在读取复盘…</p>
    <template v-else-if="saved">
      <p v-if="dirty && !editing" class="review-empty">本次编辑还有未保存的修改。</p>
      <dl v-if="entries.length" class="review-body"><div v-for="[key,label] in entries" :key="key"><dt>{{ label }}</dt><dd>{{ saved[key] }}</dd></div></dl>
      <p v-else class="review-empty">{{ canManage ? '尚未填写复盘内容。' : '当前没有可查看的复盘内容。' }}</p>
      <section v-if="cited.length" class="review-sources"><h3>引用项目资料</h3><ul><li v-for="doc in cited" :key="doc.id"><FileText aria-hidden="true"/>{{ doc.title }}</li></ul></section>
    </template>
    <AdminDialog :model-value="editing" title="编辑项目复盘" width="min(730px, 96vw)" :show-close="!saving" :close-on-click-modal="false"
      @update:model-value="(value:boolean) => { if (!value && !saving) editing=false }">
      <form v-if="draft" id="project-review-editor" class="review-editor" @submit.prevent="save(false)">
        <label v-for="[key,label] in fields" :key="key">{{label}}<ElInput v-model="draft[key]" type="textarea" :rows="2" maxlength="6000" :aria-label="label" :disabled="saving" @input="dirty=true"/></label>
        <label>引用项目资料<ElSelect v-model="draft.documentIds" multiple filterable aria-label="复盘引用资料" :disabled="saving" @change="dirty=true"><ElOption v-for="doc in documents" :key="doc.id" :value="doc.id" :label="doc.title"/></ElSelect></label>
        <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon><ElButton v-if="outdated" link :loading="loading" @click="replaceOutdatedDraft">读取最新版本</ElButton></ElAlert>
      </form>
      <template #footer><div class="review-actions">
        <ElButton :disabled="saving" @click="editing=false">{{dirty ? '暂存并关闭' : '关闭'}}</ElButton>
        <ElButton :disabled="saving" form="project-review-editor" native-type="submit">保存复盘</ElButton>
        <ElButton type="primary" :loading="saving" @click="save(true)">核对并发布复盘</ElButton>
      </div></template>
    </AdminDialog>
  </section>
</template>
<style scoped>
.project-retrospective { min-width:0; padding:16px 2px; color:var(--text); }
.review-heading,.review-actions { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
.review-heading { padding-bottom:12px; border-bottom:1px solid var(--line); }
.review-heading h2,.review-sources h3 { margin:0; font-size:16px; }
.review-heading .el-button { margin-left:auto; }
.review-body { margin:0; }
.review-body > div { display:grid; grid-template-columns:minmax(112px,18%) minmax(0,1fr); gap:12px; padding:14px 2px; border-bottom:1px solid var(--line); align-items:baseline; }
.review-body dt { font-weight:600; }
.review-body dd { margin:0; white-space:pre-wrap; overflow-wrap:anywhere; line-height:1.65; }
.review-empty { color:var(--muted); font-size:13px; }
.review-sources { margin-top:16px; }
.review-sources h3 { font-size:14px; }
.review-sources ul { list-style:none; padding:0; }
.review-sources li { display:flex; align-items:center; gap:6px; overflow-wrap:anywhere; }
.review-sources svg { flex:none; width:15px; color:var(--brand); }
.review-editor { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:12px 16px; }
.review-editor label { display:grid; align-content:start; gap:5px; color:var(--text); font-size:13px; }
.review-editor :deep(.el-select) { width:100%; }
.review-editor .el-alert { grid-column:1 / -1; }
.review-actions { justify-content:flex-end; }
.review-actions :deep(.el-button) { margin:0; }
@container project-workspace (max-width:560px) {
 .review-body > div { grid-template-columns:minmax(0,1fr); gap:4px; }
}
@media (max-width:620px) { .review-editor { grid-template-columns:minmax(0,1fr); } }
</style>
