<script setup lang="ts">
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Upload, ArrowRight, OfficeBuilding, Plus, Postcard, RefreshRight, Search, User } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElIcon, ElInput, ElMessage, ElOption, ElSelect, ElTable, ElTableColumn, vLoading } from 'element-plus'
import type { TableInstance } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import { appointmentOptions, canManageDirectory, currentPositionsByPerson, normalizeSearch } from '../application/directory'
import { canChooseNoDepartment, employmentLabels, profileDepartments, profileEditable } from '../application/employees'
import { viewer } from '../application/session'
import { useDirectory } from '../application/use-directory'
import { adminTableTooltip } from './admin-theme'
import AdminPagination from './AdminPagination.vue'
import EmployeeDetail from './employees/EmployeeDetail.vue'
import ProfileEditor from './employees/ProfileEditor.vue'
import EmployeeImportDialog from './employees/EmployeeImportDialog.vue'
import './employees/employees.css'

const router = useRouter()
const { snapshot, loading, error, refresh } = useDirectory()
const search = ref('')
const department = ref('')
const page = ref(1)
const pageSize = ref(20)
const table = ref<TableInstance>()
const tableFrame = ref<HTMLElement>()
const compact = ref(false)
let tableObserver: ResizeObserver | undefined
const profileVisible = computed(() => viewer.value?.permissions.some(permission => ['directory.manage', 'directory.read'].includes(permission)))
const organizations = computed(() => new Map(snapshot.value?.organizations.map(org => [org.id, org.displayName]) ?? []))
const currentPositions = computed(() => snapshot.value ? currentPositionsByPerson(snapshot.value) : new Map<string, string[]>())
const selectedId = ref<string>()
const selected = computed(() => snapshot.value?.people.find(employee => employee.id === selectedId.value))
const editor = ref<'create' | 'edit'>()
const importing = ref(false)
const editing = computed(() => editor.value === 'edit' ? selected.value : undefined)
const departmentOptions = computed(() => profileDepartments(snapshot.value?.organizations ?? [], editing.value))
const allowUnassigned = computed(() => !!viewer.value && canChooseNoDepartment(viewer.value, editing.value))
const canCreate = computed(() => viewer.value && canManageDirectory(viewer.value) && !!snapshot.value
  && (canChooseNoDepartment(viewer.value) || profileDepartments(snapshot.value.organizations).length > 0))
const canAppoint = computed(() => {
  if (!viewer.value || !canManageDirectory(viewer.value) || !snapshot.value) return false
  const options = appointmentOptions(snapshot.value)
  return options.positions.length > 0 && options.people.length > 0
})
const people = computed(() => {
  const keyword = normalizeSearch(search.value)
  return (snapshot.value?.people ?? []).filter(person =>
    (!department.value || person.profile?.homeOrganizationId === department.value)
    && (!keyword || [person.id, person.displayName, person.username ?? ''].some(value => normalizeSearch(value).includes(keyword))))
})
const pageRows = computed(() => people.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value))
watch([search, department, pageSize], () => { page.value = 1 })
watch(people, rows => { page.value = Math.min(page.value, Math.max(1, Math.ceil(rows.length / pageSize.value))) })
watch(pageRows, () => table.value?.setScrollTop(0), { flush: 'post' })

function orgName(organizationId?: string | null) {
  return (organizationId && organizations.value.get(organizationId)) || '—'
}

function employeeInitial(name: string) {
  return Array.from(name.trim())[0]?.toLocaleUpperCase() || '·'
}

async function changed(message?: string) {
  if (message) ElMessage.success(message)
  await refresh()
}

async function savedProfile(id: string) {
  const created = editor.value === 'create'
  editor.value = undefined
  if (created) { search.value = ''; department.value = '' }
  await changed(created ? '员工档案已创建' : '员工档案已更新')
  if (snapshot.value?.people.some(employee => employee.id === id)) selectedId.value = id
}
onMounted(() => {
  if (tableFrame.value) {
    compact.value = tableFrame.value.clientWidth < 680
    tableObserver = new ResizeObserver(([entry]) => { compact.value = entry.contentRect.width < 680 })
    tableObserver.observe(tableFrame.value)
  }
  void refresh()
})
onBeforeUnmount(() => tableObserver?.disconnect())
</script>

<template>
  <AdminPage aria-labelledby="employees-title">
      <AdminPageToolbar title-id="employees-title" :title="profileVisible ? '员工管理' : '员工账号目录'" :icon="User" :count="snapshot?.people.length">
        <template #filters>
          <div class="admin-filters" role="search" aria-label="筛选员工">
            <ElInput v-model="search" class="admin-search" :prefix-icon="Search" clearable placeholder="姓名、员工编号或登录名" aria-label="搜索员工" />
            <ElSelect v-if="profileVisible" v-model="department" :empty-values="[null, undefined, '']" class="admin-department" popper-class="admin-theme admin-select-menu"
              clearable filterable placeholder="全部部门" aria-label="筛选部门">
              <template #prefix><ElIcon aria-hidden="true"><OfficeBuilding /></ElIcon></template>
              <ElOption v-for="org in snapshot?.organizations ?? []" :key="org.id" :label="org.displayName" :value="org.id" />
            </ElSelect>
          </div>
          <span class="mw-result-count">{{ people.length }} 位员工</span>
        </template>
        <template #filter-actions>
          <ElButton v-if="canCreate" class="admin-action" :icon="Upload" text :disabled="loading" @click="importing = true">导入</ElButton>
          <ElButton v-if="canAppoint" class="admin-action employee-appoint" :icon="Postcard" text :disabled="loading" @click="router.push({ name: 'appointment-new' })">新增任职</ElButton>
          <ElButton class="employee-refresh" :icon="RefreshRight" text :loading="loading" aria-label="刷新员工" @click="refresh" />
        </template>
        <template #actions>

          <ElButton v-if="canCreate" class="admin-action" :icon="Plus" :disabled="loading" type="primary" @click="editor = 'create'">新建档案</ElButton>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
      <div ref="tableFrame" class="table-frame admin-table-frame">
        <ElTable ref="table" v-loading="loading" class="admin-table employee-table" :class="{ 'employee-table--compact': compact }" :data="pageRows" row-key="id" height="100%"
          empty-text="暂无匹配的员工" table-layout="fixed" tooltip-effect="light" :tooltip-options="adminTableTooltip">
          <ElTableColumn prop="displayName" label="员工" :min-width="compact ? 90 : 130" :show-overflow-tooltip="!compact">
            <template #default="{ row }">
              <span class="employee-cell employee-identity">
                <span v-if="!compact" class="employee-initial" aria-hidden="true">{{ employeeInitial(row.displayName) }}</span>
                <span class="employee-cell-label admin-name">{{ row.displayName }}</span>
              </span>
              <small v-if="compact" class="employee-compact-detail">编号 {{ row.id }}</small>
            </template>
          </ElTableColumn>
          <ElTableColumn v-if="!compact" prop="id" label="员工编号" width="82" show-overflow-tooltip>
            <template #default="{ row }"><span class="admin-code">{{ row.id }}</span></template>
          </ElTableColumn>
          <ElTableColumn v-if="profileVisible" label="部门与岗位" :min-width="compact ? 88 : 160" :show-overflow-tooltip="!compact">
            <template #default="{ row }">
              <div class="employee-department-position"><span>{{ orgName(row.profile?.homeOrganizationId) }}</span>
                <small>{{ currentPositions.get(row.id)?.join('、') || '未分配岗位' }}</small></div>
              <small v-if="compact && row.profile?.employmentStatus" class="employee-compact-detail">{{ employmentLabels[row.profile.employmentStatus as keyof typeof employmentLabels] }}</small>
            </template>
          </ElTableColumn>
          <ElTableColumn label="登录账号" :min-width="compact ? 104 : 120" :show-overflow-tooltip="!compact">
            <template #default="{ row }">
              <span v-if="row.username" class="employee-cell">
                <span class="employee-cell-label">{{ row.username }}</span>
                <span v-if="!row.enabled" class="employee-account-state">已停用</span>
              </span>
              <span v-else class="employee-cell employee-cell-muted"><ElIcon aria-hidden="true"><User /></ElIcon>未开户</span>
            </template>
          </ElTableColumn>
          <ElTableColumn v-if="profileVisible && !compact" label="状态" width="80">
            <template #default="{ row }"><span v-if="row.profile?.employmentStatus" class="mw-employee-status" :class="{ 'is-left': row.profile.employmentStatus === 'LEFT' }">{{ employmentLabels[row.profile.employmentStatus as keyof typeof employmentLabels] ?? '—' }}</span><span v-else>—</span></template>
          </ElTableColumn>
          <ElTableColumn label="操作" :width="compact ? 64 : 94" align="right" :fixed="compact ? false : 'right'">
            <template #default="{ row }">
              <ElButton class="admin-row-action" link type="primary" :icon="ArrowRight" :aria-label="`查看员工 ${row.displayName} 的详情`"
                @click="selectedId = row.id">详情</ElButton>
            </template>
          </ElTableColumn>
        </ElTable>
      </div>
      <AdminPagination v-model:page="page" v-model:page-size="pageSize" :total="people.length" />
    <template #overlays>
    <EmployeeDetail v-if="selected && snapshot" :key="selected.id" :employee="selected" :snapshot="snapshot" :loading="loading" :editing-profile="editor === 'edit'"
      @close="selectedId = undefined" @edit="editor = 'edit'" @changed="changed" />
    <EmployeeImportDialog v-if="importing" :departments="profileDepartments(snapshot?.organizations ?? [])" :allow-unassigned="!!viewer && canChooseNoDepartment(viewer)" @close="importing = false" @imported="refresh" />
    <ProfileEditor v-if="editor === 'create' || (editing && profileEditable(editing))" :employee="editing"
      :departments="departmentOptions" :allow-unassigned="allowUnassigned" @close="editor = undefined" @saved="savedProfile" />
  </template>
  </AdminPage>
</template>
