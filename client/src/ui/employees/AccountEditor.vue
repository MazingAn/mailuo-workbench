<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput } from 'element-plus'
import type { Employee } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { saveEmployeeAccount } from '../../application/employees'
import type { AccountOperation } from '../../application/employees'

const props = defineProps<{ employee: Employee; operation: AccountOperation }>()
const emit = defineEmits<{ close: []; saved: [message: string] }>()
const labels = {
  open: { title: '开通登录账号', action: '开户', success: '登录账号已开通' },
  rename: { title: '修改登录名', action: '保存登录名', success: '登录名已更新' },
  reset: { title: '重置密码', action: '重置密码', success: '密码已重置' },
}
const copy = labels[props.operation]
const username = ref(props.employee.username ?? '')
const password = ref('')
const busy = ref(false)
const error = ref('')

function close() {
  password.value = ''
  emit('close')
}

async function submit() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await saveEmployeeAccount(props.employee.id, props.operation, username.value, password.value)
    password.value = ''
    emit('saved', copy.success)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" :title="`${copy.title} · ${employee.displayName}`" width="min(460px, calc(100% - 32px))"
    align-center append-to-body :show-close="!busy" :close-on-click-modal="false" :close-on-press-escape="!busy" @close="close">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="busy" @submit.prevent="submit">
      <ElFormItem v-if="operation !== 'reset'" label="登录名" for="employee-username" required>
        <ElInput id="employee-username" v-model="username" maxlength="128" autocomplete="off" />
      </ElFormItem>
      <ElFormItem v-if="operation !== 'rename'" :label="operation === 'open' ? '初始密码' : '新密码'" for="employee-password" required>
        <ElInput id="employee-password" v-model="password" type="password" show-password maxlength="256"
          autocomplete="new-password" placeholder="12 到 256 个字符" />
      </ElFormItem>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="close">取消</ElButton>
        <ElButton class="admin-action" :icon="Check" native-type="submit" type="primary" :loading="busy"
          :disabled="(operation !== 'reset' && !username.trim()) || (operation !== 'rename' && password.length < 12)">{{ copy.action }}</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
