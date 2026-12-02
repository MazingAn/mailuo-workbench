<script setup lang="ts">
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { BookOpen, Download, FileText, FileUp, Folder, FolderOpen, LibraryBig, Plus } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInput, ElMessage, ElOption, ElSelect } from 'element-plus'
import type { KnowledgeSpace, ProjectMaterial, ProjectMaterialDetail } from '../../api/projects'
import { projectActions, projectFileIssue } from '../../application/projects'
import { errorMessage } from '../../api/workstation'
import AdminDialog from '../primitives/AdminDialog.vue'
import AdminDrawer from '../primitives/AdminDrawer.vue'

const props = defineProps<{ projectId: string; projectName: string; space: KnowledgeSpace; canManage: boolean; initialSection?: string; initialMaterial?:string }>()
const emit = defineEmits<{ archiveEnded: [section: string] }>()
const archiveSource = shallowRef(props.space.sourceContract)
const initialSection = props.space.sections.find(s => s.code === (archiveSource.value ? 'closure' : props.initialSection))?.code || ''
const rows = shallowRef<ProjectMaterial[]>([])
const chosen = shallowRef<File>()
const receipt = shallowRef<ProjectMaterial>()
const fileIssue = computed(() => chosen.value ? projectFileIssue(chosen.value) : '')
const missing = computed(() => !chosen.value ? '请选择要归档的原件' : !title.value.trim() ? '请填写资料标题' : !section.value ? '请选择知识分区' : '')
const selected = shallowRef<ProjectMaterialDetail>(), detailError = ref('')
const open = ref(false), composing = ref(!!archiveSource.value && props.canManage), busy = ref(false), loading = ref(false)
const loadError = ref(''), actionError = ref('')
const active = ref(initialSection)
const title = ref(''), section = ref(archiveSource.value ? initialSection : props.space.sections[0]?.code || ''), summary = ref(''), tags = ref('')
const sectionEdited = ref(false), extraFields = ref(false)
const hasDraft = computed(() => !!(chosen.value || title.value || summary.value || tags.value || sectionEdited.value))
const picker = ref<HTMLInputElement>(), composerToggle = ref<HTMLButtonElement>()
const selectedSection = computed({get:() => active.value || '*', set:(value:string) => { active.value = value === '*' ? '' : value }})
const category = computed(() => props.space.sections.find(s => s.code === active.value))
const visibleRows = computed(() => active.value ? rows.value.filter(r => r.section === active.value) : rows.value)
const counts = computed(() => {
  const values = new Map<string, number>()
  for (const row of rows.value) values.set(row.section, (values.get(row.section) || 0) + 1)
  return values
})
const sectionName = (code: string) => props.space.sections.find(s => s.code === code)?.name || code
const date = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit' })
let loadSequence = 0
async function load() {
  const request = ++loadSequence
  loading.value = true
  loadError.value = ''
  try {
    const result = await projectActions.materials(props.projectId)
    if (request === loadSequence) rows.value = result
  } catch (failure) { if (request === loadSequence) loadError.value = errorMessage(failure) }
  finally { if (request === loadSequence) loading.value = false }
}
onMounted(load)

async function toggleComposer() {
  composing.value = !composing.value
  receipt.value = undefined
  actionError.value = ''
  if (composing.value && !chosen.value && !title.value && !summary.value && !tags.value && !sectionEdited.value) {
    section.value = archiveSource.value ? initialSection : active.value || props.space.sections[0]?.code || ''
  }
  await nextTick()
  if (composing.value) picker.value?.focus()
  else composerToggle.value?.focus()
}
function selectFile(event: Event) {
  actionError.value = ''
  const previous = chosen.value?.name.replace(/\.[^.]+$/, '')
  chosen.value = (event.target as HTMLInputElement).files?.[0]
  if (chosen.value && (!title.value || title.value === previous)) title.value = chosen.value.name.replace(/\.[^.]+$/, '')
}
function resetFields() {
  chosen.value = undefined
  sectionEdited.value = false
  extraFields.value = false
  title.value = ''; summary.value = ''; tags.value = ''
  if (picker.value) picker.value.value = ''
}
async function cancelUpload() {
  resetFields()
  if (archiveSource.value) {
    archiveSource.value = null
    composing.value = false
    emit('archiveEnded', active.value)
    return
  }
  await toggleComposer()
}
async function upload() {
  if (!chosen.value || busy.value || fileIssue.value || missing.value) return
  busy.value = true
  actionError.value = ''
  try {
    const saved = await projectActions.uploadMaterial(props.projectId, chosen.value, {
      title: title.value, section: section.value, summary: summary.value || null,
      tags: tags.value.split(/[,，]/).map(t => t.trim()).filter(Boolean),
      sourceContractId: archiveSource.value?.id,
    })
    if (active.value || archiveSource.value) active.value = saved.section
    rows.value = [saved, ...rows.value.filter(row => row.id !== saved.id)]
    resetFields()
    composing.value = false
    if (archiveSource.value) {
      archiveSource.value = null
      ElMessage.success('验收材料已归档')
      emit('archiveEnded', saved.section)
      return
    }
    await load()
    await nextTick()
    composerToggle.value?.focus()
    receipt.value = saved
  } catch (failure) {
    actionError.value = errorMessage(failure)
    if (actionError.value.includes('摘要')) extraFields.value = true
  }
  finally { busy.value = false }
}
let detailSequence = 0
async function showDetail(row: Pick<ProjectMaterial,'id'>) {
  const request = ++detailSequence
  selected.value = undefined; detailError.value = ''; actionError.value = ''; open.value = true
  try {
    const detail = await projectActions.material(props.projectId, row.id)
    if (request === detailSequence && open.value) selected.value = detail
  } catch (failure) {
    if (request === detailSequence && open.value) detailError.value = errorMessage(failure)
  }
}
watch(()=>props.initialMaterial, id => {
  if (id) void showDetail({id})
}, {immediate:true})
async function download(row: ProjectMaterial) {
  busy.value = true
  actionError.value = ''
  try {
    const bytes = await projectActions.downloadMaterial(props.projectId, row.id)
    const url = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }))
    const link = document.createElement('a')
    link.href = url; link.download = row.filename; link.click()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
  } catch (failure) { actionError.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <section class="project-materials" aria-label="项目资料上传与查看">
    <nav class="knowledge-nav" aria-label="知识分区">
      <h2><LibraryBig aria-hidden="true" />知识分区</h2>
      <ElSelect v-model="selectedSection" placeholder="全部资料" class="section-picker" aria-label="浏览知识分区">
        <ElOption label="全部资料" value="*"/><ElOption v-for="part in space.sections" :key="part.code" :value="part.code" :label="part.name + '（' + (counts.get(part.code) || 0) + '）'"/>
      </ElSelect>
      <div class="knowledge-nav-items">
        <button type="button" :aria-current="!active ? 'true' : undefined" @click="active = ''">
          <BookOpen /><span>全部资料</span><small>{{ rows.length }}</small>
        </button>
        <button v-for="part in space.sections" :key="part.code" type="button" :title="part.guidance"
          :aria-current="active === part.code ? 'true' : undefined" @click="active = part.code">
          <Folder /><span>{{ part.name }}</span><small>{{ counts.get(part.code) || 0 }}</small>
        </button>
      </div>
    </nav>
    <section class="material-shelf" aria-label="已存资料">
      <header class="shelf-header">
        <div class="shelf-heading">
          <h2>{{ category?.name || '已存资料' }}<small>{{ visibleRows.length }} 份</small></h2>
          <p v-if="category?.guidance">{{ category.guidance }}</p>
        </div>
        <div class="shelf-actions">
          <button v-if="canManage" ref="composerToggle" type="button" class="shelf-add" :disabled="busy"
            :aria-expanded="composing" aria-controls="project-material-composer" @click="toggleComposer">
            <Plus />{{ hasDraft ? '继续补充资料' : '补充项目资料' }}
          </button>
        </div>
      </header>
      <div v-if="receipt && (!active || active === receipt.section)" class="material-receipt">
        <span role="status">已保存到{{ sectionName(receipt.section) }} · <strong>{{ receipt.title }}</strong></span>
        <ElButton link type="primary" @click="showDetail(receipt)">查看已存资料</ElButton>
      </div>
      <ElAlert v-if="loadError || (!composing && actionError)" :title="loadError || actionError" type="error" :closable="false" show-icon><ElButton v-if="loadError" link @click="load">重试</ElButton></ElAlert>
      <AdminDialog v-if="canManage" :model-value="composing" title="补充项目资料" width="min(640px,96vw)" :show-close="!busy" :close-on-click-modal="false"
        @update:model-value="(value:boolean) => { if (!value && !busy) composing=false }" @opened="picker?.focus()">
      <form id="project-material-composer" class="material-upload" aria-label="补充项目资料" @submit.prevent="upload">
        <p v-if="archiveSource" class="archive-origin">归档项目 · {{ projectName }}<br />来源合同 · {{ archiveSource.number }} {{ archiveSource.title }}</p>
        <label class="file-choice" :class="{'is-invalid':fileIssue}">
          <FileUp aria-hidden="true" />
          <span><strong>{{ chosen?.name || '选择项目资料文件' }}</strong><small>{{ chosen ? '点击可更换文件' : '支持文档、表格、图片或日志，单份最多 20 MB' }}</small></span>
          <input ref="picker" type="file" accept=".pdf,.docx,.txt,.md,.csv,.json,.log,.xlsx,.png,.jpg,.jpeg" aria-label="选择项目资料文件" :aria-invalid="!!fileIssue" :aria-describedby="fileIssue?'material-file-error':undefined" :disabled="busy" @change="selectFile" />
        </label>
        <p v-if="fileIssue" id="material-file-error" role="alert">{{ fileIssue }}</p>
        <div class="material-fields">
          <label>资料标题 · 必填<ElInput v-model="title" aria-label="项目资料标题" :disabled="busy" /></label>
          <label>知识分区 · 必填<ElSelect v-model="section" aria-label="资料知识分区" :disabled="busy" placeholder="请选择本项目的验收归档分区" @change="sectionEdited = true">
            <ElOption v-for="part in space.sections" :key="part.code" :value="part.code" :label="part.name" /></ElSelect></label>
          <ElButton class="material-more" link :aria-expanded="extraFields" @click="extraFields=!extraFields">补充说明与标签</ElButton>
          <label v-if="extraFields" class="material-wide">人工摘要<ElInput v-model="summary" type="textarea" :rows="2" aria-label="项目资料摘要" :disabled="busy" placeholder="扫描件、图片和表格请补充摘要，说明需要核对的内容" /></label>
          <label v-if="extraFields" class="material-wide">标签 · 选填<ElInput v-model="tags" aria-label="项目资料标签" :disabled="busy" placeholder="多个标签用逗号分隔" /></label>
        </div>
        <ElAlert v-if="actionError" :title="actionError" type="error" :closable="false" show-icon />
        </form>
      <template #footer><div class="upload-footer"><small role="status">{{ fileIssue ? '' : missing || ('归档至 ' + sectionName(section)) }}</small><div class="material-submit-actions">
                    <ElButton v-if="hasDraft || archiveSource" link :disabled="busy" @click="cancelUpload">取消</ElButton>
          <ElButton :disabled="busy" @click="composing=false">{{hasDraft ? '暂存并关闭' : '关闭'}}</ElButton>
          <ElButton type="primary" native-type="submit" form="project-material-composer" :disabled="!!fileIssue || !!missing" :loading="busy">上传到项目</ElButton>
        </div></div></template>
      </AdminDialog>
      <p v-if="loading && !rows.length" class="material-empty" role="status">正在读取项目资料…</p>
      <table v-else-if="visibleRows.length" class="material-table">
        <thead><tr><th scope="col">资料名称</th><th scope="col">归档信息</th><th scope="col">操作</th></tr></thead>
        <tbody><tr v-for="row in visibleRows" :key="row.id">
          <td><div class="material-name"><span class="material-file-icon"><FileText aria-hidden="true" /></span>
            <div><strong>{{ row.title }}</strong><small>原件 · {{ row.filename }}</small>
              <p v-if="row.summary" class="material-summary">{{ row.summary }}</p>
              <span v-if="row.tags.length" class="material-tags"><span v-for="tag in row.tags" :key="tag">{{ tag }}</span></span>
            </div>
          </div></td>
          <td class="material-archive">{{ sectionName(row.section) }}<small>{{ date.format(new Date(row.uploadedAt)) }}</small></td>
          <td><div class="material-row-actions"><ElButton link type="primary" @click="showDetail(row)">查看摘要</ElButton>
            <ElButton link :disabled="busy" @click="download(row)">下载原件</ElButton></div></td>
        </tr></tbody>
      </table>
      <div v-else-if="!loadError" class="material-empty"><FolderOpen aria-hidden="true" /><strong>{{ active ? '本分区暂无资料' : '尚无项目资料' }}</strong></div>
    </section>
    <AdminDrawer v-model="open" title="项目资料" size="min(680px,95vw)" modal-class="admin-theme">
      <ElAlert v-if="detailError" :title="detailError" type="error" :closable="false" />
      <p v-else-if="!selected" role="status">正在读取资料…</p>
      <article v-else class="material-preview">
        <div class="material-name"><span class="material-file-icon"><FileText /></span><div><h2>{{ selected.title }}</h2><small>{{ selected.filename }}</small></div></div>
        <p class="preview-meta">{{ sectionName(selected.section) }} · {{ date.format(new Date(selected.uploadedAt)) }} · 版本 {{ selected.version }}</p>
        <p v-if="selected.sourceContract" class="preview-meta">来源合同 · {{ selected.sourceContract.number }} {{ selected.sourceContract.title }}</p>
        <template v-if="selected.summary"><h3>人工摘要</h3><p>{{ selected.summary }}</p></template>
        <ElAlert v-if="selected.extractionNote" :title="selected.extractionNote" type="info" :closable="false" />
        <h3>正文节选</h3><p>{{ selected.excerpt || '未提取正文，可下载原件核对' }}</p>
        <ElAlert v-if="actionError" :title="actionError" type="error" :closable="false" />
        </article>
      <template #footer><ElButton v-if="selected" :disabled="busy" @click="download(selected)"><Download :size="15"/>下载原件</ElButton><ElButton @click="open=false">关闭</ElButton></template>
    </AdminDrawer>
  </section>
</template>
<style scoped>
.material-receipt {display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:5px 12px;margin:0 16px 12px;padding:8px 12px;border-inline-start:3px solid var(--el-color-success);background:var(--el-color-success-light-9);font-size:13px;overflow-wrap:anywhere}
.file-choice.is-invalid {border-color:var(--el-color-danger)}
#material-file-error {margin:5px 0;color:var(--el-color-danger);font-size:13px}
.project-materials { display: grid; grid-template-columns: clamp(150px,18%,190px) minmax(0,1fr); gap: 14px; align-items: start; margin: 2px 0 16px; }
.knowledge-nav { min-width: 0; padding: 12px 7px 8px; background: var(--surface-canvas); border: 1px solid var(--line); border-radius: 8px; }
.knowledge-nav h2 { display: flex; align-items: center; gap: 7px; margin: 0 8px 14px; font-size: 13px; color: var(--muted); }
.knowledge-nav svg, .shelf-actions svg { width: 16px; height: 16px; flex: none; }
.knowledge-nav-items { display: grid; gap: 3px; }
.knowledge-nav-items button { display: flex; align-items: center; gap: 8px; width: 100%; min-height: 37px; padding: 8px 10px; text-align: start; color: var(--text); background: transparent; border: 0; border-radius: 7px; cursor: pointer; font: inherit; font-size: 13px; }
.knowledge-nav-items button:hover { background: var(--surface-hover); }
.knowledge-nav-items button[aria-current] { color: var(--brand); background: var(--brand-soft); font-weight: 650; box-shadow: inset 3px 0 var(--brand); }
.knowledge-nav-items button span { overflow-wrap: anywhere; }
.knowledge-nav-items button small { margin-left: auto; color: var(--muted); font-size: 12px; font-variant-numeric: tabular-nums; }
.material-shelf { min-width: 0; border: 1px solid var(--line); border-radius: 12px; }
.shelf-header { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; padding: 18px 20px; }
.shelf-heading { min-width: 0; flex: 1 1 170px; }
.shelf-heading h2, .material-preview h2 { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; margin: 0; color: var(--text); font-size: 19px; line-height: 1.4; }
.shelf-heading h2 small { color: var(--muted); font-weight: 400; font-size: 12px; white-space: nowrap; }
.shelf-heading p, .preview-meta { margin: 5px 0 0; font-size: 13px; line-height: 1.55; color: var(--muted); }
.shelf-actions, .material-row-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.shelf-actions button { display: inline-flex; min-height: 32px; align-items: center; justify-content: center; gap: 5px; font: inherit; font-size: 13px; border-radius: 7px; cursor: pointer; }
.shelf-actions .shelf-refresh { width: 32px; padding: 0; color: var(--muted); border: 1px solid var(--line); background: var(--surface); }
.shelf-actions .shelf-add { padding: 5px 12px; border: 1px solid var(--brand); color: var(--surface); background: var(--brand); }
.shelf-actions .shelf-add:hover:not(:disabled) { background: var(--el-color-primary-dark-2); }
.shelf-actions button:disabled { cursor: default; opacity: .6; }
.knowledge-nav-items button:focus-visible, .shelf-actions button:focus-visible, .file-choice:focus-within { outline: 2px solid var(--focus-ring); outline-offset: 2px; }
.material-shelf > .el-alert { width: auto; margin: 0 16px 12px; }
.material-upload { min-width:0; }
.material-more { justify-self:start; grid-column:1 / -1; }
.section-picker { display:none; }
.archive-origin { margin: 0 0 12px; color: var(--text); font-size: 13px; line-height: 1.7; overflow-wrap: anywhere; }
.file-choice { position: relative; display: flex; align-items: center; gap: 12px; min-width: 0; padding: 16px; border: 1px dashed var(--el-border-color-hover); color: var(--brand); background: var(--surface); border-radius: 8px; cursor: pointer; }
.file-choice > svg { flex: none; width: 26px; height: 26px; }
.file-choice strong, .file-choice small, .material-name small, .material-archive small { display: block; }
.file-choice strong { font-size: 14px; overflow-wrap: anywhere; }
.file-choice small, .upload-footer small, .material-name small, .material-archive small { color: var(--muted); margin-top: 3px; font-size: 12px; }
.file-choice input { position: absolute; inset: 0; width: 100%; height: 100%; opacity: 0; cursor: pointer; }
.material-fields { display: grid; grid-template-columns: repeat(2, minmax(0,1fr)); gap: 12px; margin-block: 14px; }
.material-fields label { display: grid; gap: 5px; min-width: 0; color: var(--text); font-size: 13px; }
.material-wide { grid-column: 1 / -1; }
.upload-footer { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px; }
.material-upload > .el-alert { margin-bottom: 10px; }
.material-submit-actions { display:flex; margin-left:auto; flex-wrap:wrap; justify-content:flex-end; gap:6px; }
.material-submit-actions :deep(.el-button) { margin:0; }
.material-table { width: 100%; border-spacing: 0; table-layout: fixed; color: var(--text); font-size: 13px; }
.material-table th, .material-table td { text-align: left; padding: 13px 10px; vertical-align: middle; overflow-wrap: anywhere; }
.material-table th { padding-block: 7px; background: var(--surface-canvas); border-block: 1px solid var(--line); color: var(--muted); font-size: 12px; font-weight: 500; }
.material-table th:first-child, .material-table td:first-child { padding-left: 20px; }
.material-table th:nth-child(2) { width: 25%; }
.material-table th:last-child { width: 132px; }
.material-table tr + tr td { border-top: 1px solid var(--line); }
.material-table tbody tr:hover { background: var(--surface-canvas); }
.material-name { display: flex; align-items: flex-start; gap: 9px; min-width: 0; }
.material-name > div { min-width: 0; overflow-wrap: anywhere; }
.material-name strong { font-weight: 600; }
.material-summary { display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; margin: 5px 0 0; font-size: 13px; line-height: 1.5; color: var(--text); }
.material-file-icon { display: grid; place-items: center; width: 33px; height: 38px; flex: none; border-radius: 6px; background: var(--brand-soft); color: var(--brand); }
.material-file-icon svg { width: 18px; }
.material-tags { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 6px; }
.material-tags > span { color: var(--muted); background: var(--surface-quiet); border-radius: 4px; padding: 1px 5px; font-size: 11px; }
.material-row-actions { gap: 4px 8px; }
.material-row-actions :deep(.el-button) { margin: 0; font-size: 12px; }
.material-empty { display: grid; place-content: center; justify-items: center; gap: 6px; min-height: 108px; border-top: 1px solid var(--line); color: var(--muted); margin: 0; font-size: 13px; }
.material-empty > svg { width: 32px; height: 32px; color: var(--brand); stroke-width: 1.4; }
.material-empty strong { font-weight: 500; }
.material-preview h3 { margin: 22px 0 8px; padding-top: 18px; border-top: 1px solid var(--line); font-size: 14px; }
.material-preview p { white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.7; }
.material-preview .el-button svg { margin-right: 6px; }
@container project-workspace (max-width: 800px) {
  .project-materials { grid-template-columns: minmax(0, 1fr); gap: 12px; }
  .knowledge-nav { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px 14px; padding: 10px 12px; }
  .knowledge-nav h2 { margin: 0; }
  .knowledge-nav-items { display:none; }
  .section-picker { display:block; flex:1; min-width:100px; }
  .knowledge-nav-items button { width: auto; min-height: 30px; padding: 5px 8px; }
}
@container project-workspace (max-width: 620px) {
  .shelf-header { padding: 14px; }

  .material-table, .material-table tbody { display: block; }
  .material-table thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .material-table tr { display: grid; gap: 5px; padding: 12px; border-top: 1px solid var(--line); }
  .material-table tr td, .material-table tr td:first-child { display: block; border: 0; padding: 0; }
  .material-table td.material-archive, .material-row-actions { padding-left: 42px; }
  .material-table tbody tr + tr td { border:0; }
  .material-archive small { display: inline; margin-left: 8px; }
  .material-fields { grid-template-columns: minmax(0,1fr); }
}
@media(max-width:620px) { .material-fields { grid-template-columns:minmax(0,1fr); } }
</style>
