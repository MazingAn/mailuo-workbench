<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect } from 'element-plus'
import { Download, Paperclip } from 'lucide-vue-next'
import type { KnowledgeSpace, ProjectMaterial } from '../../api/projects'
import { errorMessage } from '../../api/workstation'
import { projectActions, projectFileIssue } from '../../application/projects'

const props = defineProps<{ projectId: string; editable: boolean; disabled: boolean; uploadOnOpen: boolean }>()
const links = defineModel<string[]>({ required: true })
const emit = defineEmits<{busy: [boolean]; archived: []}>()
const materials = shallowRef<ProjectMaterial[]>([])
const space = shallowRef<KnowledgeSpace>()
const error = ref(''), loading = ref(false), busy = ref(false), uploading = ref(props.uploadOnOpen)
const picker = ref<HTMLInputElement>()
watch(picker, input => { if (props.uploadOnOpen) input?.focus() }, { flush:'post' })
const file = shallowRef<File>(), section = ref(''), summary = ref(''), requestId = ref('')
let readSequence = 0
let mounted = true
onBeforeUnmount(() => { ++readSequence; mounted = false })
async function load() {
  const sequence = ++readSequence
  const id = props.projectId
  loading.value = true; error.value = ''
  const [library, rows] = await Promise.allSettled([projectActions.knowledge(id), projectActions.materials(id)])
  if (sequence !== readSequence) return
  loading.value = false
  space.value = library.status === 'fulfilled' ? library.value : undefined
  materials.value = rows.status === 'fulfilled' ? rows.value : []
  if (rows.status === 'rejected') error.value = errorMessage(rows.reason)
  else if (library.status === 'rejected') error.value = errorMessage(library.reason)
  section.value ||= space.value?.sections[0]?.code || ''
}
watch(() => props.projectId, load, { immediate: true })
function pick(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0]
  requestId.value = crypto.randomUUID()
  error.value = file.value ? projectFileIssue(file.value) : ''
}
function lock(active: boolean) { busy.value = active; emit('busy', active) }
async function archive() {
  if (!file.value || !section.value || !props.editable || !space.value?.canUpload || busy.value || props.disabled) return
  const issue = projectFileIssue(file.value)
  if (issue) { error.value = issue; return }
  lock(true); error.value = ''
  try {
    const saved = await projectActions.uploadMaterial(props.projectId, file.value, {
      title: file.value.name, section: section.value, summary: summary.value.trim() || null, tags: [], requestId: requestId.value,
    })
    if (!mounted) return
    materials.value = [saved, ...materials.value.filter(row => row.id !== saved.id)]
    links.value = Array.from(new Set([...links.value, saved.id]))
    uploading.value = false; file.value = undefined; summary.value = ''; emit('archived')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { lock(false) }
}
async function download(row: ProjectMaterial) {
  if (busy.value) return
  lock(true); error.value = ''
  try {
    const bytes = await projectActions.downloadMaterial(props.projectId, row.id)
    if (!mounted) return
    const url = URL.createObjectURL(new Blob([bytes]))
    const link = document.createElement('a'); link.href = url; link.download = row.filename; link.click()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { lock(false) }
}
</script>

<template>
  <section class="governance-materials" aria-label="关联材料">
    <label v-if="editable">关联材料
      <ElSelect v-model="links" multiple filterable clearable aria-label="关联已归档材料" placeholder="选择项目中已归档的材料"
        :loading="loading" :disabled="disabled || busy || !!error && !materials.length" no-data-text="暂无可关联材料">
        <ElOption v-for="row in materials" :key="row.id" :label="row.title" :value="row.id"/>
      </ElSelect>
    </label>
    <div v-if="links.length" class="governance-attachments" aria-label="已关联的归档材料">
      <template v-for="id in links" :key="id">
        <ElButton v-if="materials.find(row=>row.id===id)" link type="primary" :icon="Download" :disabled="disabled || busy"
          @click="download(materials.find(row=>row.id===id)!)">{{materials.find(row=>row.id===id)?.filename}}</ElButton>
        <span v-else>已关联材料 · {{id}}</span>
      </template>
    </div>
    <ElAlert v-if="error" :title="error" type="warning" :closable="false"><ElButton link :disabled="disabled || busy" @click="load">重新读取材料</ElButton></ElAlert>
    <p v-if="uploadOnOpen && !loading && !error && !space?.canUpload" role="status">当前账号没有该项目的资料归档权限，可选择已归档材料。</p>
    <template v-if="editable && space?.canUpload">
      <ElButton v-if="!uploading" link type="primary" :icon="Paperclip" :disabled="disabled" @click="uploading=true">归档新材料</ElButton>
      <div v-else class="governance-upload">
        <label>原件<input ref="picker" type="file" :disabled="disabled || busy" accept=".pdf,.docx,.txt,.md,.csv,.json,.log,.xlsx,.png,.jpg,.jpeg" @change="pick"></label>
        <label>归档分区<ElSelect v-model="section" aria-label="归档分区" :disabled="disabled || busy">
          <ElOption v-for="part in space.sections" :key="part.code" :label="part.name" :value="part.code"/>
        </ElSelect></label>
        <label>材料摘要<ElInput v-model="summary" type="textarea" :rows="2" placeholder="扫描件、图片或表格请说明核对要点" :disabled="disabled || busy"/></label>
        <div><ElButton :disabled="disabled || busy" @click="uploading=false">收起</ElButton>
          <ElButton :disabled="disabled || !file || !section" :loading="busy" @click="archive">归档并加入本次办理</ElButton></div>
      </div>
    </template>
  </section>
</template>
<style scoped>
.governance-materials,.governance-upload {display:grid;gap:10px}
.governance-materials label {display:grid;gap:6px}
.governance-materials>.el-button {justify-self:start}
.governance-attachments {display:flex;align-items:center;gap:8px;flex-wrap:wrap;overflow-wrap:anywhere}
.governance-upload {padding:12px;border:1px solid var(--el-border-color);border-radius:6px}
.governance-upload input {max-width:100%}
</style>
