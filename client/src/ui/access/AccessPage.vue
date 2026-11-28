<script setup lang="ts">
import { confirmAction } from '../primitives/confirm-action'
import AdminPage from '../primitives/AdminPage.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { EditPen, Lock, Plus, RefreshRight, Search, User } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElIcon, ElInput, ElMessage, ElRadioButton, ElRadioGroup, ElSelectV2, ElTable, ElTableColumn, ElTag, vLoading } from 'element-plus'
import type { TableInstance } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import type { AccessGrant, AccessRole, DirectorySnapshot } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { canManageAccess, grantScopeLabels, listGrants, loadAccessCatalog, revokeGrant } from '../../application/access'
import { appointmentLocalInput } from '../../application/appointment-time'
import { canBrowsePeople, loadDirectory, normalizeSearch } from '../../application/directory'
import { departmentTree } from '../../application/organizations'
import { restoreSession, viewer } from '../../application/session'
import { landingRoute } from '../../router'
import AdminPagination from '../AdminPagination.vue'
import { adminTableTooltip } from '../admin-theme'
import RoleEditor from './RoleEditor.vue'
import GrantEditor from './GrantEditor.vue'
import PermissionCatalog from './PermissionCatalog.vue'
import ContractPermissionCheck from './ContractPermissionCheck.vue'
import ContractContentLabels from './ContractContentLabels.vue'
import './access.css'

const router = useRouter()
const section = ref<'roles' | 'grants' | 'catalog' | 'labels' | 'verify'>('roles')
const query = ref('')
const personSelection = ref('')
const personId = computed(() => personSelection.value?.trim() ?? '')
const catalog = shallowRef<Awaited<ReturnType<typeof loadAccessCatalog>>>()
const directory = shallowRef<DirectorySnapshot>()
const grants = shallowRef<AccessGrant[]>([])
const catalogLoading = ref(false)
const directoryLoading = ref(false)
const grantLoading = ref(false)
const catalogError = ref('')
const directoryError = ref('')
const grantError = ref('')
const actionError = ref('')
const revokingId = ref('')
let grantRequest = 0

const roleDialog = ref<{ role?: AccessRole }>()
const grantDialog = ref(false)
const roles = computed(() => catalog.value?.roles ?? [])
const rolesById = computed(() => new Map(roles.value.map(role => [role.id, role])))
const enabledRoles = computed(() => roles.value.some(role => role.enabled))
const employeeOptions = computed(() => (directory.value?.people ?? []).map(person => ({
  value: person.id, label: `${person.displayName} · ${person.id}`,
})))
const personLabel = computed(() => employeeOptions.value.find(person => person.value === personId.value)?.label ?? personId.value)
const departmentOptions = computed(() => {
  const options: { value: string; label: string }[] = []
  function walk(nodes: ReturnType<typeof departmentTree>, parent: string) {
    for (const node of nodes) {
      const label = parent ? `${parent} / ${node.displayName}` : node.displayName
      options.push({ value: node.id, label })
      walk(node.children, label)
    }
  }
  walk(departmentTree(directory.value?.organizations ?? []), '')
  return options
})
const departmentNames = computed(() => new Map(departmentOptions.value.map(option => [option.value, option.label])))
const table = ref<TableInstance>()
const page = ref(1)
const pageSize = ref(20)
const visibleRoles = computed(() => {
  const key = normalizeSearch(query.value)
  return roles.value.filter(role => !key || normalizeSearch(`${role.name} ${role.id}`).includes(key))
})
const total = computed(() => section.value === 'roles' ? visibleRoles.value.length : grants.value.length)
const offset = computed(() => (page.value - 1) * pageSize.value)
const roleRows = computed(() => visibleRoles.value.slice(offset.value, offset.value + pageSize.value))
const grantRows = computed(() => grants.value.slice(offset.value, offset.value + pageSize.value))
const canGrant = computed(() => !!catalog.value && !!personId.value && enabledRoles.value && !grantError.value)
const busy = computed(() => catalogLoading.value || (section.value === 'grants' && (grantLoading.value || directoryLoading.value)))

watch([section, personId, query, pageSize], () => { page.value = 1 })
watch(total, count => { page.value = Math.min(page.value, Math.max(1, Math.ceil(count / pageSize.value))) })
watch([page, section, pageSize], () => table.value?.setScrollTop(0), { flush: 'post' })
watch(personId, id => { void refreshGrants(id) })
watch(section, mode => {
  actionError.value = ''
  if ((mode === 'grants' || mode === 'labels' || mode === 'verify') && !directory.value) void refreshDirectory()
})

async function refreshCatalog() {
  if (catalogLoading.value) return
  catalogLoading.value = true
  catalogError.value = ''
  try { catalog.value = await loadAccessCatalog() }
  catch (error) { catalog.value = undefined; catalogError.value = errorMessage(error) }
  finally { catalogLoading.value = false }
}

async function refreshDirectory() {
  if (!viewer.value || !canBrowsePeople(viewer.value)) {
    directory.value = undefined
    directoryError.value = ''
    return
  }
  if (directoryLoading.value) return
  directoryLoading.value = true
  directoryError.value = ''
  try { directory.value = await loadDirectory() }
  catch (error) { directory.value = undefined; directoryError.value = `${errorMessage(error)}。可按编号办理授权。` }
  finally { directoryLoading.value = false }
}

async function refreshGrants(id = personId.value) {
  const request = ++grantRequest
  grants.value = []
  grantError.value = ''
  actionError.value = ''
  grantLoading.value = !!id
  if (!id) return
  try {
    const result = await listGrants(id)
    if (request === grantRequest) grants.value = result
  } catch (error) {
    if (request === grantRequest) grantError.value = errorMessage(error)
  } finally {
    if (request === grantRequest) grantLoading.value = false
  }
}

async function refresh() {
  if (section.value !== 'grants') return refreshCatalog()
  await Promise.all([refreshCatalog(), refreshDirectory(), refreshGrants()])
}

async function refreshAfterWrite() {
  await restoreSession().catch(() => undefined)
  if (viewer.value && !canManageAccess(viewer.value)) {
    catalog.value = undefined
    grants.value = []
    await router.replace(await landingRoute(viewer.value))
    return
  }
  await refresh()
}

function scopeText(grant: AccessGrant) {
  return [grantScopeLabels[grant.scope], ...grant.organizationIds.map(id => departmentNames.value.get(id) ?? id)].join(' · ')
}

function grantState(grant: AccessGrant) {
  if (grant.effectiveUntil && Date.parse(grant.effectiveUntil) <= Date.now()) return '已到期'
  return rolesById.value.get(grant.roleId)?.enabled ? '有效' : '角色不可用'
}

async function roleSaved(message: string) {
  roleDialog.value = undefined
  ElMessage.success(message)
  await refreshAfterWrite()
}

async function grantSaved(message: string) {
  grantDialog.value = false
  ElMessage.success(message)
  await refreshAfterWrite()
}

async function revoke(grant: AccessGrant) {
  if (revokingId.value || !catalog.value) return
  revokingId.value = grant.id
  actionError.value = ''
  try {
    const roleName = rolesById.value.get(grant.roleId)?.name ?? grant.roleId
    await confirmAction(`撤销 ${personLabel.value} 的「${roleName}」授权（${scopeText(grant)}）？`, '撤销角色授权', {
      type: 'warning', confirmButtonText: '撤销授权', cancelButtonText: '取消',
      customClass: 'admin-theme admin-confirm', modalClass: 'admin-dialog-overlay',
    })
    await revokeGrant(grant.id)
    ElMessage.success('授权已撤销')
    await refreshAfterWrite()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') actionError.value = errorMessage(error)
  } finally { revokingId.value = '' }
}

onMounted(refreshCatalog)
</script>

<template>
  <AdminPage class="access-page" aria-labelledby="access-title">
      <AdminPageToolbar title-id="access-title" title="权限配置" :icon="Lock">
        <template v-if="section === 'roles' || section === 'grants'" #filters>
          <div class="admin-filters" role="search" :aria-label="section === 'roles' ? '查找角色' : '查找授权员工'">
            <ElInput v-if="section === 'roles'" v-model="query" class="admin-search" :prefix-icon="Search" clearable placeholder="搜索角色名称或编码" aria-label="搜索角色" />
            <ElSelectV2 v-else v-model="personSelection" class="admin-search" :options="employeeOptions" :loading="directoryLoading"
              :disabled="!!revokingId" popper-class="admin-theme admin-select-menu" filterable clearable allow-create default-first-option
              placeholder="搜索姓名或输入员工编号" aria-label="选择授权员工">
              <template #prefix><ElIcon aria-hidden="true"><User /></ElIcon></template>
            </ElSelectV2>
          </div>
        </template>
        <template #actions>
          <ElButton v-if="section !== 'verify' && section !== 'labels'" class="admin-action" :icon="RefreshRight" plain :loading="busy" :disabled="!!revokingId" @click="refresh">刷新</ElButton>
          <ElButton v-if="section === 'roles' && catalog" class="admin-action" :icon="Plus" type="primary" :disabled="busy"
            @click="roleDialog = {}">新增角色</ElButton>
          <ElButton v-if="section === 'grants' && catalog" class="admin-action" :icon="Plus" type="primary" :disabled="busy || !canGrant || !!revokingId"
            @click="grantDialog = true">分配角色</ElButton>
        </template>
        <template #sections>
          <ElRadioGroup v-model="section" size="small" aria-label="权限配置栏目" :disabled="!!revokingId">
            <ElRadioButton value="roles">角色管理</ElRadioButton>
            <ElRadioButton value="grants">员工授权</ElRadioButton>
            <ElRadioButton value="catalog">权限目录</ElRadioButton>
            <ElRadioButton value="labels">合同内容标签</ElRadioButton>
            <ElRadioButton value="verify">合同权限验证</ElRadioButton>
          </ElRadioGroup>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="catalogError" class="admin-load-error" type="error" :title="catalogError" :closable="false" show-icon />
      <ElAlert v-if="(section === 'grants' || section === 'labels' || section === 'verify') && directoryError" class="admin-load-error"
        type="warning" :title="directoryError" :closable="false" show-icon />
      <ElAlert v-if="section === 'grants' && (grantError || actionError)" class="admin-load-error" type="error"
        :title="grantError || actionError" :closable="false" show-icon />
      <div v-if="section === 'catalog'" class="access-catalog-page" v-loading="catalogLoading">
        <PermissionCatalog v-if="catalog" :actions="catalog.actions" :modules="catalog.modules" />
      </div>
      <template v-else-if="section === 'labels' || section === 'verify'">
        <KeepAlive>
          <ContractPermissionCheck v-if="section === 'verify'" :employees="employeeOptions" :directory-loading="directoryLoading" />
          <ContractContentLabels v-else :employees="employeeOptions" :departments="departmentOptions" :directory-loading="directoryLoading"
            @verify="section = 'verify'" />
        </KeepAlive>
      </template>
      <div v-else class="table-frame admin-table-frame">
        <ElTable v-if="section === 'roles'" ref="table" v-loading="catalogLoading" class="admin-table" :data="roleRows" row-key="id" height="100%"
          table-layout="fixed" tooltip-effect="light" :tooltip-options="adminTableTooltip" :empty-text="query ? '暂无匹配的角色' : '暂无角色'">
          <ElTableColumn prop="name" label="角色名称" min-width="150" show-overflow-tooltip>
            <template #default="{ row }"><span class="admin-name">{{ row.name }}</span></template>
          </ElTableColumn>
          <ElTableColumn prop="id" label="角色编码" min-width="145" show-overflow-tooltip>
            <template #default="{ row }"><span class="admin-code">{{ row.id }}</span></template>
          </ElTableColumn>
          <ElTableColumn label="权限项" width="90" align="center">
            <template #default="{ row }">{{ row.permissions.length }} 项</template>
          </ElTableColumn>
          <ElTableColumn label="状态" width="92">
            <template #default="{ row }"><ElTag size="small" effect="plain" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</ElTag></template>
          </ElTableColumn>
          <ElTableColumn label="操作" width="94" align="right" fixed="right">
            <template #default="{ row }">
              <ElButton class="admin-row-action" :icon="EditPen" link type="primary" :disabled="catalogLoading"
                @click="roleDialog = { role: row as AccessRole }">编辑</ElButton>
            </template>
          </ElTableColumn>
        </ElTable>
        <ElTable v-else ref="table" v-loading="grantLoading" class="admin-table" :data="grantRows" row-key="id" height="100%"
          table-layout="fixed" tooltip-effect="light" :tooltip-options="adminTableTooltip" :empty-text="personId ? '该员工暂无角色授权' : '请选择员工查看授权'">
          <ElTableColumn label="角色" min-width="130" show-overflow-tooltip>
            <template #default="{ row }"><span class="admin-name">{{ rolesById.get(row.roleId)?.name ?? row.roleId }}</span></template>
          </ElTableColumn>
          <ElTableColumn label="授权范围" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ scopeText(row as AccessGrant) }}</template>
          </ElTableColumn>
          <ElTableColumn label="有效至" min-width="166" show-overflow-tooltip>
            <template #default="{ row }">{{ appointmentLocalInput(row.effectiveUntil) || '长期' }}</template>
          </ElTableColumn>
          <ElTableColumn label="状态" width="104">
            <template #default="{ row }"><ElTag size="small" effect="plain" :type="grantState(row as AccessGrant) === '有效' ? 'success' : 'info'">{{ grantState(row as AccessGrant) }}</ElTag></template>
          </ElTableColumn>
          <ElTableColumn label="操作" width="94" align="right" fixed="right">
            <template #default="{ row }">
              <ElButton class="admin-row-action access-danger-action" link type="danger" :loading="revokingId === row.id"
                :disabled="!!revokingId || !catalog || grantLoading" @click="revoke(row as AccessGrant)">撤销</ElButton>
            </template>
          </ElTableColumn>
        </ElTable>
      </div>
      <AdminPagination v-if="section === 'roles' || section === 'grants'" v-model:page="page" v-model:page-size="pageSize" :total="total" />
    <template #overlays>

    <RoleEditor v-if="roleDialog && catalog" :role="roleDialog.role" :actions="catalog.actions" :modules="catalog.modules" :existing-ids="roles.map(role => role.id)"
      @close="roleDialog = undefined" @saved="roleSaved" />
    <GrantEditor v-if="grantDialog && catalog" :person-id="personId" :person-label="personLabel" :roles="roles" :departments="departmentOptions"
      @close="grantDialog = false" @saved="grantSaved" />
  </template>
  </AdminPage>
</template>
