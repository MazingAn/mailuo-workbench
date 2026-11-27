<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, ref, shallowRef, watch } from 'vue'
import { Check, Download, FolderOpened, View } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElFormItem, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import type { CrmOption, CustomerImportBatch, CustomerImportResult, CustomerImportRow, CustomerType } from '../../api/crm'
import { errorMessage } from '../../api/workstation'
import { importCustomers } from '../../application/crm'
import { downloadCustomerTemplate, readCustomerCsv } from '../../application/customer-csv'

const props = defineProps<{ type: CustomerType; departments: CrmOption[]; preferredDepartment?: string }>()
const emit = defineEmits<{ close: []; imported: [] }>()
const isPerson = props.type === 'PERSON'
const initial = props.departments.find(department => department.id === props.preferredDepartment)
const department = ref(initial?.id ?? (props.departments.length === 1 ? props.departments[0].id : ''))
const picker = ref<HTMLInputElement>()
const file = shallowRef<File>()
const rows = shallowRef<CustomerImportRow[]>([])
const results = shallowRef<CustomerImportResult[]>([])
const busy = ref(false)
const error = ref('')
const committed = ref(false)
const hasErrors = computed(() => results.value.some(row => row.status === 'ERROR'))
const ready = computed(() => results.value.some(row => row.status === 'READY'))
const completedCount = computed(() => results.value.filter(row => row.status === 'IMPORTED').length)

watch(department, () => { results.value = []; error.value = ''; committed.value = false })

async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const candidate = input.files?.[0]
  input.value = ''
  if (!candidate) return
  busy.value = true
  results.value = []
  rows.value = []
  file.value = undefined
  committed.value = false
  error.value = ''
  try {
    rows.value = await readCustomerCsv(candidate, props.type)
    file.value = candidate
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}

async function submit(commit: boolean) {
  if (busy.value || !department.value || !rows.value.length || commit && (!ready.value || hasErrors.value)) return
  const matched = new Map(results.value.map(row => [row.line, row.companyId]))
  const batch: CustomerImportBatch = { type: props.type, organizationId: department.value,
    rows: commit ? rows.value.map(row => ({ ...row, expectedCompanyId: matched.get(row.line) ?? null })) : rows.value,
  }
  error.value = ''
  if (new TextEncoder().encode(JSON.stringify(batch)).length > 850000) {
    error.value = '资料总量过大，请分批导入'
    return
  }
  busy.value = true
  try {
    results.value = await importCustomers(batch, commit)
    if (commit) {
      committed.value = true
      if (completedCount.value) emit('imported')
    }
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <AdminDialog :model-value="true" :title="isPerson ? '批量导入自然人客户' : '批量导入企业客户'" width="min(710px, 95vw)"
    class="admin-theme admin-dialog" append-to-body modal-class="admin-dialog-overlay"
    :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy" @update:model-value="!$event && emit('close')">
    <div class="crm-import">
      <div class="crm-import-input">
        <ElFormItem label="负责部门" required>
          <ElSelect v-model="department" :disabled="busy" filterable placeholder="选择负责部门"
            popper-class="admin-theme admin-select-menu">
            <ElOption v-for="option in departments" :key="option.id" :value="option.id" :label="option.name" />
          </ElSelect>
        </ElFormItem>
        <ElButton :icon="Download" plain :disabled="busy" @click="downloadCustomerTemplate(type)">下载模板</ElButton>
        <ElButton :icon="FolderOpened" plain :disabled="busy" @click="picker?.click()">选择导入文件</ElButton>
        <input ref="picker" type="file" accept=".csv,text/csv" hidden @change="choose" />
      </div>
      <p class="crm-import-info">
        {{ file ? file.name + ' · ' + rows.length + ' 条' : '每批最多 200 条，预检通过后确认导入。' }}
        {{ isPerson ? '归口企业可填编号、全称或唯一别称。' : '多个别称用竖线 | 分隔。' }}
      </p>
      <ElAlert v-if="error" type="error" :title="error" show-icon :closable="false" />
      <ElAlert v-if="committed && !hasErrors" type="success" :title="'本次新增 ' + completedCount + ' 条'" show-icon :closable="false" />
      <ElAlert v-else-if="hasErrors" type="warning" title="请根据行号和提示修改文件，再次预检。" show-icon :closable="false" />
      <ElTable v-if="results.length" class="admin-table" :data="results" row-key="line" max-height="330">
        <ElTableColumn prop="line" label="行号" width="62" />
        <ElTableColumn prop="name" label="名称" min-width="140" show-overflow-tooltip />
        <ElTableColumn label="客户编号" min-width="108" show-overflow-tooltip>
          <template #default="{ row }">{{ row.customerNumber || (row.status === 'READY' ? '导入时分配' : '—') }}</template>
        </ElTableColumn>
        <ElTableColumn v-if="isPerson" label="归口企业" min-width="135" show-overflow-tooltip>
          <template #default="{ row }">{{ row.companyName || '—' }}</template>
        </ElTableColumn>
        <ElTableColumn label="结果" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <ElTag :type="row.status === 'ERROR' ? 'danger' : 'success'" effect="plain" size="small">{{ row.message }}</ElTag>
          </template>
        </ElTableColumn>
      </ElTable>
      <div class="admin-form-actions">
        <ElButton :icon="View" plain :disabled="!department || !rows.length || busy" @click="submit(false)">预检</ElButton>
        <ElButton :icon="Check" type="primary" :loading="busy" :disabled="!ready || hasErrors || committed"
          @click="submit(true)">确认导入</ElButton>
      </div>
    </div>
  </AdminDialog>
</template>

<style scoped>
.crm-import { display: grid; gap: var(--space-3); }
.crm-import-input { display: flex; flex-wrap: wrap; gap: 9px; align-items: center; }
.crm-import-input .el-form-item { margin: 0; flex: 1 0 190px; }
.crm-import-input .el-button + .el-button { margin: 0; }
.crm-import-info { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; overflow-wrap: anywhere; }
.crm-import .admin-form-actions { padding: 0; }
</style>
