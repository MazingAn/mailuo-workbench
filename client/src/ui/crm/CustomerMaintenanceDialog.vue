<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, onMounted, ref, shallowRef } from 'vue'
import { RefreshRight, Search } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElInput, ElSwitch, ElTable, ElTableColumn, vLoading } from 'element-plus'
import type { CrmPosition, CustomerType } from '../../api/crm'
import { errorMessage } from '../../api/workstation'
import { hasCustomerMaintenance, listCrmPositions, setCustomerMaintenance } from '../../application/crm'

const emit = defineEmits<{ close: []; changed: [] }>()
const positions = shallowRef<CrmPosition[]>([])
const loading = ref(false)
const saving = ref('')
const error = ref('')
const query = ref('')
const filtered = computed(() => {
  const term = query.value.trim().toLowerCase()
  return positions.value.filter(position => (position.positionName + ' ' + position.organizationName).toLowerCase().includes(term))
})

async function load() {
  loading.value = true
  error.value = ''
  try { positions.value = await listCrmPositions() }
  catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}

function canMaintain(id: string, type: CustomerType) {
  const position = positions.value.find(item => item.positionId === id)
  return position ? hasCustomerMaintenance(position, type) : false
}

async function toggle(id: string, type: CustomerType, enabled: boolean) {
  const position = positions.value.find(item => item.positionId === id)
  if (!position || saving.value || loading.value) return
  saving.value = id
  error.value = ''
  try {
    const updated = await setCustomerMaintenance(position, type, enabled)
    positions.value = positions.value.map(item => item.positionId === id ? updated : item)
    emit('changed')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = '' }
}

onMounted(load)
</script>

<template>
  <AdminDialog :model-value="true" title="客户维护岗位" width="min(590px, 94vw)" class="admin-theme admin-dialog"
    append-to-body modal-class="admin-dialog-overlay" :show-close="!saving" :close-on-click-modal="!saving"
    :close-on-press-escape="!saving" @update:model-value="!$event && emit('close')">
    <p class="crm-maintenance-hint">已授权岗位的在任员工可以维护其部门的客户。</p>
    <div class="crm-maintenance-toolbar">
      <ElInput v-model="query" :prefix-icon="Search" clearable placeholder="搜索岗位或部门" aria-label="搜索岗位或部门" />
      <ElButton plain :icon="RefreshRight" :loading="loading" :disabled="Boolean(saving)" @click="load">刷新</ElButton>
    </div>
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElTable v-loading="loading" class="admin-table" :data="filtered" row-key="positionId" max-height="360"
      empty-text="暂无匹配岗位">
      <ElTableColumn prop="positionName" label="岗位" min-width="120" show-overflow-tooltip />
      <ElTableColumn prop="organizationName" label="部门" min-width="125" show-overflow-tooltip />
      <ElTableColumn label="维护自然人" width="102" align="center">
        <template #default="{ row }">
          <ElSwitch :model-value="canMaintain(row.positionId, 'PERSON')" :loading="saving === row.positionId"
            :disabled="loading || Boolean(saving)" :aria-label="row.positionName + '维护自然人客户'"
            @update:model-value="toggle(row.positionId, 'PERSON', $event === true)" />
        </template>
      </ElTableColumn>
      <ElTableColumn label="维护企业" width="102" align="center">
        <template #default="{ row }">
          <ElSwitch :model-value="canMaintain(row.positionId, 'COMPANY')" :loading="saving === row.positionId"
            :disabled="loading || Boolean(saving)" :aria-label="row.positionName + '维护企业客户'"
            @update:model-value="toggle(row.positionId, 'COMPANY', $event === true)" />
        </template>
      </ElTableColumn>
    </ElTable>
  </AdminDialog>
</template>

<style scoped>
.crm-maintenance-hint { margin: 0 0 var(--space-3); color: var(--el-text-color-secondary); font-size: 13px; }
.crm-maintenance-toolbar { display: flex; gap: var(--space-2); margin-bottom: var(--space-3); }
</style>
