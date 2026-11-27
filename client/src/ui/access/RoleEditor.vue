<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { reactive, ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElSwitch } from 'element-plus'
import type { AccessRole, PermissionModule } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { saveRole } from '../../application/access'
import PermissionCatalog from './PermissionCatalog.vue'

const props = defineProps<{ role?: AccessRole; actions: string[]; modules: PermissionModule[]; existingIds: string[] }>()
const emit = defineEmits<{ close: []; saved: [message: string] }>()
const draft = reactive<AccessRole>(props.role
  ? { ...props.role, permissions: [...props.role.permissions] }
  : { id: '', name: '', permissions: [], enabled: true, version: 0 })
const saving = ref(false)
const error = ref('')

async function submit() {
  if (saving.value) return
  error.value = ''
  if (!props.role && props.existingIds.includes(draft.id.trim())) {
    error.value = '角色编码已存在'
    return
  }
  saving.value = true
  try {
    await saveRole(draft)
    emit('saved', props.role ? '角色已更新' : '角色已新增')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" :title="role ? '编辑角色' : '新增角色'"
    width="min(680px, calc(100% - 32px))" align-center append-to-body :show-close="!saving" :close-on-click-modal="false"
    :close-on-press-escape="!saving" @close="emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="saving" @submit.prevent="submit">
      <div class="admin-form-grid">
        <ElFormItem label="角色名称" for="access-role-name" required>
          <ElInput id="access-role-name" v-model="draft.name" maxlength="200" placeholder="例如 部门资料管理员" />
        </ElFormItem>
        <ElFormItem label="角色编码" for="access-role-id" required>
          <ElInput id="access-role-id" v-model="draft.id" :disabled="!!role" maxlength="128" placeholder="输入角色编码" />
        </ElFormItem>
      </div>
      <ElFormItem label="启用角色" for="access-role-enabled">
        <ElSwitch id="access-role-enabled" v-model="draft.enabled" aria-label="启用角色" />
      </ElFormItem>
      <PermissionCatalog v-model="draft.permissions" :actions="actions" :modules="modules" editable />
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="emit('close')">取消</ElButton>
        <ElButton class="admin-action" :icon="Check" type="primary" native-type="submit" :loading="saving"
          :disabled="!draft.id.trim() || !draft.name.trim()">保存角色</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
