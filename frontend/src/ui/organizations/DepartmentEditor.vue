<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { reactive, ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { Employee, Organization, OrganizationInput } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { newDepartmentId, saveDepartment } from '../../application/organizations'
import ManagerSelect from './ManagerSelect.vue'

const props = defineProps<{ department?: Organization; initialParent: string | null; parents: Organization[];
  allowRoot: boolean; managers: Employee[]; organizations: Organization[] }>()
const emit = defineEmits<{ close: []; saved: [id: string] }>()
const id = props.department?.id ?? newDepartmentId()
const draft = reactive({ displayName: props.department?.displayName ?? '',
  parentId: props.department ? props.department.parentOrganizationId : props.initialParent,
  responsibilities: props.department?.responsibilities ?? '', manager: props.department?.managerPersonId ?? null })
const secretManager = Boolean(props.department?.managerAssigned && !props.department.managerPersonId)
const clearSecretManager = ref(false)
const saving = ref(false)
const error = ref('')

async function submit() {
  if (saving.value) return
  saving.value = true
  error.value = ''
  const input: OrganizationInput = { id, displayName: draft.displayName, parentOrganizationId: draft.parentId }
  if (!props.department || draft.responsibilities.trim() !== (props.department.responsibilities ?? '')) {
    input.responsibilities = draft.responsibilities
  }
  if (!props.department || clearSecretManager.value || draft.manager !== props.department.managerPersonId) {
    input.managerPersonId = draft.manager
  }
  try {
    await saveDepartment(input, Boolean(props.department))
    emit('saved', id)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" :title="department ? '编辑部门' : '新增部门'" width="min(560px, calc(100% - 32px))" align-center append-to-body
    :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving" destroy-on-close
    @close="emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="saving" @submit.prevent="submit">
      <ElFormItem label="部门名称" for="department-name" required>
        <ElInput id="department-name" v-model="draft.displayName" placeholder="例如 运营部" />
      </ElFormItem>
      <ElFormItem label="上级部门" for="department-parent">
        <ElSelect popper-class="admin-theme admin-select-menu" id="department-parent" :model-value="draft.parentId ?? ''" :empty-values="[null, undefined]" filterable
          @update:model-value="draft.parentId = $event || null">
          <ElOption v-if="allowRoot || department?.parentOrganizationId === null" label="顶级部门" value="" />
          <ElOption v-if="department?.parentOrganizationId && !parents.some(parent => parent.id === department?.parentOrganizationId)"
            label="保留当前上级部门" :value="department.parentOrganizationId" />
          <ElOption v-for="parent in parents" :key="parent.id" :label="parent.displayName" :value="parent.id" />
        </ElSelect>
      </ElFormItem>
      <ElFormItem label="负责人" for="department-manager">
        <ManagerSelect id="department-manager" v-model="draft.manager" :candidates="managers" :organizations="organizations" :current="department" />
        <div v-if="secretManager && !draft.manager" class="org-field-hint">
          <template v-if="clearSecretManager">
            保存后将清空负责人。<ElButton class="admin-row-action" type="primary" link @click="clearSecretManager = false">撤销</ElButton>
          </template>
          <template v-else>
            当前负责人不在可查看范围内。<ElButton class="admin-row-action" type="primary" link @click="clearSecretManager = true">清空负责人</ElButton>
          </template>
        </div>
      </ElFormItem>
      <ElFormItem label="部门职责" for="department-responsibilities">
        <ElInput id="department-responsibilities" v-model="draft.responsibilities" type="textarea" :rows="5" maxlength="2000"
          show-word-limit placeholder="说明部门负责的工作、可分派的任务，以及与其他部门的分工。" />
      </ElFormItem>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="emit('close')">取消</ElButton>
        <ElButton class="admin-action" :icon="Check" type="primary" native-type="submit" :loading="saving" :disabled="!draft.displayName.trim()">保存</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
