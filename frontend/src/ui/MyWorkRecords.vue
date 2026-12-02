<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElInput, ElInputNumber, ElOption, ElSelect } from 'element-plus'
import { NotebookPen, Plus, RefreshCw } from 'lucide-vue-next'
import { errorMessage } from '../api/workstation'
import type { WorkEntry, WorkKind, WorkWeek } from '../api/work-records'
import { loadMyProjects } from '../application/my-projects'
import { viewer } from '../application/session'
import { durationLabel, workRecords } from '../application/work-records'
import { shanghaiDate } from '../application/work-tasks'
import AdminPageToolbar from './AdminPageToolbar.vue'
import AdminDialog from './primitives/AdminDialog.vue'

const tabs: {id: WorkKind; label: string}[] = [
  {id:'HOURS',label:'工时'}, {id:'OBJECTIVE',label:'个人 OKR'}, {id:'GROWTH',label:'成长记录'}, {id:'REPORT',label:'周报'},
]
const active = ref<WorkKind>('HOURS'), day = ref(shanghaiDate.format(Date.now()))
const week = shallowRef<WorkWeek>(), busy = ref(false), saving = ref(false)
const error = ref(''), formError = ref(''), opened = ref(false), generating = ref(false)
const projects = shallowRef<{id:string; name:string}[]>([])
const available = ref(false), projectError = ref('')
const editor = ref<WorkEntry>(), drafts = new Map<string, WorkEntry>()
let revision = 0, formRevision = 0, draftKey = ''
const rows = computed(() => {
  if (!week.value) return []
  return active.value === 'HOURS' ? week.value.hours : active.value === 'GROWTH' ? week.value.growth
    : active.value === 'OBJECTIVE' ? week.value.objectives : week.value.report ? [week.value.report] : []
})
const label = computed(() => tabs.find(t => t.id === active.value)!.label)
const hours = computed(() => durationLabel(week.value?.hours.reduce((sum, entry) => sum + (entry.minutes ?? 0), 0) ?? 0))
const copy = (entry: WorkEntry): WorkEntry => ({...entry, results:entry.results.map(result => ({...result}))})
async function refresh() {
  const token = ++revision
  error.value = ''; week.value = undefined; busy.value = true
  try {
    if (!viewer.value || !day.value) return
    const result = await workRecords.week(day.value)
    if (token === revision) week.value = result
  } catch (failure) { if (token === revision) error.value = errorMessage(failure) }
  finally { if (token === revision) busy.value = false }
}
watch(day, refresh)
watch(() => viewer.value?.employeeId, () => {
  ++formRevision; opened.value = false; editor.value = undefined; drafts.clear()
  projects.value = []; void refresh()
}, {immediate:true})
onBeforeUnmount(() => { ++revision; ++formRevision })

async function projectOptions(token: number) {
  available.value = false; projectError.value = ''; projects.value = []
  try {
    let cursor: string | null = null
    const options: {id:string; name:string}[] = []
    do {
      const page = await loadMyProjects(cursor)
      if (token !== formRevision) return
      options.push(...page.items.map(({id,name}) => ({id,name})))
      cursor = page.nextAfter
    } while (cursor)
    projects.value = options; available.value = true
  } catch (failure) { if (token === formRevision) projectError.value = errorMessage(failure) }
}
function edit(existing?: WorkEntry) {
  if (!week.value) return
  const token = ++formRevision
  const kind = active.value, report = kind === 'REPORT'
  const record = existing ?? (report ? week.value.report : null)
  draftKey = record ? record.id + ':' + record.version : week.value.start + ':' + kind
  const from = drafts.get(draftKey) ?? record
  editor.value = from ? copy(from) : {id:report ? 'week-' + week.value.start : crypto.randomUUID(),
    version:0, kind, day:report ? week.value.start : day.value, title:'', body:'', projectId:null,
    minutes:kind === 'HOURS' ? 60 : null, results:kind === 'OBJECTIVE' ? [{title:'',progress:0}] : []}
  formError.value = ''; generating.value = false; opened.value = true
  if (kind === 'HOURS') void projectOptions(token)
}
function closeEditor() {
  if (saving.value) return
  if (editor.value) drafts.set(draftKey, copy(editor.value))
  ++formRevision; opened.value = false
}
async function generate() {
  const token = formRevision
  if (!editor.value || !week.value || editor.value.body.trim()) return
  generating.value = true; formError.value = ''
  try {
    const result = await workRecords.draft(week.value.start)
    if (token === formRevision && editor.value && !editor.value.body.trim()) editor.value.body = result.body
  } catch (failure) { if (token === formRevision) formError.value = errorMessage(failure) }
  finally { if (token === formRevision) generating.value = false }
}
async function save() {
  if (!editor.value || saving.value) return
  const token = formRevision
  saving.value = true; formError.value = ''
  try {
    const saved = await workRecords.save(copy(editor.value))
    if (token !== formRevision) return
    drafts.delete(draftKey); opened.value = false; ++formRevision
    if (saved.kind !== 'OBJECTIVE' && week.value && (saved.day < week.value.start || saved.day > week.value.end)) day.value = saved.day
    else await refresh()
  } catch (failure) { if (token === formRevision) formError.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>
<template>
  <section class="personal-records" aria-labelledby="work-records-title">
    <AdminPageToolbar title="我的工作记录" title-id="work-records-title" :icon="NotebookPen">
      <template #actions>
        <ElButton :icon="RefreshCw" :disabled="busy" @click="refresh">刷新</ElButton>
        <ElButton type="primary" :icon="Plus" :disabled="!week" @click="edit()">{{ active === 'REPORT' ? (week?.report ? '编辑周报' : '写周报') : '新增' + label }}</ElButton>
      </template>
      <template #filters><label>选择周内日期 <input v-model="day" type="date" aria-label="选择周内日期"></label><span v-if="week">{{ week.start }} 至 {{ week.end }}</span></template>
    </AdminPageToolbar>
    <nav aria-label="工作记录类型"><button v-for="tab in tabs" :key="tab.id" :aria-pressed="active === tab.id" @click="active=tab.id">{{ tab.label }}</button></nav>
    <div class="records-list" :aria-busy="busy">
      <ElAlert v-if="error" :title="error" type="error" :closable="false" />
      <p v-if="busy">正在读取工作记录…</p>
      <template v-if="week">
        <p v-if="active === 'HOURS'">本周合计 <strong>{{ hours }}</strong></p>
        <p v-if="!rows.length">{{ active === 'OBJECTIVE' ? '暂无个人目标' : '本周尚无' + label }}</p>
        <article v-for="entry in rows" :key="entry.id">
          <header><strong>{{ entry.title }}</strong><ElButton link type="primary" @click="edit(entry)">编辑</ElButton></header>
          <small>{{ entry.day }}<template v-if="entry.minutes"> · {{ durationLabel(entry.minutes) }}</template></small>
          <p v-if="entry.body">{{ entry.body }}</p>
          <ul v-if="entry.results.length"><li v-for="(result,index) in entry.results" :key="index">{{ result.title }} · {{ result.progress }}%</li></ul>
        </article>
      </template>
    </div>
    <AdminDialog :model-value="opened" :title="(editor?.version ? '编辑' : '新增') + label" width="min(580px, calc(100% - 24px))"
      :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @update:model-value="(value: boolean) => { if (!value) closeEditor() }">
      <form v-if="editor" id="personal-record-form" class="record-form" @submit.prevent="save">
        <ElAlert v-if="formError" :title="formError" type="error" :closable="false" />
        <template v-if="editor.kind !== 'REPORT'">
          <label>日期<input v-model="editor.day" type="date" required></label>
          <label>{{ editor.kind === 'OBJECTIVE' ? '目标' : '事项' }}<ElInput v-model="editor.title" maxlength="180" /></label>
        </template>
        <template v-if="editor.kind === 'HOURS'">
          <label>用时（分钟）<ElInputNumber v-model="editor.minutes" :min="1" :max="1440" :precision="0" /></label>
          <label>关联项目（选填）<ElSelect v-model="editor.projectId" clearable filterable :empty-values="[null, undefined, '']" :value-on-clear="null"
            :disabled="!available" placeholder="选择本人参与的项目">
            <ElOption v-for="project in projects" :key="project.id" :label="project.name" :value="project.id" />
          </ElSelect></label>
          <ElAlert v-if="projectError" :title="projectError" type="warning" :closable="false" />
        </template>
        <fieldset v-if="editor.kind === 'OBJECTIVE'"><legend>关键结果</legend>
          <div v-for="(result,index) in editor.results" :key="index" class="key-result">
            <ElInput v-model="result.title" :aria-label="'关键结果 '+(index+1)" placeholder="可核查的成果" maxlength="180" />
            <label>进度 % <ElInputNumber v-model="result.progress" :min="0" :max="100" :precision="0" controls-position="right" /></label>
            <ElButton :disabled="editor.results.length===1" @click="editor.results.splice(index,1)">移除</ElButton>
          </div>
          <ElButton v-if="editor.results.length < 20" @click="editor.results.push({title:'',progress:0})">添加关键结果</ElButton>
        </fieldset>
        <ElButton v-if="editor.kind === 'REPORT' && !editor.body.trim()" :loading="generating" @click="generate">从本周工时和成长记录生成草稿</ElButton>
        <label>{{ editor.kind === 'REPORT' ? '周报正文' : '补充说明' }}<ElInput v-model="editor.body" type="textarea" :rows="editor.kind === 'REPORT' ? 9 : 3" :maxlength="editor.kind === 'REPORT' ? 64000 : 2500" /></label>
      </form>
      <template #footer><ElButton :disabled="saving" @click="closeEditor">关闭</ElButton><ElButton type="primary" :loading="saving" :disabled="generating" native-type="submit" form="personal-record-form">保存</ElButton></template>
    </AdminDialog>
  </section>
</template>
<style scoped>
.personal-records { height: 100%; min-height: 0; display:flex; flex-direction:column; }
nav { display:flex; gap:4px; flex-wrap:wrap; padding:8px 0; border-bottom:1px solid var(--line); }
nav button { border:0; background:transparent; color:var(--ink-quiet); padding:6px 12px; border-radius:6px; cursor:pointer; font:inherit; }
nav button[aria-pressed=true] { color:var(--brand); background:var(--brand-soft); font-weight:600; }
.records-list { min-height:0; overflow:auto; padding:8px 0 16px; }
.records-list article { padding:12px 16px; margin:8px 0; border:1px solid var(--line); border-radius:8px; background:var(--surface); overflow-wrap:anywhere; }
article header,.key-result { display:flex; align-items:center; gap:8px; }
article header { justify-content:space-between; }
article p { white-space:pre-wrap; margin:8px 0; }
small,.records-list>p { color:var(--muted); }
.record-form,.record-form label { display:grid; gap:6px; }
.record-form { gap:12px; }
.key-result { padding-bottom:8px; }
.key-result label { min-width:100px; }
.key-result .el-input-number { width:100px; }
input[type=date] { min-height:32px; padding:3px 8px; font:inherit; border:1px solid var(--line); border-radius:4px; }
fieldset { min-width:0; border:1px solid var(--line); border-radius:6px; }
@media(max-width:600px){ .key-result { flex-wrap:wrap; } }
</style>
