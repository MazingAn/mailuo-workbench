<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { BookOpen, ChevronRight, FileText, Search } from 'lucide-vue-next'
import { ElButton, ElInput } from 'element-plus'
import type { ExecutionStep } from '../../api/projects'
import type { DesignTask } from '../../api/project-design'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { projectActions } from '../../application/projects'
import { readCsvText } from '../../application/csv'
import { readProjectSource } from '../../application/project-intake'
import { designWork } from '../../application/project-design'
import { projectDesignLocation } from '../../application/business-conversation'
import { viewer } from '../../application/session'
import { designDocument, materialDocument, originalOffset, readingPage, relatedPassages, stageResultKind, taskProgress } from '../../application/stage-results'
import type { SourcePassage, StageDocument } from '../../application/stage-results'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = defineProps<{ projectId: string; step: ExecutionStep; templateId: string }>()
const kind = computed(() => stageResultKind(props.templateId, props.step))
const sources = shallowRef<StageDocument[]>([]), tasks = shallowRef<DesignTask[]>([])
const errors = ref<string[]>([]), busy = ref(false), limits = ref<Record<string,number>>({})
const sourceKey = (source:StageDocument) => source.type + ':' + source.id
const limit = (source:StageDocument) => limits.value[sourceKey(source)] ?? 30
const reading = ref(false), readerSource = shallowRef<StageDocument>(), readerError = ref(''), offset = ref(-1)
const paper = ref<HTMLElement>(), attachmentName = ref(''), downloading = ref(false)
let generation = 0, readRequest = 0
const taskLabels = { IN_PROGRESS: '进行中', IN_REVIEW: '待验收', RETURNED: '已退回', PASSED: '已通过' }
const progress = computed(() => taskProgress(tasks.value, viewer.value?.employeeId ?? ''))
const resultTitle = computed(() => kind.value === 'requirements' ? '需求条目' : kind.value === 'solution' ? '方案与原型条目' : '迭代进度')
const filter = ref('')
const groups = computed(() => {
  const stage = kind.value
  if (stage !== 'requirements' && stage !== 'solution') return []
  return sources.value.map(source => ({source, passages:relatedPassages(source, stage)})).filter(group => group.passages.length)
})
const count = computed(() => groups.value.reduce((sum, group) => sum + group.passages.length, 0))
const visibleGroups = computed(() => {
  const term = filter.value.trim().toLocaleLowerCase()
  if (!term) return groups.value
  return groups.value.map(({source,passages}) => ({source,passages:passages.filter(p => [source.title,p.heading,p.text].join(' ').toLocaleLowerCase().includes(term))}))
    .filter(group => group.passages.length)
})
const selectionLength = ref(0), page = ref(0), sourceKind = ref('')
const content = computed(() => readingPage(readerSource.value?.body || '', offset.value, selectionLength.value, page.value))
function turnPage(index: number) {
  page.value = index
  if (index === content.value.targetPage) void locate()
  else paper.value?.scrollTo({top:0})
}

function closeReader() {
  ++readRequest
  reading.value = false
  readerSource.value = undefined
  readerError.value = ''
  attachmentName.value = ''
  downloading.value = false
}
function authorizationFailure(failure: unknown) {
  return failure instanceof WorkstationError && [401, 403, 404].includes(failure.status)
}
async function load() {
  const request = ++generation
  closeReader()
  filter.value = ''
  sources.value = []
  tasks.value = []
  limits.value = {}
  errors.value = []
  const stage = kind.value, id = props.projectId
  busy.value = !!stage && !!viewer.value
  if (!busy.value) return
  const [materials, design] = await Promise.allSettled([
    stage === 'iteration' ? Promise.resolve([]) : projectActions.materials(id),
    designWork.open(id),
  ])
  if (request !== generation) return
  const documents: StageDocument[] = []
  if (design.status === 'fulfilled') {
    tasks.value = design.value.tasks
    if (design.value.document) documents.push(designDocument(design.value.document))
  } else errors.value.push('设计与任务：' + errorMessage(design.reason))
  if (materials.status === 'fulfilled') documents.push(...materials.value.map(materialDocument))
  else errors.value.push('项目资料：' + errorMessage(materials.reason))
  sources.value = documents
  busy.value = false
}
watch([() => props.projectId, kind, viewer], load, { immediate: true })
onBeforeUnmount(() => { ++generation; ++readRequest })
async function locate() {
  await nextTick()
  const target = paper.value?.querySelector<HTMLElement>('[aria-current="location"]')
  target?.scrollIntoView({ block: 'center' })
  target?.focus({ preventScroll: true })
}
async function openPassage(source: StageDocument, passage: SourcePassage) {
  closeReader()
  const request = ++readRequest, id = props.projectId
  selectionLength.value = passage.text.length
  offset.value = passage.start
  reading.value = true
  try {
    let fresh: StageDocument
    if (source.type === 'design') {
      fresh = designDocument(await designWork.source(id, source.version))
      if (request !== readRequest) return
      sourceKind.value = '项目设计'
    } else {
      const material = await projectActions.material(id, source.id)
      if (request !== readRequest) return
      fresh = materialDocument(material)
      attachmentName.value = material.filename
      sourceKind.value = '归档正文节选'
      if (fresh.version !== source.version || !fresh.body.startsWith(passage.text, passage.start))
        throw new Error('来源内容已更新，请关闭阅读窗口并重试')
      const bytes = await projectActions.downloadMaterial(id, material.id)
      if (request !== readRequest) return
      const file = new File([bytes], material.filename)
      const plain = /\.(txt|md|csv|json|log)$/i.test(file.name)
      try {
        if (!/\.(png|jpe?g)$/i.test(file.name)) {
          const extracted = plain ? { text: await readCsvText(file), truncated:false } : await readProjectSource(file)
          if (request !== readRequest) return
          const position = originalOffset(extracted.text, fresh.body, passage)
          if (position !== undefined) {
            fresh.body = extracted.text
            fresh.note = extracted.truncated ? '原件仅提取了部分正文，可下载完整文件。' : null
            sourceKind.value = plain ? '原件全文' : '原件提取正文'
            offset.value = position
          } else fresh.note = '原件中的字符位置无法唯一核对，以下定位在归档时提取的正文中。'
        } else fresh.note = '以下为归档时识别的文字，可下载图片原件核对。'
      } catch (failure) {
        if (authorizationFailure(failure)) throw failure
        fresh.note = '暂时无法重新提取原件正文，以下定位在归档时提取的正文中。'
      }
    }
    if (request !== readRequest) return
    if (fresh.version !== source.version || !fresh.body.startsWith(passage.text, offset.value))
      throw new Error('来源内容已更新，请关闭阅读窗口并重试')
    page.value = readingPage(fresh.body, offset.value, selectionLength.value, 0).targetPage
    readerSource.value = fresh
    await locate()
  } catch (failure) {
    if (request !== readRequest) return
    readerError.value = errorMessage(failure)
    errors.value = [readerError.value]
    if (authorizationFailure(failure)) sources.value = []
  }
}
async function downloadOriginal() {
  const source = readerSource.value, name = attachmentName.value, request = readRequest
  if (!source || !name || downloading.value) return
  downloading.value = true
  try {
    const bytes = await projectActions.downloadMaterial(props.projectId, source.id)
    if (request !== readRequest) return
    const url = URL.createObjectURL(new Blob([bytes]))
    const link = document.createElement('a')
    link.href = url
    link.download = name
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 30000)
  } catch (failure) {
    if (request !== readRequest) return
    readerError.value = errorMessage(failure)
    if (authorizationFailure(failure)) {
      readerSource.value = undefined
      sources.value = []
      errors.value = [readerError.value]
    }
  } finally { if (request === readRequest) downloading.value = false }
}
</script>

<template>
  <section v-if="kind" class="stage-results" :aria-label="resultTitle">
    <header><h3>{{ resultTitle }}<small v-if="kind !== 'iteration' && count">（{{count}}）</small></h3><ElInput v-if="count > 12" v-model="filter" class="result-filter" aria-label="查找阶段条目" placeholder="查找条目或文档" :prefix-icon="Search" clearable/><ElButton v-if="errors.length" link :disabled="busy" @click="load">重试</ElButton></header>
    <p v-for="message in errors" :key="message" role="alert">{{ message }}</p>
    <p v-if="busy" role="status">正在读取阶段结果…</p>
    <template v-else-if="kind === 'iteration' && !errors.length">
      <p v-if="!progress.total">目前还没有已确认的研发任务。</p>
      <template v-else>
        <p class="task-count"><strong>{{ progress.counts.PASSED }} / {{ progress.total }}</strong> 项任务已通过验收</p>
        <ul class="status-counts"><li v-for="(label, state) in taskLabels" :key="state">{{ label }} {{ progress.counts[state] }}</li></ul>
      </template>
      <h4>我的任务</h4>
      <ul v-if="progress.mine.length" class="result-list">
        <li v-for="task in progress.mine" :key="task.id"><RouterLink class="result-link" :to="projectDesignLocation({kind:'project-design',projectId,mode:'developer',task:task.id,fromStage:step.id})">
          <span>{{ task.title }}</span><small>{{ taskLabels[task.status] }}</small><ChevronRight aria-hidden="true"/>
        </RouterLink></li>
      </ul>
      <p v-else>当前项目没有分配给我的研发任务。</p>
    </template>
    <template v-else-if="kind !== 'iteration'">
      <div v-if="visibleGroups.length" class="source-groups">
      <section v-for="{source,passages} in visibleGroups" :key="source.type+source.id" class="source-group">
        <header><FileText aria-hidden="true"/><h4>{{source.title}}</h4><small>V{{source.version}} · {{passages.length}} 条</small></header>
        <ol class="result-list">
        <li v-for="passage in passages.slice(0,limit(source))" :key="passage.start">
          <button type="button" class="passage-link" @click="openPassage(source, passage)">
            <span class="passage-summary">{{ passage.text }}</span>
            <small v-if="passage.heading && passage.heading!==source.title">{{ passage.heading }}</small>
            <ChevronRight class="arrow" aria-hidden="true"/>
          </button>
        </li>
        </ol>
        <ElButton v-if="passages.length > limit(source)" link @click="limits[sourceKey(source)] = limit(source) + 30">显示更多条目</ElButton>
      </section>
      </div>
      <p v-else-if="count && filter">没有找到匹配的条目。<ElButton link type="primary" @click="filter=''">清除筛选</ElButton></p>
      <p v-else-if="!errors.length">目前没有可定位的{{ kind === 'requirements' ? '需求' : '方案或原型' }}原文。</p>
    </template>
    <AdminDialog :model-value="reading" title="文档阅读" width="min(840px, 94vw)" destroy-on-close @update:model-value="(v: boolean) => { if (!v) closeReader() }" @opened="locate">
      <p v-if="readerError" role="alert">{{ readerError }}</p>
      <template v-if="readerSource">
        <header class="reader-title"><BookOpen aria-hidden="true"/><strong>{{ readerSource.title }}</strong>
          <small>{{ sourceKind }} · V{{ readerSource.version }}</small></header>
        <p v-if="readerSource.note">{{ readerSource.note }}</p>
        <article ref="paper" class="source-paper" aria-label="文档正文">
          <pre><span>{{ content.before }}</span><mark v-if="content.selected" aria-current="location" tabindex="-1">{{ content.selected }}</mark><span>{{ content.after }}</span></pre>
        </article>
        <nav v-if="content.pages > 1" class="reader-pages" aria-label="正文分页">
          <ElButton size="small" :disabled="page === 0" @click="turnPage(page-1)">上一页</ElButton>
          <small>{{ page + 1 }} / {{ content.pages }}</small>
          <ElButton size="small" :disabled="page + 1 >= content.pages" @click="turnPage(page+1)">下一页</ElButton>
          <ElButton v-if="page !== content.targetPage" link @click="turnPage(content.targetPage)">返回原段</ElButton>
        </nav>
      </template>
      <p v-else-if="!readerError" role="status">正在读取原文…</p>
      <template #footer>
        <ElButton v-if="attachmentName && readerSource" :loading="downloading" @click="downloadOriginal">下载原件</ElButton>
        <ElButton @click="closeReader">关闭</ElButton>
      </template>
    </AdminDialog>
  </section>
</template>

<style scoped>
.stage-results { min-width:0; display:grid; gap:10px; container: stage-results / inline-size; }
.result-filter{width:min(170px,45%);margin-inline-start:auto}
.source-groups{display:grid;align-items:start;grid-template-columns:repeat(auto-fit,minmax(min(100%,340px),1fr));gap:12px}
.source-group{min-width:0;border:1px solid var(--line);border-radius:8px;overflow:hidden}
.source-group>header{display:flex;align-items:center;gap:8px;padding:10px 12px;color:var(--text);background:var(--surface-quiet);border-bottom:1px solid var(--line)}
.source-group>header svg{width:17px;height:17px;color:var(--brand);flex:none}.source-group>header h4{font-weight:650;overflow-wrap:anywhere}
.source-group>header small{margin-left:auto;white-space:nowrap}.source-group .result-list{padding-inline:8px}
.stage-results > header,.reader-title { display:flex; align-items:center; gap:10px; }
.stage-results > header { justify-content:space-between; }
.stage-results :is(h3,h4,p) { margin:0; }
.stage-results h3 { font-size:16px; }.stage-results h3 small{font-size:13px;font-weight:400}.stage-results > header {padding-block:0 8px;border-block-end:1px solid var(--line)}
.stage-results h4,.stage-results p { font-size:13px; }
.stage-results p { color:var(--muted); }
.result-list,.status-counts { margin:0; padding:0; list-style:none; }

.result-list li + li { border-top:1px solid var(--line); }
.result-link,.passage-link { width:100%; text-align:left; font:inherit; color:var(--text); background:transparent; border:0; cursor:pointer; display:grid; gap:4px 8px; align-items:center; padding:9px 4px; box-sizing:border-box; text-decoration:none; }
.result-link { grid-template-columns:minmax(0,1fr) auto 16px; }
.passage-link { grid-template-columns:minmax(0,1fr) 16px;min-height:38px }
.passage-link .arrow { grid-column:2; grid-row:1; }
.passage-summary { font-size:15px;font-weight:500; display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; overflow:hidden; overflow-wrap:anywhere; }
.passage-link small { grid-column:1;grid-row:2; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
.passage-link svg,.result-link svg { width:14px; height:14px; vertical-align:middle; }
.passage-link small svg { margin-right:4px; }
.passage-link:hover,.result-link:hover { background:var(--brand-soft); color:var(--brand); }
small,.status-counts { color:var(--muted); font-size:12px; }
.status-counts,.reader-title { display:flex; flex-wrap:wrap; gap:6px 12px; }
.task-count strong { color:var(--text); font-size:17px; }
.reader-title { margin-bottom:10px; }
.reader-title strong { overflow-wrap:anywhere; }
.source-paper { overflow-y:auto; max-height:52dvh; overscroll-behavior:contain; padding:4px; border-block:1px solid var(--line); }
.reader-pages { display:flex; flex-wrap:wrap; gap:6px; align-items:center; margin-top:8px; }
.source-paper pre { font:inherit; white-space:pre-wrap; overflow-wrap:anywhere; line-height:1.65; margin:2px 0; padding:3px 8px; }
.source-paper mark { background:var(--brand-soft); color:var(--brand); border-inline-start:3px solid var(--brand); }
</style>


