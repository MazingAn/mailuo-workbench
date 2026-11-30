<script setup lang="ts">
import AdminPage from '../primitives/AdminPage.vue'
import AdminDialog from '../primitives/AdminDialog.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { Check, EditPen, OfficeBuilding, Plus, Postcard, RefreshRight, Search } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElIcon, ElInput, ElMessage, ElOption, ElSelect, ElTable, ElTableColumn, vLoading } from 'element-plus'
import type { TableInstance } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import type { PositionInput } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { normalizeSearch } from '../../application/directory'
import { canCreatePosition, canEditPosition, savePosition } from '../../application/positions'
import { useDirectory } from '../../application/use-directory'
import { adminTableTooltip } from '../admin-theme'
import AdminPagination from '../AdminPagination.vue'
import PositionWorkbenchEditor from './PositionWorkbenchEditor.vue'

const { snapshot, loading, error, refresh } = useDirectory()
const departments = computed(() => snapshot.value?.organizations ?? [])
const byDepartment = computed(() => new Map(departments.value.map(dept => [dept.id, dept])))
const editableDepartments = computed(() => departments.value.filter(canCreatePosition))
const search = ref('')
const department = ref('')
const page = ref(1)
const pageSize = ref(20)
const table = ref<TableInstance>()
const dialog = ref<'create' | 'edit'>()
const draft = reactive<PositionInput>({ id: '', displayName: '', organizationId: '' })
const saving = ref(false)
const workbenchId = ref('')
const formError = ref('')

function departmentName(id: string) {
  return byDepartment.value.get(id)?.displayName ?? id
}

function departmentPath(id: string) {
  const names: string[] = []
  const visited = new Set<string>()
  let current: string | null = id
  while (current && !visited.has(current)) {
    visited.add(current)
    names.unshift(departmentName(current))
    current = byDepartment.value.get(current)?.parentOrganizationId ?? null
  }
  return names.join(' / ')
}

const departmentPaths = computed(() => new Map(departments.value.map(dept => [dept.id, departmentPath(dept.id)])))
const editableIds = computed(() => new Set((snapshot.value?.positions ?? []).filter(canEditPosition).map(position => position.id)))
const filtered = computed(() => {
  const term = normalizeSearch(search.value)
  return (snapshot.value?.positions ?? []).filter(position =>
    (!department.value || position.organizationId === department.value) && normalizeSearch(position.displayName).includes(term))
})
const pageRows = computed(() => filtered.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value))
watch([search, department, pageSize], () => { page.value = 1 })
watch(filtered, rows => { page.value = Math.min(page.value, Math.max(1, Math.ceil(rows.length / pageSize.value))) })
watch(pageRows, () => table.value?.setScrollTop(0), { flush: 'post' })

function openCreate() {
  const selected = editableDepartments.value.find(org => org.id === department.value)
  const onlyDepartment = editableDepartments.value.length === 1 ? editableDepartments.value[0].id : ''
  Object.assign(draft, { id: '', displayName: '', organizationId: selected?.id ?? onlyDepartment })
  formError.value = ''
  dialog.value = 'create'
}

function openEdit(id: string) {
  const position = snapshot.value?.positions.find(item => item.id === id)
  if (!position || !canEditPosition(position)) return
  Object.assign(draft, { id: position.id, displayName: position.displayName, organizationId: position.organizationId })
  formError.value = ''
  dialog.value = 'edit'
}

async function submit() {
  if (saving.value || !dialog.value) return
  saving.value = true
  formError.value = ''
  try {
    const editing = dialog.value === 'edit'
    await savePosition(draft, editing)
    dialog.value = undefined
    ElMessage.success(editing ? '岗位已更新' : '岗位已新增')
    await refresh()
  } catch (failure) { formError.value = errorMessage(failure) }
  finally { saving.value = false }
}

onMounted(refresh)
</script>

<template>
  <AdminPage aria-labelledby="positions-title">
      <AdminPageToolbar title-id="positions-title" title="岗位管理" :icon="Postcard">
        <template #filters>
          <div class="admin-filters" role="search" aria-label="筛选岗位">
            <ElInput v-model="search" class="admin-search" :prefix-icon="Search" clearable placeholder="搜索岗位名称" aria-label="搜索岗位名称" />
            <ElSelect v-model="department" class="admin-department" popper-class="admin-theme admin-select-menu"
              clearable filterable placeholder="全部部门" aria-label="按部门筛选">
              <template #prefix><ElIcon aria-hidden="true"><OfficeBuilding /></ElIcon></template>
              <ElOption v-for="org in departments" :key="org.id" :value="org.id" :label="departmentPaths.get(org.id) ?? org.displayName" />
            </ElSelect>
          </div>
        </template>
        <template #actions>
          <ElButton class="admin-action" :icon="RefreshRight" plain :loading="loading" :disabled="saving" @click="refresh">刷新</ElButton>
          <ElButton v-if="editableDepartments.length" class="admin-action" type="primary" :icon="Plus" :disabled="loading || saving" @click="openCreate">
            新增岗位
          </ElButton>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
      <div class="table-frame admin-table-frame">
        <ElTable ref="table" v-loading="loading" class="admin-table" :data="pageRows" row-key="id" height="100%" table-layout="fixed"
          tooltip-effect="light" :tooltip-options="adminTableTooltip"
          :empty-text="search.trim() || department ? '暂无匹配的岗位' : '暂无岗位'">
          <ElTableColumn prop="displayName" label="岗位名称" min-width="150" show-overflow-tooltip>
            <template #default="{ row }"><span class="admin-name">{{ row.displayName }}</span></template>
          </ElTableColumn>
          <ElTableColumn prop="id" label="岗位编号" width="110" show-overflow-tooltip>
            <template #default="{ row }"><span class="admin-code">{{ row.id }}</span></template>
          </ElTableColumn>
          <ElTableColumn label="所属部门" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ departmentPaths.get(row.organizationId) ?? row.organizationId }}</template>
          </ElTableColumn>
          <ElTableColumn v-if="editableIds.size" label="操作" width="200" align="right">
            <template #default="{ row }">
              <ElButton v-if="editableIds.has(row.id)" class="admin-row-action" link type="primary"
                :aria-label="`配置工作台 ${row.displayName}`" @click="workbenchId = row.id">配置工作台</ElButton>
              <ElButton v-if="editableIds.has(row.id)" class="admin-row-action" link type="primary" :icon="EditPen"
                :aria-label="`编辑岗位 ${row.displayName}`" :disabled="loading || saving" @click="openEdit(row.id)">编辑</ElButton>
            </template>
          </ElTableColumn>
        </ElTable>
      </div>
      <AdminPagination v-model:page="page" v-model:page-size="pageSize" :total="filtered.length" />
    <template #overlays>
    <PositionWorkbenchEditor v-if="workbenchId" :key="workbenchId" :position-id="workbenchId" @close="workbenchId = ''" />

    <AdminDialog v-if="dialog" class="admin-theme admin-dialog" modal-class="admin-dialog-overlay"
      :model-value="true" :title="dialog === 'edit' ? '编辑岗位' : '新增岗位'"
      width="min(440px, calc(100% - 32px))" align-center append-to-body :show-close="!saving" :close-on-click-modal="false"
      :close-on-press-escape="!saving" @close="dialog = undefined">
      <template #header="{ titleId, titleClass }">
        <h2 :id="titleId" :class="titleClass" class="admin-modal-heading">
          <ElIcon class="admin-symbol" aria-hidden="true"><component :is="dialog === 'edit' ? EditPen : Plus" /></ElIcon>
          {{ dialog === 'edit' ? '编辑岗位' : '新增岗位' }}
        </h2>
      </template>
      <ElAlert v-if="formError" class="admin-form-error" type="error" :title="formError" :closable="false" show-icon />
      <ElForm class="admin-form" label-position="top" :disabled="saving" @submit.prevent="submit">
        <ElFormItem label="岗位名称" for="position-name" required>
          <ElInput id="position-name" v-model="draft.displayName" placeholder="例如 销售主管" />
        </ElFormItem>
        <ElFormItem label="岗位编号" for="position-id" required>
          <ElInput id="position-id" v-model="draft.id" :disabled="dialog === 'edit'" />
        </ElFormItem>
        <ElFormItem label="所属部门" for="position-department" required>
          <ElSelect id="position-department" v-model="draft.organizationId" popper-class="admin-theme admin-select-menu" filterable placeholder="选择部门">
            <template #prefix><ElIcon aria-hidden="true"><OfficeBuilding /></ElIcon></template>
            <ElOption v-for="org in editableDepartments" :key="org.id" :value="org.id" :label="departmentPaths.get(org.id) ?? org.displayName" />
          </ElSelect>
        </ElFormItem>
        <div class="admin-form-actions">
          <ElButton class="admin-action" plain @click="dialog = undefined">取消</ElButton>
          <ElButton class="admin-action" type="primary" native-type="submit" :icon="Check" :loading="saving"
            :disabled="!draft.displayName.trim() || !draft.id.trim() || !draft.organizationId">保存岗位</ElButton>
        </div>
      </ElForm>
    </AdminDialog>
  </template>
  </AdminPage>
</template>

