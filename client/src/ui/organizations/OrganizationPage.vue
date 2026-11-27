<script setup lang="ts">
import AdminPage from '../primitives/AdminPage.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { Document, Download, EditPen, Folder, FolderOpened, OfficeBuilding, Plus, RefreshRight, Search, User } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElEmpty, ElIcon, ElInput, ElMessage, ElTag, ElTree, vLoading } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import type { Organization } from '../../api/contracts'
import { normalizeSearch } from '../../application/directory'
import { canCreateChild, canCreateRoot, departmentTree, managerCandidates, parentCandidates } from '../../application/organizations'
import { viewer } from '../../application/session'
import { useDirectory } from '../../application/use-directory'
import DepartmentEditor from './DepartmentEditor.vue'
import TemplateImport from './TemplateImport.vue'
import './organization.css'

const { snapshot, loading, error, refresh } = useDirectory()
const departments = computed(() => snapshot.value?.organizations ?? [])
const byId = computed(() => new Map(departments.value.map(department => [department.id, department])))
const nodes = computed(() => departmentTree(departments.value))
const selectedId = ref<string>()
const selected = computed(() => selectedId.value ? byId.value.get(selectedId.value) : undefined)
const tree = ref<InstanceType<typeof ElTree>>()
const search = ref('')
const managers = computed(() => managerCandidates(snapshot.value?.people ?? []))
const rootAllowed = computed(() => !!viewer.value && canCreateRoot(viewer.value))
const importParents = computed(() => parentCandidates(departments.value))
const canCreate = computed(() => !!snapshot.value && (rootAllowed.value || importParents.value.length > 0))
const editor = ref<{ department?: Organization; parentId: string | null }>()
const importOpen = ref(false)
const importParentId = ref<string | null>(null)
const editorParents = computed(() => parentCandidates(departments.value, editor.value?.department))
const managerName = computed(() => {
  if (!selected.value) return ''
  return selected.value.managerDisplayName || (selected.value.managerAssigned ? '已设置，当前账号无法查看' : '未设置')
})

watch(departments, () => {
  if (!selected.value) selectedId.value = nodes.value[0]?.id
})
watch([search, nodes], () => { tree.value?.filter(search.value) }, { flush: 'post' })

const matchesSearch: NonNullable<InstanceType<typeof ElTree>['$props']['filterNodeMethod']> = (query: string, department) => {
  const term = normalizeSearch(query)
  return !term || normalizeSearch(`${department.displayName} ${department.id}`).includes(term)
}

function defaultParent() {
  if (rootAllowed.value) return null
  if (selected.value && canCreateChild(selected.value)) return selected.value.id
  return importParents.value[0]?.id ?? null
}

function openImport() {
  importParentId.value = defaultParent()
  importOpen.value = true
}

async function reloadAfterWrite(id: string) {
  search.value = ''
  await refresh()
  if (byId.value.has(id)) {
    selectedId.value = id
    await nextTick()
    tree.value?.setCurrentKey(id, true)
  }
}

async function savedDepartment(id: string) {
  editor.value = undefined
  ElMessage.success('部门已保存')
  await reloadAfterWrite(id)
}

async function closeImport(id?: string) {
  importOpen.value = false
  if (id) await reloadAfterWrite(id)
}

async function savedTemplate(id: string) {
  ElMessage.success('模板已导入')
  await closeImport(id)
}

onMounted(refresh)
</script>

<template>
  <AdminPage aria-labelledby="organization-title">
      <AdminPageToolbar title-id="organization-title" title="组织架构" :icon="OfficeBuilding">
        <template #filters>
          <div class="admin-filters" role="search" aria-label="筛选部门">
            <ElInput v-model="search" class="admin-search" :prefix-icon="Search" clearable placeholder="搜索部门名称或编号" aria-label="搜索部门" />
          </div>
        </template>
        <template #actions>
          <ElButton class="admin-action" :icon="RefreshRight" plain :loading="loading" @click="refresh">刷新</ElButton>
          <ElButton v-if="canCreate" class="admin-action" :icon="Download" plain :disabled="loading" @click="openImport">导入模板</ElButton>
          <ElButton v-if="canCreate" class="admin-action" :icon="Plus" :disabled="loading" type="primary"
            @click="editor = { parentId: defaultParent() }">新增部门</ElButton>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
      <div class="org-layout" v-loading="loading">
        <aside class="org-tree-panel" aria-label="部门树">
          <ElTree ref="tree" :data="nodes" :props="{ label: 'displayName', children: 'children' }"
            node-key="id" :current-node-key="selectedId" :filter-node-method="matchesSearch"
            default-expand-all highlight-current :expand-on-click-node="false"
            :empty-text="search ? '没有匹配的部门' : '暂无部门'" @node-click="(department: Organization) => selectedId = department.id">
            <template #default="{ node, data }">
              <span class="org-tree-item">
                <ElIcon class="org-tree-icon" aria-hidden="true">
                  <component :is="node.level === 1 ? OfficeBuilding : node.expanded && !node.isLeaf ? FolderOpened : Folder" />
                </ElIcon>
                <span class="org-tree-label">{{ data.displayName }}</span>
              </span>
            </template>
          </ElTree>
        </aside>

        <article class="org-detail" aria-label="部门详情">
          <template v-if="selected">
            <header class="org-detail-header">
              <h2 class="org-heading-icon"><ElIcon aria-hidden="true"><OfficeBuilding /></ElIcon>{{ selected.displayName }}</h2>
              <div class="admin-toolbar-actions">
                <ElButton v-if="canCreateChild(selected)" class="admin-action" :icon="Plus" plain :disabled="loading"
                  @click="editor = { parentId: selected.id }">新增下级</ElButton>
                <ElButton v-if="selected.actions.includes('organization.edit')" class="admin-action" :icon="EditPen" :disabled="loading"
                  type="primary" plain @click="editor = { department: selected, parentId: selected.parentOrganizationId }">编辑部门</ElButton>
              </div>
            </header>
            <dl class="org-facts">
              <div>
                <dt class="org-heading-icon"><ElIcon aria-hidden="true"><Folder /></ElIcon>上级部门</dt>
                <dd>
                  <ElButton v-if="selected.parentOrganizationId && byId.has(selected.parentOrganizationId)" class="admin-row-action" link type="primary"
                    @click="search = ''; selectedId = selected.parentOrganizationId ?? undefined">
                    {{ byId.get(selected.parentOrganizationId)?.displayName }}
                  </ElButton>
                  <span v-else>{{ selected.parentOrganizationId ? '暂无可显示的上级部门' : '顶级部门' }}</span>
                </dd>
              </div>
              <div>
                <dt class="org-heading-icon"><ElIcon aria-hidden="true"><User /></ElIcon>负责人</dt>
                <dd>{{ managerName }} <ElTag v-if="selected.managerAvailable === false" size="small" type="warning" effect="plain">当前不可任职</ElTag></dd>
              </div>
            </dl>
            <div class="org-responsibilities">
              <h3 class="org-heading-icon"><ElIcon aria-hidden="true"><Document /></ElIcon>部门职责</h3>
              <p v-if="selected.responsibilities">{{ selected.responsibilities }}</p>
              <p v-else class="org-field-hint">暂无可显示的职责。</p>
            </div>
          </template>
          <ElEmpty v-else-if="!loading && !error" :description="departments.length ? '从部门树选择部门' : '暂无部门'" />
        </article>
      </div>
    <template #overlays>

    <DepartmentEditor v-if="editor" :department="editor.department" :initial-parent="editor.parentId" :parents="editorParents"
      :allow-root="rootAllowed" :managers="managers" :organizations="departments" @close="editor = undefined" @saved="savedDepartment" />
    <TemplateImport v-if="importOpen" :initial-parent="importParentId" :parents="importParents" :allow-root="rootAllowed"
      :managers="managers" :organizations="departments" @close="closeImport" @saved="savedTemplate" />
  </template>
  </AdminPage>
</template>
