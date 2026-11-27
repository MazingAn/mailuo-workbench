<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, ref, shallowRef, watch } from 'vue'
import { Download, FolderOpened, Upload } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import type { EmployeeImportResult, EmployeeImportRow, Organization } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { downloadEmployeeTemplate, importEmployeeBatch, readEmployeeCsv } from '../../application/employee-import'
import AdminPagination from '../AdminPagination.vue'

const props = defineProps<{ departments: Organization[]; allowUnassigned: boolean }>()
const emit = defineEmits<{ close: []; imported: [] }>()
const department = ref<string | null>(props.departments.length === 1 ? props.departments[0]!.id : null)
const picker = ref<HTMLInputElement>(), file = shallowRef<File>()
const rows = shallowRef<EmployeeImportRow[]>([]), results = shallowRef<EmployeeImportResult[]>([])
const busy = ref(false), error = ref(''), progress = ref(''), reviewed = ref(false)
const page = ref(1), pageSize = ref(20)
const ready = computed(() => results.value.filter(row => row.status === 'READY').length)
const imported = computed(() => results.value.filter(row => row.status === 'IMPORTED').length)
const pageRows = computed(() => {
  const profiles = new Map(rows.value.map(row => [row.line, row.profile]))
  return results.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value).map(row => {
    const profile = profiles.get(row.line)
    return { ...row, department: props.departments.find(org => org.id === profile?.homeOrganizationId)?.displayName ?? '未设置', hireDate: profile?.hireDate ?? '—' }
  })
})
watch(department, () => { results.value = []; reviewed.value = false; error.value = '' })
function merge(next: EmployeeImportResult[]) {
  const values = new Map(results.value.map(row => [row.line, row]))
  next.forEach(row => values.set(row.line, row))
  results.value = [...values.values()].sort((a, b) => a.line - b.line)
}
async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  file.value = input.files?.[0]; input.value = ''
  results.value = []; reviewed.value = false; error.value = ''; page.value = 1
  if (file.value) await run(false)
}
async function run(commit: boolean) {
  if (busy.value || !file.value) return
  busy.value = true; error.value = ''
  try {
    if (!commit) {
      const data = await readEmployeeCsv(file.value, props.departments, department.value, props.allowUnassigned)
      rows.value = data.rows; results.value = data.results; reviewed.value = false
    }
    const readyLines = new Set(results.value.filter(row => row.status === 'READY').map(row => row.line))
    const selected = commit ? rows.value.filter(row => readyLines.has(row.line)) : rows.value
    for (let index = 0; index < selected.length; index += 100) {
      progress.value = `${commit ? '正在导入' : '正在预检'}第 ${Math.floor(index / 100) + 1} / ${Math.ceil(selected.length / 100)} 批`
      const batch = await importEmployeeBatch(selected.slice(index, index + 100), commit)
      merge(batch)
      if (batch.some(row => row.status === 'IMPORTED')) emit('imported')
    }
    reviewed.value = true
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false; progress.value = '' }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" title="批量导入员工档案"
    width="min(900px, calc(100% - 32px))" :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy" @close="emit('close')">
    <ElAlert title="只建立员工档案，不开户、不分配任职；已有员工编号会跳过，不覆盖资料。" type="info" :closable="false" show-icon />
    <div class="employee-import-toolbar">
      <ElSelect v-model="department" :disabled="busy || imported > 0" clearable filterable placeholder="默认归属部门" aria-label="导入默认归属部门" popper-class="admin-theme admin-select-menu">
        <ElOption v-for="org in departments" :key="org.id" :label="org.displayName" :value="org.id" />
      </ElSelect>
      <ElButton :icon="Download" :disabled="busy" @click="downloadEmployeeTemplate">下载模板</ElButton>
      <ElButton :icon="FolderOpened" :disabled="busy" @click="picker?.click()">{{ file ? '更换文件' : '选择 CSV' }}</ElButton>
      <input ref="picker" type="file" accept=".csv,text/csv" hidden @change="choose" />
    </div>
    <p class="employee-import-hint">归属部门可填名称或编号，留空使用默认部门。入职日期支持 2026、2026.1 等写法；专业特长和标签以 | 分隔。</p>
    <p v-if="file" class="employee-import-hint">{{ file.name }} · {{ results.length }} 行 · {{ ready }} 行可导入 · {{ imported }} 行已建档 <span role="status">{{ progress }}</span></p>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <ElTable class="admin-table" :data="pageRows" max-height="340" row-key="line" empty-text="选择文件后自动逐行预检">
      <ElTableColumn prop="line" label="行号" width="64" />
      <ElTableColumn prop="id" label="员工编号" width="125" show-overflow-tooltip />
      <ElTableColumn prop="displayName" label="姓名" width="110" show-overflow-tooltip />
      <ElTableColumn prop="department" label="归属部门" width="110" show-overflow-tooltip />
      <ElTableColumn prop="hireDate" label="入职日期" width="110" />
      <ElTableColumn label="状态" width="95"><template #default="{ row }"><ElTag :type="row.status === 'ERROR' ? 'danger' : row.status === 'EXISTS' ? 'info' : row.status === 'IMPORTED' ? 'success' : 'warning'" effect="plain">{{ ({ READY: '待导入', IMPORTED: '已建档', EXISTS: '已跳过', ERROR: '需修正' })[row.status as EmployeeImportResult['status']] }}</ElTag></template></ElTableColumn>
      <ElTableColumn prop="message" label="检查结果" min-width="240" />
    </ElTable>
    <AdminPagination v-if="results.length" v-model:page="page" v-model:page-size="pageSize" :total="results.length" />
    <template #footer>
      <ElButton :disabled="busy" @click="emit('close')">{{ imported ? '完成' : '取消' }}</ElButton>
      <ElButton v-if="file && !reviewed" :disabled="busy" @click="run(false)">重新预检</ElButton>
      <ElButton type="primary" :icon="Upload" :loading="busy" :disabled="!reviewed || !ready" @click="run(true)">确认导入 {{ ready }} 行</ElButton>
    </template>
  </AdminDialog>
</template>
<style scoped>
.employee-import-toolbar { display: flex; align-items: center; gap: var(--space-2); margin-top: var(--space-4); flex-wrap: wrap; }
.employee-import-toolbar .el-select { width: 240px; }
.employee-import-toolbar .el-button + .el-button { margin-left: 0; }
.employee-import-hint { color: var(--muted); font-size: 12px; line-height: 1.7; margin: var(--space-3) 0; }
.employee-import-hint span { color: var(--el-color-primary); }
</style>
