<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { onMounted, ref, shallowRef } from 'vue'
import { Check, EditPen, Plus, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElMessage, ElSwitch, ElTable, ElTableColumn, ElTag, vLoading } from 'element-plus'
import type { UnitNature } from '../../api/crm'
import { errorMessage } from '../../api/workstation'
import { listUnitNatures, saveUnitNature } from '../../application/crm'

const emit = defineEmits<{ close: []; changed: [] }>()
const items = shallowRef<UnitNature[]>([])
const draft = ref<UnitNature>()
const loading = ref(false)
const saving = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try { items.value = await listUnitNatures() }
  catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}

function openEditor(id?: string) {
  error.value = ''
  const item = items.value.find(nature => nature.id === id)
  draft.value = item ? { ...item } : {
    id: 'crm-unit-' + crypto.randomUUID(), name: '', enabled: true, version: 0,
  }
}

async function submit() {
  if (!draft.value?.name.trim() || saving.value) return
  saving.value = true
  error.value = ''
  try {
    await saveUnitNature(draft.value)
    draft.value = undefined
    ElMessage.success('单位性质已保存')
    emit('changed')
    await load()
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}

onMounted(load)
</script>

<template>
  <AdminDialog :model-value="true" title="单位性质管理" width="min(585px, 94vw)" class="admin-theme admin-dialog"
    append-to-body modal-class="admin-dialog-overlay" :show-close="!saving" :close-on-click-modal="!saving"
    :close-on-press-escape="!saving" @update:model-value="!$event && emit('close')">
    <div class="crm-nature-dialog">
      <header class="crm-nature-toolbar">
        <span>用于单位客户建档。停用后，已有客户仍保留该分类。</span>
        <ElButton :icon="RefreshRight" plain :loading="loading" :disabled="saving" @click="load">刷新</ElButton>
        <ElButton :icon="Plus" type="primary" :disabled="loading || saving" @click="openEditor()">新增分类</ElButton>
      </header>
      <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <ElForm v-if="draft" :disabled="saving" label-position="top" class="admin-form crm-nature-form" @submit.prevent="submit">
        <ElFormItem :label="draft.version ? '编辑分类名称' : '新分类名称'" for="crm-nature-name" required>
          <ElInput id="crm-nature-name" v-model="draft.name" :maxlength="100" />
        </ElFormItem>
        <div class="crm-nature-form-actions">
          <ElSwitch v-model="draft.enabled" aria-label="启用分类" active-text="启用" />
          <div class="admin-form-actions">
            <ElButton @click="draft = undefined">取消</ElButton>
            <ElButton type="primary" :icon="Check" native-type="submit" :loading="saving" :disabled="!draft.name.trim()">保存</ElButton>
          </div>
        </div>
      </ElForm>
      <ElTable v-loading="loading" class="admin-table" :data="items" row-key="id" max-height="335" empty-text="暂无分类">
        <ElTableColumn prop="name" label="分类名称" min-width="155" show-overflow-tooltip />
        <ElTableColumn label="状态" width="90" align="center">
          <template #default="{ row }">
            <ElTag :type="row.enabled ? 'success' : 'info'" effect="plain" size="small">{{ row.enabled ? '启用' : '停用' }}</ElTag>
          </template>
        </ElTableColumn>
        <ElTableColumn label="操作" width="86" align="right">
          <template #default="{ row }">
            <ElButton type="primary" link :icon="EditPen" :disabled="saving" @click="openEditor(row.id)">编辑</ElButton>
          </template>
        </ElTableColumn>
      </ElTable>
    </div>
  </AdminDialog>
</template>

<style scoped>
.crm-nature-dialog { display: grid; gap: var(--space-3); }
.crm-nature-toolbar, .crm-nature-form-actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--space-2); }
.crm-nature-toolbar span { flex: 1 1 210px; color: var(--el-text-color-secondary); font-size: 13px; }
.crm-nature-toolbar .el-button + .el-button { margin-inline-start: 0; }
.crm-nature-form { padding: var(--space-3); border-radius: var(--el-border-radius-base); background: var(--el-fill-color-light); }
.crm-nature-form-actions { justify-content: space-between; }
.crm-nature-form-actions .admin-form-actions { padding: 0; }
</style>
