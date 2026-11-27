<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { History } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTable, ElTableColumn, ElTag, vLoading } from 'element-plus'
import type { ConversationKind, ConversationState, HistoryItem, HistoryPage } from '../../api/conversation-organization'
import type { ProjectSummary } from '../../api/projects'
import { loadConversationHistory, readConversationOrganization, saveConversationOrganization } from '../../application/conversation-organization'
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
onMounted(async () => {
  await load()
  try { if (viewer.value && canReadProjects(viewer.value)) projects.value = await loadProjects() } catch (failure) { error.value = errorMessage(failure) }
})
async function changeState(item: HistoryItem, next: ConversationState) {
  if (busy.value) return
  if (next === 'DELETED') {
    try { await confirmAction('从当前历史移到已删除，可在已删除列表恢复。', '删除“' + item.subject.title + '”', { type: 'warning', confirmButtonText: '删除' }) } catch { return }
  }
  busy.value = true; error.value = ''
  try {
    const entry = await readConversationOrganization(item.subject.kind, item.subject.id)
    await saveConversationOrganization(item.subject.kind, item.subject.id, {
      version: entry.version, category: entry.category, projectId: entry.projectId, state: next,
    })
    await load()
    if (!result.value?.items.length && page.value > 1) page.value--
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
    <ElTable v-loading="loading" class="admin-table" :data="rows" :row-key="(row: HistoryItem) => row.subject.kind + row.subject.id" empty-text="没有符合条件的对话">
      <ElTableColumn label="对话历史" min-width="240"><template #default="{ row }"><ElButton v-if="state !== 'DELETED'" link type="primary" @click="open(row as HistoryItem)">{{ row.subject.title }}</ElButton><span v-else>{{ row.subject.title }}</span><small class="history-row-detail">{{ row.subject.detail }}</small></template></ElTableColumn>
      <ElTableColumn label="分类" min-width="120"><template #default="{ row }"><ElTag v-if="row.organization.category" effect="plain">{{ row.organization.category }}</ElTag><span v-else class="history-muted">未分类</span></template></ElTableColumn>
      <ElTableColumn label="项目" min-width="180"><template #default="{ row }">{{ selectedProjectName(row.organization.projectId) }}</template></ElTableColumn>
      <ElTableColumn label="操作" width="230" fixed="right"><template #default="{ row }">
        <template v-if="state !== 'DELETED'"><ElButton link :disabled="busy" @click="target = row as HistoryItem">整理</ElButton><ElButton link :disabled="busy" @click="changeState(row as HistoryItem, state === 'ARCHIVED' ? 'ACTIVE' : 'ARCHIVED')">{{ state === 'ARCHIVED' ? '移回当前' : '归档' }}</ElButton><ElButton type="danger" link :disabled="busy" @click="changeState(row as HistoryItem, 'DELETED')">删除</ElButton></template>
        <ElButton v-else link type="primary" :disabled="busy" @click="changeState(row as HistoryItem, 'ACTIVE')">恢复</ElButton>
      </template></ElTableColumn>
    </ElTable>
    <div class="project-pagination"><span>共 {{ result?.total ?? 0 }} 条 · 第 {{ page }} 页</span><ElButton :disabled="page <= 1 || loading" @click="page--">上一页</ElButton><ElButton :disabled="!result?.hasMore || loading" @click="page++">下一页</ElButton></div>
    <ConversationOrganizer v-if="target" :key="target.subject.kind + target.subject.id" :kind="target.subject.kind" :subject-id="target.subject.id" :title="target.subject.title" :categories="result?.categories" @close="target = undefined" @saved="target = undefined; load()" />
  </section>
</template>

<style scoped>
.history-filters { display: flex; flex-wrap: wrap; gap: var(--space-2); margin-bottom: var(--space-4); }
.history-filters .el-input { flex: 2 1 240px; }
.history-filters .el-select { flex: 1 1 140px; min-width: 0; }
.history-row-detail { display: block; color: var(--muted); font-size: 12px; }
.history-muted { color: var(--muted); }
</style>
