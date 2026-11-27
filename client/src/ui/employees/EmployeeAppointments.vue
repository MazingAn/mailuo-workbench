<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, reactive, ref } from 'vue'
import { Check, EditPen, Plus } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElOptionGroup, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import type { Appointment, DirectorySnapshot, Employee } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { appointmentLocalInput } from '../../application/appointment-time'
import { appointmentOptions } from '../../application/directory'
import { profileEditable, saveEmployeeAppointment } from '../../application/employees'
import { adminTableTooltip } from '../admin-theme'

const props = defineProps<{ employee: Employee; snapshot: DirectorySnapshot }>()
const emit = defineEmits<{ saved: [message: string] }>()
const editing = ref<Appointment | null>()
const draft = reactive({ positionId: '', start: '', end: '' })
const busy = ref(false)
const error = ref('')
const appointments = computed(() => props.snapshot.appointments.filter(record => record.personId === props.employee.id)
  .sort((a, b) => Date.parse(b.effectiveFrom) - Date.parse(a.effectiveFrom)))
const positions = computed(() => new Map(props.snapshot.positions.map(position => [position.id, position.displayName])))
const departments = computed(() => new Map(props.snapshot.organizations.map(org => [org.id, org.displayName])))
const allowedPositions = computed(() => appointmentOptions(props.snapshot).positions)
const allowedPositionIds = computed(() => new Set(allowedPositions.value.map(position => position.id)))
const groups = computed(() => {
  const byOrganization = new Map<string, typeof allowedPositions.value>()
  for (const position of allowedPositions.value) {
    const group = byOrganization.get(position.organizationId) ?? []
    group.push(position)
    byOrganization.set(position.organizationId, group)
  }
  const home = props.employee.profile?.homeOrganizationId
  return Array.from(byOrganization, ([id, items]) => ({ id, items, label: departments.value.get(id) ?? id, home: id === home }))
    .sort((a, b) => Number(b.home) - Number(a.home) || a.label.localeCompare(b.label, 'zh-CN'))
})
const canEdit = computed(() => profileEditable(props.employee))

function appointmentStatus(start: string, end: string | null) {
  const now = Date.now()
  if (end && Date.parse(end) <= now) return '已结束'
  return Date.parse(start) > now ? '待生效' : '生效中'
}

function open(original: Appointment | null) {
  draft.positionId = original?.positionId ?? ''
  draft.start = appointmentLocalInput(original?.effectiveFrom ?? null)
  draft.end = appointmentLocalInput(original?.effectiveUntil ?? null)
  error.value = ''
  editing.value = original
}

async function submit() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await saveEmployeeAppointment(props.employee.id, draft.positionId, draft.start, draft.end, editing.value ?? undefined)
    const message = editing.value ? '任职已更新' : '任职已新增'
    editing.value = undefined
    emit('saved', message)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <div class="employee-section-heading">
    <h3>任职记录</h3>
    <ElButton v-if="canEdit && allowedPositions.length && employee.profile?.employmentStatus !== 'LEFT'"
      class="admin-action" :icon="Plus" type="primary" plain @click="open(null)">新增任职</ElButton>
  </div>
  <ElTable class="admin-table admin-table--multiline" :data="appointments" empty-text="暂无可查看的任职记录"
    max-height="420" tooltip-effect="light" :tooltip-options="adminTableTooltip">
    <ElTableColumn label="岗位 / 部门" min-width="110" show-overflow-tooltip>
      <template #default="{ row }">
        <div>{{ positions.get(row.positionId) ?? row.positionId }}</div>
        <small class="employee-muted">{{ departments.get(row.organizationId) ?? row.organizationId }}</small>
      </template>
    </ElTableColumn>
    <ElTableColumn label="任期" min-width="165">
      <template #default="{ row }">
        <div>{{ appointmentLocalInput(row.effectiveFrom) }}</div>
        <small class="employee-muted">至 {{ appointmentLocalInput(row.effectiveUntil) || '长期' }}</small>
      </template>
    </ElTableColumn>
    <ElTableColumn label="状态" width="83">
      <template #default="{ row }"><ElTag size="small" effect="plain"
        :type="appointmentStatus(row.effectiveFrom, row.effectiveUntil) === '生效中' ? 'success' : 'info'">
        {{ appointmentStatus(row.effectiveFrom, row.effectiveUntil) }}</ElTag></template>
    </ElTableColumn>
    <ElTableColumn v-if="canEdit && allowedPositionIds.size" label="操作" width="94" align="right">
      <template #default="{ row }">
        <ElButton v-if="allowedPositionIds.has(row.positionId)" class="admin-row-action" :icon="EditPen" link type="primary"
          @click="open(row as Appointment)">编辑</ElButton>
      </template>
    </ElTableColumn>
  </ElTable>

  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" v-if="editing !== undefined" :model-value="true" :title="editing ? '更新任职' : '新增任职'"
    width="min(560px, calc(100% - 32px))" align-center append-to-body :show-close="!busy" :close-on-click-modal="false"
    :close-on-press-escape="!busy" @close="editing = undefined">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="busy" @submit.prevent="submit">
      <ElFormItem label="岗位" for="employee-appointment-position" required>
        <ElSelect popper-class="admin-theme admin-select-menu" id="employee-appointment-position" v-model="draft.positionId" filterable placeholder="搜索岗位名称或编号">
          <ElOptionGroup v-for="group in groups" :key="group.id" :label="group.home ? `${group.label} · 本部门` : group.label">
            <ElOption v-for="position in group.items" :key="position.id" :value="position.id" :label="`${position.displayName} · ${position.id}`" />
          </ElOptionGroup>
        </ElSelect>
      </ElFormItem>
      <div class="admin-form-grid">
        <ElFormItem label="生效时间" for="employee-appointment-start" required>
          <ElInput id="employee-appointment-start" v-model="draft.start" placeholder="例如 2026.3.15 09:30" />
        </ElFormItem>
        <ElFormItem label="结束时间" for="employee-appointment-end">
          <ElInput id="employee-appointment-end" v-model="draft.end" placeholder="留空表示长期任职" />
        </ElFormItem>
      </div>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="editing = undefined">取消</ElButton>
        <ElButton class="admin-action" :icon="Check" native-type="submit" type="primary" :loading="busy" :disabled="!draft.positionId || !draft.start.trim()">保存任职</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
