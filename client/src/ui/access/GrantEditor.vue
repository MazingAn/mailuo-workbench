<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, reactive, ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { AccessRole, GrantScope } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { grantInput, grantRole, grantScopeLabels, isDepartmentScope } from '../../application/access'

const props = defineProps<{ personId: string; personLabel: string; roles: AccessRole[]; departments: { value: string; label: string }[] }>()
const emit = defineEmits<{ close: []; saved: [message: string] }>()
const draft = reactive({ personId: props.personId, roleId: '', scope: 'SELF' as GrantScope, organizationIds: [] as string[], expiry: '' })
const saving = ref(false)
const error = ref('')
let pending: { payload: string; requestId: string } | undefined
const departmentScope = computed(() => isDepartmentScope(draft.scope))
const enabledRoles = computed(() => props.roles.filter(role => role.enabled))
const canSave = computed(() => draft.roleId && (!departmentScope.value || draft.organizationIds.length))
const needsGlobalScope = computed(() => draft.scope !== 'ALL'
  && enabledRoles.value.some(role => role.id === draft.roleId && role.permissions.includes('permissions.manage')))
const selfFinanceScope = computed(() => draft.scope === 'SELF'
  && enabledRoles.value.some(role => role.id === draft.roleId && role.permissions.includes('finance.reconcile')))

async function submit() {
  if (saving.value || !canSave.value) return
  saving.value = true
  error.value = ''
  try {
    const input = grantInput(draft)
    const payload = JSON.stringify(input)
    if (pending?.payload !== payload) pending = { payload, requestId: crypto.randomUUID() }
    const receipt = await grantRole(input, pending.requestId)
    if (!receipt?.id) throw new Error('尚未取得授权回执，请核对该员工的授权记录。')
    emit('saved', '角色已分配，授权编号 ' + receipt.id)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" title="分配角色"
    width="min(520px, calc(100% - 32px))" align-center append-to-body :show-close="!saving" :close-on-click-modal="false"
    :close-on-press-escape="!saving" @close="emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="saving" @submit.prevent="submit">
      <ElFormItem label="授权员工" for="access-grant-person">
        <ElInput id="access-grant-person" :model-value="personLabel" readonly />
      </ElFormItem>
      <div class="admin-form-grid">
        <ElFormItem label="角色" for="access-grant-role" required>
          <ElSelect id="access-grant-role" v-model="draft.roleId" popper-class="admin-theme admin-select-menu" filterable placeholder="选择角色">
            <ElOption v-for="role in enabledRoles" :key="role.id" :value="role.id" :label="`${role.name} · ${role.id}`" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="授权范围" for="access-grant-scope" required>
          <ElSelect id="access-grant-scope" v-model="draft.scope" popper-class="admin-theme admin-select-menu">
            <ElOption v-for="(label, scope) in grantScopeLabels" :key="scope" :value="scope" :label="label" />
          </ElSelect>
        </ElFormItem>
      </div>
      <p v-if="needsGlobalScope" class="access-scope-note">此角色的权限配置功能在「全公司」范围内生效。</p>
      <p v-if="selfFinanceScope" class="access-scope-note">资金核销按归属部门办理。要启用该权限，请选择部门、部门及下级或全公司范围。</p>
      <ElFormItem v-if="departmentScope" label="授权部门" for="access-grant-departments" required>
        <ElSelect id="access-grant-departments" v-model="draft.organizationIds" popper-class="admin-theme admin-select-menu"
          multiple filterable allow-create default-first-option :reserve-keyword="false" placeholder="搜索部门或输入部门编号后按回车">
          <ElOption v-for="dept in departments" :key="dept.value" :value="dept.value" :label="dept.label" />
        </ElSelect>
      </ElFormItem>
      <ElFormItem label="有效至" for="access-grant-expiry">
        <ElInput id="access-grant-expiry" v-model="draft.expiry" placeholder="例如 2026.12.31 18:00，留空长期有效" />
      </ElFormItem>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="emit('close')">取消</ElButton>
        <ElButton class="admin-action" :icon="Check" type="primary" native-type="submit" :loading="saving" :disabled="!canSave">确认分配</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
