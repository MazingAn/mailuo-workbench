<script setup lang="ts">
import { computed, ref } from 'vue'
import { OfficeBuilding, Search } from '@element-plus/icons-vue'
import { ElIcon, ElOption, ElSelect, ElSelectV2 } from 'element-plus'
import type { Employee, Organization } from '../../api/contracts'

const props = defineProps<{ id: string; candidates: Employee[]; organizations: Organization[]; current?: Organization; disabled?: boolean }>()
const manager = defineModel<string | null>({ required: true })
const unassignedDepartment = 0
const department = ref<string | typeof unassignedDepartment | null>(null)
const candidateDepartments = computed(() => new Set(props.candidates.map(person => person.profile?.homeOrganizationId ?? null)))
const departmentOptions = computed(() => props.organizations.filter(org => candidateDepartments.value.has(org.id)))
const options = computed(() => {
  const selectedDepartment = department.value === unassignedDepartment ? null : department.value
  return props.candidates
    .filter(person => department.value === null || (person.profile?.homeOrganizationId ?? null) === selectedDepartment)
    .map(person => ({ value: person.id, label: person.displayName }))
})
const managerName = computed(() => {
  const candidate = props.candidates.find(person => person.id === manager.value)
  const currentName = props.current?.managerPersonId === manager.value ? props.current?.managerDisplayName : null
  return candidate?.displayName ?? currentName ?? '现任负责人'
})
</script>

<template>
  <div class="manager-picker">
    <ElSelect v-model="department" popper-class="admin-theme admin-select-menu" :disabled="disabled" :value-on-clear="null"
      filterable clearable placeholder="全部部门" aria-label="按部门筛选负责人">
      <template #prefix><ElIcon aria-hidden="true"><OfficeBuilding /></ElIcon></template>
      <ElOption v-if="candidateDepartments.has(null)" :value="unassignedDepartment" label="未分配部门" />
      <ElOption v-for="org in departmentOptions" :key="org.id" :value="org.id" :label="org.displayName" />
    </ElSelect>
    <ElSelectV2 popper-class="admin-theme admin-select-menu" :id="id" :model-value="manager" :options="options" :disabled="disabled"
      filterable clearable placeholder="搜索姓名" no-match-text="没有匹配的员工" no-data-text="暂无可选员工"
      @update:model-value="manager = $event || null">
      <template #prefix><ElIcon aria-hidden="true"><Search /></ElIcon></template>
      <template #label>{{ managerName }}</template>
    </ElSelectV2>
  </div>
</template>

<style scoped>
.manager-picker {
  display: grid;
  width: 100%;
  grid-template-columns: minmax(0, 2fr) minmax(0, 3fr);
  gap: var(--space-2);
}
</style>
