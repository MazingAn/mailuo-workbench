<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, reactive, ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElOptionGroup, ElSelect, ElSelectV2 } from 'element-plus'
import type { Appointment, DirectorySnapshot, Position } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { endAppointment } from '../../application/appointment-records'
import { appointmentLocalInput } from '../../application/appointment-time'
import { appointmentOptions } from '../../application/directory'
import { saveEmployeeAppointment } from '../../application/employees'

const props = defineProps<{ mode: 'create' | 'edit' | 'end'; snapshot: DirectorySnapshot; record?: Appointment;
  initialPersonId: string; initialPositionId: string }>()
const emit = defineEmits<{ close: []; saved: [message: string] }>()
const candidates = computed(() => appointmentOptions(props.snapshot))
const departments = computed(() => new Map(props.snapshot.organizations.map(org => [org.id, org.displayName])))
const employees = computed(() => new Map(props.snapshot.people.map(person => [person.id, person])))
const copy = {
  create: { title: '新增任职', action: '保存任职', success: '任职已新增' },
  edit: { title: '编辑任职', action: '保存任职', success: '任职已更新' },
  end: { title: '结束任职', action: '确认结束', success: '任职结束时间已保存' },
}[props.mode]
const draft = reactive({
  personId: props.record?.personId ?? (candidates.value.people.some(person => person.id === props.initialPersonId) ? props.initialPersonId : ''),
  positionId: props.record?.positionId ?? (candidates.value.positions.some(position => position.id === props.initialPositionId) ? props.initialPositionId : ''),
  start: appointmentLocalInput(props.record?.effectiveFrom ?? null),
  end: appointmentLocalInput(props.record?.effectiveUntil ?? null),
})
const employeeDepartment = ref('')
const saving = ref(false)
const error = ref('')
const employeeDepartmentOptions = computed(() => {
  const ids = new Set(candidates.value.people.map(person => person.profile?.homeOrganizationId))
  return props.snapshot.organizations.filter(org => ids.has(org.id))
})
const employeeOptions = computed(() => candidates.value.people
  .filter(person => !employeeDepartment.value || person.profile?.homeOrganizationId === employeeDepartment.value)
  .map(person => ({ value: person.id, label: `${person.displayName} · ${person.id}` })))
const positionGroups = computed(() => {
  const grouped = new Map<string, Position[]>()
  const home = employees.value.get(draft.personId)?.profile?.homeOrganizationId
  for (const position of candidates.value.positions) {
    const group = grouped.get(position.organizationId) ?? []
    group.push(position)
    grouped.set(position.organizationId, group)
  }
  return Array.from(grouped, ([id, items]) => ({ id, items, label: departments.value.get(id) ?? id, home: id === home }))
    .sort((a, b) => Number(b.home) - Number(a.home) || a.label.localeCompare(b.label, 'zh-CN'))
})
const personName = computed(() => employees.value.get(draft.personId)?.displayName ?? draft.personId)
const positionName = computed(() => props.snapshot.positions.find(position => position.id === draft.positionId)?.displayName ?? draft.positionId)
const canSubmit = computed(() => props.mode === 'end' ? !!draft.end.trim() : !!(draft.personId && draft.positionId && draft.start.trim()))

function changeEmployee(id: string) {
  if (draft.personId && draft.personId !== id) draft.positionId = ''
  draft.personId = id
}

function changeDepartment(id: string) {
  employeeDepartment.value = id
  if (!employeeOptions.value.some(person => person.value === draft.personId)) changeEmployee('')
}

async function submit() {
  if (saving.value || !canSubmit.value) return
  saving.value = true
  error.value = ''
  try {
    if (props.mode === 'end' && props.record) await endAppointment(props.record, draft.end)
    else await saveEmployeeAppointment(draft.personId, draft.positionId, draft.start, draft.end, props.record)
    emit('saved', copy.success)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" :title="copy.title"
    width="min(560px, calc(100% - 32px))" align-center append-to-body :show-close="!saving" :close-on-click-modal="false"
    :close-on-press-escape="!saving" @close="emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="saving" @submit.prevent="submit">
      <div v-if="mode === 'create'" class="admin-form-grid">
        <ElFormItem label="员工归属部门" for="record-employee-department">
          <ElSelect id="record-employee-department" :model-value="employeeDepartment" popper-class="admin-theme admin-select-menu"
            filterable clearable placeholder="全部部门" @update:model-value="changeDepartment($event || '')">
            <ElOption v-for="org in employeeDepartmentOptions" :key="org.id" :label="org.displayName" :value="org.id" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="员工" for="record-person" required>
          <ElSelectV2 id="record-person" :model-value="draft.personId" :options="employeeOptions" popper-class="admin-theme admin-select-menu"
            filterable clearable placeholder="搜索姓名或员工编号" @update:model-value="changeEmployee($event || '')" />
        </ElFormItem>
      </div>
      <ElFormItem v-else label="员工" for="record-person-name">
        <ElInput id="record-person-name" :model-value="personName" readonly />
      </ElFormItem>
      <ElFormItem v-if="mode === 'end'" label="岗位" for="record-position-name">
        <ElInput id="record-position-name" :model-value="positionName" readonly />
      </ElFormItem>
      <ElFormItem v-else label="岗位" for="record-position" required>
        <ElSelect id="record-position" v-model="draft.positionId" popper-class="admin-theme admin-select-menu"
          :disabled="!draft.personId" filterable placeholder="搜索岗位名称或编号">
          <ElOptionGroup v-for="group in positionGroups" :key="group.id" :label="group.home ? `${group.label} · 本部门` : group.label">
            <ElOption v-for="position in group.items" :key="position.id" :label="`${position.displayName} · ${position.id}`" :value="position.id" />
          </ElOptionGroup>
        </ElSelect>
      </ElFormItem>
      <div class="admin-form-grid">
        <ElFormItem label="生效时间" for="record-start" :required="mode !== 'end'">
          <ElInput id="record-start" v-model="draft.start" :readonly="mode === 'end'" placeholder="例如 2026.3.15 09:30" />
        </ElFormItem>
        <ElFormItem label="结束时间" for="record-end" :required="mode === 'end'">
          <ElInput id="record-end" v-model="draft.end" :placeholder="mode === 'end' ? '例如 2026.3.15 18:00' : '留空表示长期任职'" />
        </ElFormItem>
      </div>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="emit('close')">取消</ElButton>
        <ElButton class="admin-action" :type="mode === 'end' ? 'danger' : 'primary'" :icon="Check" native-type="submit"
          :loading="saving" :disabled="!canSubmit">{{ copy.action }}</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
