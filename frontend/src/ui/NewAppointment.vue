<script setup lang="ts">
import AdminPageToolbar from './AdminPageToolbar.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Calendar, Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElMessage, ElOption, ElOptionGroup, ElSelect, ElSelectV2, vLoading } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import { errorMessage } from '../api/workstation'
import { appointmentOptions, createAppointment, normalizeSearch } from '../application/directory'
import { useDirectory } from '../application/use-directory'

const route = useRoute()
const router = useRouter()
const { snapshot, loading, error, refresh } = useDirectory()
const department = ref('')
const saving = ref(false)
const submitError = ref('')
const draft = reactive({ personId: '', positionId: '', start: '', end: '' })
const candidates = computed(() => snapshot.value ? appointmentOptions(snapshot.value) : { people: [], positions: [] })
const organizationNames = computed(() => new Map(snapshot.value?.organizations.map(org => [org.id, org.displayName]) ?? []))
const employeeDepartments = computed(() => {
  const ids = new Set(candidates.value.people.map(person => person.profile?.homeOrganizationId))
  return snapshot.value?.organizations.filter(org => ids.has(org.id)) ?? []
})
const employeeOptions = computed(() => candidates.value.people
  .filter(person => !department.value || person.profile?.homeOrganizationId === department.value)
  .map(person => ({ value: person.id, label: `${person.displayName} · ${person.id}` })))
const selectedEmployee = computed(() => candidates.value.people.find(person => person.id === draft.personId))
const homeOrganization = computed(() => selectedEmployee.value?.profile?.homeOrganizationId)
const groups = computed(() => {
  const byOrganization = new Map<string, typeof candidates.value.positions>()
  for (const position of candidates.value.positions) {
    if (!byOrganization.has(position.organizationId)) byOrganization.set(position.organizationId, [])
    byOrganization.get(position.organizationId)!.push(position)
  }
  return Array.from(byOrganization, ([id, positions]) => ({ id, positions, label: organizationNames.value.get(id) ?? id }))
    .sort((a, b) => Number(b.id === homeOrganization.value) - Number(a.id === homeOrganization.value)
      || a.label.localeCompare(b.label, 'zh-CN'))
})
const positionSearch = ref('')
const visibleGroups = computed(() => groups.value.map(group => ({ ...group, positions: group.positions.filter(position =>
  normalizeSearch(`${position.displayName} ${position.id} ${group.label}`).includes(normalizeSearch(positionSearch.value))) }))
  .filter(group => group.positions.length))

watch(snapshot, () => {
  const id = route.query.personId
  if (typeof id === 'string') {
    const person = candidates.value.people.find(item => item.id === id)
    if (person) { department.value = person.profile?.homeOrganizationId ?? ''; draft.personId = id }
  }
})
watch(employeeOptions, options => {
  if (!options.some(option => option.value === draft.personId)) draft.personId = ''
})
watch(() => draft.personId, () => { draft.positionId = ''; positionSearch.value = '' })

async function submit() {
  if (saving.value) return
  saving.value = true
  submitError.value = ''
  try {
    await createAppointment(draft)
    ElMessage.success('任职已保存')
    await router.push({ name: 'people' })
  } catch (failure) { submitError.value = errorMessage(failure) }
  finally { saving.value = false }
}
onMounted(refresh)
</script>

<template>
  <section class="appointment-page admin-theme" aria-labelledby="appointment-title">
    <div class="form-panel admin-panel" v-loading="loading">
      <AdminPageToolbar title-id="appointment-title" title="新增任职" :icon="Calendar" />
      <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
      <ElAlert v-if="submitError" class="admin-load-error" type="error" :title="submitError" :closable="false" show-icon />
      <ElAlert v-if="snapshot && (!candidates.people.length || !candidates.positions.length)" class="admin-load-error" type="warning"
        title="当前范围内暂无可维护的员工或岗位" :closable="false" show-icon />
      <ElForm class="admin-form admin-page-form" label-position="top" :disabled="saving || loading" @submit.prevent="submit">
        <div class="form-grid">
          <ElFormItem label="员工归属部门" for="employee-department">
            <ElSelect id="employee-department" v-model="department" popper-class="admin-theme admin-select-menu" filterable clearable placeholder="全部部门">
              <ElOption v-for="org in employeeDepartments" :key="org.id" :label="org.displayName" :value="org.id" />
            </ElSelect>
          </ElFormItem>
          <ElFormItem label="员工" required for="appointment-person">
            <ElSelectV2 id="appointment-person" v-model="draft.personId" :options="employeeOptions" popper-class="admin-theme admin-select-menu"
              filterable clearable placeholder="输入姓名或员工编号" />
          </ElFormItem>
          <ElFormItem label="岗位" required for="appointment-position" class="span-full">
            <ElSelect id="appointment-position" v-model="draft.positionId" popper-class="admin-theme admin-select-menu" filterable clearable :filter-method="query => positionSearch = query"
              :disabled="!draft.personId" placeholder="按岗位、编号或组织搜索" @visible-change="open => { if (!open) positionSearch = '' }">
              <ElOptionGroup v-for="group in visibleGroups" :key="group.id" :label="group.id === homeOrganization ? `${group.label} · 本部门` : group.label">
                <ElOption v-for="position in group.positions" :key="position.id" :value="position.id" :label="`${position.displayName} · ${position.id}`" />
              </ElOptionGroup>
            </ElSelect>
          </ElFormItem>
          <h2 class="form-section-title span-full">任期</h2>
          <ElFormItem label="生效时间" required for="appointment-start">
            <ElInput id="appointment-start" v-model="draft.start" placeholder="例如 2026.3 09:30" />
            <small>年月自动补到当月 1 日，省略时分按本机时间 00:00。</small>
          </ElFormItem>
          <ElFormItem label="结束时间（可选）" for="appointment-end">
            <ElInput id="appointment-end" v-model="draft.end" placeholder="留空表示长期任职" />
          </ElFormItem>
        </div>
        <footer class="form-actions admin-form-actions">
          <ElButton v-if="error" class="admin-action" plain @click="refresh">重新读取</ElButton>
          <ElButton class="admin-action" plain @click="router.push({ name: 'people' })">取消</ElButton>
          <ElButton class="admin-action" type="primary" :icon="Check" native-type="submit" :loading="saving"
            :disabled="!draft.personId || !draft.positionId || !draft.start.trim()">保存任职</ElButton>
        </footer>
      </ElForm>
    </div>
  </section>
</template>
