<script setup lang="ts">
import AdminPage from '../primitives/AdminPage.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { computed, onMounted, ref, watch } from 'vue'
import { Calendar, EditPen, OfficeBuilding, Plus, Postcard, RefreshRight, User } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElIcon, ElMessage, ElOption, ElSelect, ElSelectV2, ElTable, ElTableColumn, ElTag, vLoading } from 'element-plus'
import type { TableInstance } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import type { Appointment } from '../../api/contracts'
import { appointmentState } from '../../application/appointment-records'
import { appointmentLocalInput } from '../../application/appointment-time'
import { appointmentOptions } from '../../application/directory'
import { profileEditable } from '../../application/employees'
import { canEditPosition } from '../../application/positions'
import { useDirectory } from '../../application/use-directory'
import AdminPagination from '../AdminPagination.vue'
import { adminTableTooltip } from '../admin-theme'
import AppointmentRecordEditor from './AppointmentRecordEditor.vue'

const { snapshot, loading, error, refresh } = useDirectory()
const department = ref('')
const person = ref('')
const position = ref('')
const page = ref(1)
const pageSize = ref(20)
const table = ref<TableInstance>()
const dialog = ref<{ mode: 'create'; record?: undefined } | { mode: 'edit' | 'end'; record: Appointment }>()
const people = computed(() => new Map(snapshot.value?.people.map(item => [item.id, item]) ?? []))
const organizations = computed(() => new Map(snapshot.value?.organizations.map(item => [item.id, item.displayName]) ?? []))
const positions = computed(() => new Map(snapshot.value?.positions.map(item => [item.id, item]) ?? []))
const canCreate = computed(() => {
  if (!snapshot.value) return false
  const candidates = appointmentOptions(snapshot.value)
  return candidates.people.length > 0 && candidates.positions.length > 0
})
const stateLabels = { 生效中: 'success', 待生效: 'warning', 已结束: 'info' } as const

const rows = computed(() => {
  const now = Date.now()
  return (snapshot.value?.appointments ?? []).map(record => {
    const person = people.value.get(record.personId)
    const position = positions.value.get(record.positionId)
    return {
      key: JSON.stringify([record.personId, record.positionId, record.effectiveFrom]), record,
      person: person?.displayName ?? record.personId,
      position: position?.displayName ?? record.positionId,
      department: organizations.value.get(record.organizationId) ?? record.organizationId,
      start: appointmentLocalInput(record.effectiveFrom), end: appointmentLocalInput(record.effectiveUntil),
      status: appointmentState(record, now),
      canEdit: Boolean(person && profileEditable(person) && position && canEditPosition(position)),
    }
  }).sort((a, b) => Date.parse(b.record.effectiveFrom) - Date.parse(a.record.effectiveFrom))
})

function filterOptions(entries: [string, string][]) {
  return Array.from(new Map(entries), ([value, label]) => ({ value, label }))
    .sort((a, b) => a.label.localeCompare(b.label, 'zh-CN'))
}

const departmentOptions = computed(() => filterOptions(rows.value.map(row => [row.record.organizationId, row.department])))
const personOptions = computed(() => filterOptions(rows.value.map(row => [row.record.personId, `${row.person} · ${row.record.personId}`])))
const positionOptions = computed(() => filterOptions(rows.value.map(row => [row.record.positionId, `${row.position} · ${row.record.positionId}`])))
const filtered = computed(() => rows.value.filter(({ record }) =>
  (!department.value || record.organizationId === department.value)
  && (!person.value || record.personId === person.value)
  && (!position.value || record.positionId === position.value)))
const pageRows = computed(() => filtered.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value))
const showActions = computed(() => rows.value.some(row => row.canEdit))
watch([department, person, position, pageSize], () => { page.value = 1 })
watch(filtered, records => { page.value = Math.min(page.value, Math.max(1, Math.ceil(records.length / pageSize.value))) })
watch(pageRows, () => table.value?.setScrollTop(0), { flush: 'post' })

async function saved(message: string) {
  dialog.value = undefined
  ElMessage.success(message)
  await refresh()
}

onMounted(refresh)
</script>

<template>
  <AdminPage aria-labelledby="appointment-records-title">
      <AdminPageToolbar title-id="appointment-records-title" title="任职记录" :icon="Calendar">
        <template #filters>
          <div class="admin-filters appointment-filters" role="search" aria-label="筛选任职记录">
            <ElSelect v-model="department" popper-class="admin-theme admin-select-menu" filterable clearable placeholder="全部部门" aria-label="按任职部门筛选">
              <template #prefix><ElIcon aria-hidden="true"><OfficeBuilding /></ElIcon></template>
              <ElOption v-for="option in departmentOptions" :key="option.value" :value="option.value" :label="option.label" />
            </ElSelect>
            <ElSelectV2 v-model="person" :options="personOptions" popper-class="admin-theme admin-select-menu"
              filterable clearable placeholder="全部员工" aria-label="按员工筛选">
              <template #prefix><ElIcon aria-hidden="true"><User /></ElIcon></template>
            </ElSelectV2>
            <ElSelectV2 v-model="position" :options="positionOptions" popper-class="admin-theme admin-select-menu"
              filterable clearable placeholder="全部岗位" aria-label="按岗位筛选">
              <template #prefix><ElIcon aria-hidden="true"><Postcard /></ElIcon></template>
            </ElSelectV2>
          </div>
        </template>
        <template #actions>
          <ElButton class="admin-action" :icon="RefreshRight" plain :loading="loading" @click="refresh">刷新</ElButton>
          <ElButton v-if="canCreate" class="admin-action" :icon="Plus" type="primary" :disabled="loading"
            @click="dialog = { mode: 'create' }">新增任职</ElButton>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
      <div class="table-frame admin-table-frame">
        <ElTable ref="table" v-loading="loading" class="admin-table" :data="pageRows" row-key="key" height="100%" table-layout="fixed"
          tooltip-effect="light" :tooltip-options="adminTableTooltip" :empty-text="department || person || position ? '暂无匹配的任职记录' : '暂无任职记录'">
          <ElTableColumn label="员工与岗位" min-width="122">
            <template #default="{ row }">
              <div class="appointment-person">
                <div class="appointment-identity"><strong>{{ row.person }}</strong>
                  <ElTag size="small" effect="plain" :type="stateLabels[row.status as keyof typeof stateLabels]">{{ row.status }}</ElTag>
                </div>
                <span>{{ row.department }} · {{ row.position }}</span>
              </div>
            </template>
          </ElTableColumn>
          <ElTableColumn label="任期" min-width="154">
            <template #default="{ row }">
              <div class="appointment-period">
                <span><small>起</small> <time :datetime="row.record.effectiveFrom">{{ row.start }}</time></span>
                <span><small>至</small> <time v-if="row.end" :datetime="row.record.effectiveUntil">{{ row.end }}</time><template v-else>长期</template></span>
              </div>
            </template>
          </ElTableColumn>
          <ElTableColumn v-if="showActions" label="操作" width="122" align="right">
            <template #default="{ row }">
              <div v-if="row.canEdit" class="appointment-row-actions">
                <ElButton class="admin-row-action" :icon="EditPen" link type="primary" :disabled="loading"
                  @click="dialog = { mode: 'edit', record: row.record }">编辑</ElButton>
                <ElButton v-if="!row.record.effectiveUntil" class="admin-row-action" link type="danger" :disabled="loading"
                  @click="dialog = { mode: 'end', record: row.record }">结束任职</ElButton>
              </div>
            </template>
          </ElTableColumn>
        </ElTable>
      </div>
      <AdminPagination v-model:page="page" v-model:page-size="pageSize" :total="filtered.length" />
    <template #overlays>

    <AppointmentRecordEditor v-if="dialog && snapshot" :mode="dialog.mode" :record="dialog.record" :snapshot="snapshot"
      :initial-person-id="person || ''" :initial-position-id="position || ''" @close="dialog = undefined" @saved="saved" />
  </template>
  </AdminPage>
</template>

<style scoped>
.appointment-filters { min-width: 294px; max-width: 570px; }
.appointment-filters :deep(.el-select), .appointment-filters :deep(.el-select-v2) { flex: 1 1 0; min-width: 0; }
.appointment-person, .appointment-period { display: grid; gap: 3px; line-height: 1.45; white-space: normal; overflow-wrap: anywhere; }
.appointment-identity { display: flex; align-items: center; gap: 7px; flex-wrap: wrap; }
.appointment-identity strong { color: var(--text); font-weight: 550; }
.appointment-person > span, .appointment-period small { color: var(--muted); font-size: 12px; }
.appointment-period time { font-variant-numeric: tabular-nums; }
.appointment-row-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 4px; }
.appointment-row-actions :deep(.el-button + .el-button) { margin-inline-start: 0; }
.appointment-row-actions :deep(.el-button--danger:hover:not(:disabled)) { color: var(--el-color-danger); background: var(--el-color-danger-light-9); }
</style>
