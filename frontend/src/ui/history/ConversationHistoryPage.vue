<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { History } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTag } from 'element-plus'
import type { ConversationKind, ConversationState, HistoryItem, HistoryPage } from '../../api/conversation-organization'
import type { ProjectSummary } from '../../api/projects'
import { loadConversationHistory, organizationRevision, saveConversationOrganization } from '../../application/conversation-organization'
import { canReadProjects, loadProjects } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import { contractLocation } from '../../application/contract-workspace'
import { confirmAction } from '../primitives/confirm-action'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import ConversationOrganizer from './ConversationOrganizer.vue'
import '../projects/project.css'

const router = useRouter()
const result = shallowRef<HistoryPage>(), projects = shallowRef<ProjectSummary[]>([])
const state = ref<ConversationState>('ACTIVE'), kind = ref<ConversationKind | ''>(''), category = ref(''), projectId = ref(''), search = ref(''), query = ref('')
const page = ref(1), loading = ref(false), busy = ref(false), error = ref(''), target = shallowRef<HistoryItem>()
const states = { ACTIVE: '当前对话', ARCHIVED: '已归档', DELETED: '已删除' }
const kinds = { GENERAL: '普通对话', CONTRACT_DRAFT: '合同录入对话', CONTRACT_FOLLOW_UP: '履约跟进对话' }
let sequence = 0
const selectedProjectName = (id: string | null) => id ? projects.value.find(p => p.id === id)?.name || '项目暂不可访问' : '未归属项目'
const rows = computed(() => result.value?.items ?? [])
async function load() {
  const current = ++sequence; loading.value = true; error.value = ''
  result.value = undefined
  try {
    const data = await loadConversationHistory({ state: state.value, kind: kind.value || undefined,
      category: category.value || undefined, projectId: projectId.value || undefined, query: query.value, offset: (page.value - 1) * 50 })
    if (current === sequence) result.value = data
  } catch (failure) { if (current === sequence) error.value = errorMessage(failure) }
  finally { if (current === sequence) loading.value = false }
}
watch(search, (value, _, cleanup) => { const timer = setTimeout(() => { query.value = value.trim() }, 250); cleanup(() => clearTimeout(timer)) })
watch([state, kind, category, projectId, query], () => { if (page.value === 1) void load(); else page.value = 1 })
watch(page, load)
watch(organizationRevision, () => { if (!busy.value) void load() })
onMounted(async () => {
  await load()
  try { if (viewer.value && canReadProjects(viewer.value)) projects.value = await loadProjects() } catch (failure) { error.value = errorMessage(failure) }
})
async function changeState(item: HistoryItem, next: ConversationState) {
  if (busy.value || loading.value) return
  if (next === 'DELETED') {
    try { await confirmAction('从当前历史移到已删除，可在已删除列表恢复。', '删除“' + item.subject.title + '”', { type: 'warning', confirmButtonText: '删除' }) } catch { return }
  }
  busy.value = true; error.value = ''
  try {
    const entry = item.organization
    await saveConversationOrganization(item.subject.kind, item.subject.id, {
      version: entry.version, category: entry.category, projectId: entry.projectId, state: next,
    })
    await load()
    if (result.value && !result.value.items.length && page.value > 1) page.value--
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
async function open(item: HistoryItem) {
  if (item.subject.kind === 'GENERAL') await router.push({ name: 'general-chat', params: { id: item.subject.id } })
  else if (item.subject.kind === 'CONTRACT_DRAFT') await router.push(contractLocation('agent', { draft: item.subject.id }))
  else await router.push({ name: 'contract-follow-up-chat', params: { contractId: item.subject.id } })
}
</script>

<template>
  <section class="project-page history-page admin-theme" aria-label="对话历史">
    <AdminPageToolbar title-id="history-title" title="会话管理" :icon="History">
      <template #actions><ElButton :loading="loading" :disabled="busy" @click="load">刷新</ElButton></template>
    </AdminPageToolbar>
    <div class="history-filters">
      <ElInput v-model="search" clearable placeholder="搜索标题或文件名" aria-label="搜索历史" />
      <ElSelect v-model="state" aria-label="历史状态" popper-class="admin-theme admin-select-menu"><ElOption v-for="(label, value) in states" :key="value" :label="label" :value="value" /></ElSelect>
      <ElSelect v-model="kind" clearable :value-on-clear="''" placeholder="全部类型" aria-label="历史类型" popper-class="admin-theme admin-select-menu"><ElOption v-for="(label, value) in kinds" :key="value" :label="label" :value="value" /></ElSelect>
      <ElSelect v-model="category" clearable :value-on-clear="''" placeholder="全部分类" aria-label="按分类筛选" popper-class="admin-theme admin-select-menu"><ElOption v-for="label in result?.categories ?? []" :key="label" :label="label" :value="label" /></ElSelect>
      <ElSelect v-model="projectId" filterable clearable :value-on-clear="''" placeholder="全部项目" aria-label="按项目筛选" popper-class="admin-theme admin-select-menu"><ElOption v-for="project in projects" :key="project.id" :label="project.name" :value="project.id" /></ElSelect>
    </div>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <table v-if="rows.length" class="history-records" aria-label="对话历史">
      <thead><tr><th scope="col">对话</th><th scope="col">分类</th><th scope="col">项目</th><th scope="col">操作</th></tr></thead>
      <tbody><tr v-for="row in rows" :key="row.subject.kind + row.subject.id">
        <td class="history-identity">
          <button v-if="state !== 'DELETED'" type="button" class="history-title" @click="open(row)">{{ row.subject.title }}</button>
          <strong v-else>{{ row.subject.title }}</strong><small class="history-row-detail">{{ row.subject.detail }}</small>
        </td>
        <td><span class="compact-label" aria-hidden="true">分类</span><ElTag v-if="row.organization.category" effect="plain">{{ row.organization.category }}</ElTag><span v-else class="history-muted">未分类</span></td>
        <td><span class="compact-label" aria-hidden="true">项目</span>{{ selectedProjectName(row.organization.projectId) }}</td>
        <td><div class="history-actions">
          <template v-if="state !== 'DELETED'">
            <ElButton link :disabled="busy" @click="target = row">整理</ElButton>
            <ElButton link :disabled="busy" @click="changeState(row, state === 'ARCHIVED' ? 'ACTIVE' : 'ARCHIVED')">{{ state === 'ARCHIVED' ? '移回当前' : '归档' }}</ElButton>
            <ElButton type="danger" link :disabled="busy" @click="changeState(row, 'DELETED')">删除</ElButton>
          </template>
          <ElButton v-else link type="primary" :disabled="busy" @click="changeState(row, 'ACTIVE')">恢复</ElButton>
        </div></td>
      </tr></tbody>
    </table>
    <p v-else class="history-empty" role="status">{{ loading ? '正在读取对话…' : error && !result ? '未能读取对话，请刷新重试' : '没有符合条件的对话' }}</p>
    <div class="project-pagination"><span v-if="result">共 {{ result.total }} 条 · 第 {{ page }} 页</span><ElButton :disabled="page <= 1 || loading" @click="page--">上一页</ElButton><ElButton :disabled="!result?.hasMore || loading" @click="page++">下一页</ElButton></div>
    <ConversationOrganizer v-if="target" :key="target.subject.kind + target.subject.id" :kind="target.subject.kind" :subject-id="target.subject.id" :title="target.subject.title" :categories="result?.categories" @close="target = undefined" @saved="target = undefined" />
  </section>
</template>

<style scoped>
.history-filters { display: flex; flex-wrap: wrap; gap: var(--space-2); margin-bottom: var(--space-4); }
.history-filters .el-input { flex: 2 1 240px; }
.history-filters .el-select { flex: 1 1 140px; min-width: 0; }
.history-row-detail { display: block; color: var(--muted); font-size: 12px; }
.history-muted { color: var(--muted); }
.history-records { width: 100%; border-spacing: 0; table-layout: fixed; text-align: left; }
.history-records th { background: var(--surface-canvas); color: var(--muted); font-size: 12px; font-weight: 500; }
.history-records th, .history-records td { padding: 10px 12px; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.history-records th:first-child { width: 36%; }
.history-records th:last-child { width: 174px; }
.history-records td { font-size: 13px; }
.history-records .history-title { justify-content: flex-start; padding: 2px 0; text-align: left; color: var(--brand); font-weight: 600; }
.history-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.history-actions .el-button { margin: 0; }
.compact-label { display: none; }
.history-page .history-empty { padding: 26px 12px; text-align: center; border-block: 1px solid var(--line); color: var(--muted); }
@container project-workspace (max-width: 740px) {
  .history-records { display: block; border-top: 1px solid var(--line); }
  .history-records thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  .history-records tbody { display: block; }
  .history-records tbody tr { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 3fr); gap: 6px 14px; padding: 12px 4px; border-bottom: 1px solid var(--line); }
  .history-records td { min-width: 0; padding: 0; border: 0; }
  .history-identity, .history-records td:last-child { grid-column: 1 / -1; }
  .compact-label { display: block; margin-bottom: 2px; font-size: 12px; color: var(--muted); }
  .history-actions .el-button { min-height: 30px; }
}
</style>
