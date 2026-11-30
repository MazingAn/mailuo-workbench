<script setup lang="ts">
import { confirmAction } from '../primitives/confirm-action'
import AdminDrawer from '../primitives/AdminDrawer.vue'
import { computed, ref } from 'vue'
import { EditPen, Plus } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElTabPane, ElTabs, ElTag, vLoading } from 'element-plus'
import type { DirectorySnapshot, Employee } from '../../api/contracts'
import { currentPositionsByPerson } from '../../application/directory'
import { errorMessage } from '../../api/workstation'
import { accountManageable, employmentLabels, genderLabels, offboardingAllowed, profileEditable, profileReadable, setAccountEnabled } from '../../application/employees'
import type { AccountOperation } from '../../application/employees'
import AccountEditor from './AccountEditor.vue'
import EmployeeAppointments from './EmployeeAppointments.vue'
import OffboardingDialog from './OffboardingDialog.vue'

const props = defineProps<{ employee: Employee; snapshot: DirectorySnapshot; loading: boolean; editingProfile: boolean }>()
const emit = defineEmits<{ close: []; edit: []; changed: [message?: string] }>()
const tab = ref(profileReadable(props.employee) ? 'profile' : 'account')
const accountOperation = ref<AccountOperation>()
const offboarding = ref(false)
const accountBusy = ref(false)
const canDismiss = computed(() => !props.editingProfile && !accountBusy.value && !accountOperation.value && !offboarding.value)
const error = ref('')
const profile = computed(() => profileReadable(props.employee) ? props.employee.profile : null)
const positions = computed(() => profile.value ? currentPositionsByPerson(props.snapshot).get(props.employee.id)?.join('、') : undefined)
const isLeft = computed(() => profile.value?.employmentStatus === 'LEFT')
const department = computed(() => props.snapshot.organizations.find(org => org.id === profile.value?.homeOrganizationId)?.displayName
  ?? profile.value?.homeOrganizationId ?? '未分配部门')

function accountSaved(message: string) {
  accountOperation.value = undefined
  emit('changed', message)
}

function closeOffboarding(refresh: boolean) {
  offboarding.value = false
  if (refresh) emit('changed')
}

function offboardingSaved(message: string) {
  offboarding.value = false
  emit('changed', message)
}

async function toggleAccount() {
  if (accountBusy.value || props.loading) return
  accountBusy.value = true
  error.value = ''
  const enabling = !props.employee.enabled
  try {
    if (!enabling) await confirmAction(`停用后，${props.employee.displayName}将无法登录。`, '停用登录账号', {
      type: 'warning', confirmButtonText: '停用账号', cancelButtonText: '取消',
      customClass: 'admin-theme admin-confirm', modalClass: 'admin-dialog-overlay',
    })
    await setAccountEnabled(props.employee.id, enabling)
    emit('changed', enabling ? '账号已启用' : '账号已停用')
  } catch (failure) {
    if (failure !== 'cancel' && failure !== 'close') error.value = errorMessage(failure)
  } finally { accountBusy.value = false }
}
</script>

<template>
  <AdminDrawer class="admin-theme admin-drawer employee-detail-drawer" modal-class="admin-dialog-overlay" :model-value="true" title="员工档案" size="min(370px, 100%)" append-to-body
    :close-on-click-modal="canDismiss" :close-on-press-escape="canDismiss"
    :show-close="!accountBusy" @close="emit('close')">
    <div v-loading="loading" class="employee-detail-content">
      <div class="mw-person-identity"><span class="mw-person-avatar">{{ Array.from(employee.displayName)[0] }}</span><h2>{{ employee.displayName }}</h2><p v-if="profile">{{ department }}<template v-if="positions"> · {{ positions }}</template></p><p v-else>登录账号资料</p></div>
      <div class="employee-detail-intro">
        <span class="employee-muted">员工编号 {{ employee.id }}</span>
        <ElTag v-if="profile" size="small" effect="plain" :type="profile.employmentStatus === 'ACTIVE' ? 'success' : 'info'">
          {{ employmentLabels[profile.employmentStatus] }}
        </ElTag>
        <ElButton v-if="offboardingAllowed(employee)" class="admin-action employee-offboard-entry" type="danger" plain
          :disabled="loading" @click="offboarding = true">办理离职</ElButton>
      </div>

      <ElTabs v-model="tab">
        <ElTabPane v-if="profile" name="profile" label="员工档案">
          <div class="employee-section-heading">
            <h3>基本信息</h3>
            <ElButton v-if="profileEditable(employee)" class="admin-action" :icon="EditPen" :disabled="loading" type="primary" plain @click="emit('edit')">编辑档案</ElButton>
          </div>
          <dl class="employee-facts">
            <div><dt>归属部门</dt><dd>{{ department }}</dd></div>
            <div><dt>入职日期</dt><dd>{{ profile.hireDate || '—' }}</dd></div>
            <div><dt>性别</dt><dd>{{ genderLabels[profile.gender] }}</dd></div>
            <div><dt>工作电话</dt><dd>{{ profile.workPhone || '—' }}</dd></div>
            <div><dt>工作邮箱</dt><dd>{{ profile.workEmail || '—' }}</dd></div>
            <div><dt>专业特长</dt><dd>{{ profile.specialties.join('、') || '—' }}</dd></div>
            <div><dt>标签</dt><dd>{{ profile.tags.join('、') || '—' }}</dd></div>
            <div class="span-full"><dt>备注</dt><dd class="employee-notes">{{ profile.notes || '—' }}</dd></div>
          </dl>
        </ElTabPane>
        <ElTabPane v-if="profile" name="appointments" label="任职" lazy>
          <EmployeeAppointments :employee="employee" :snapshot="snapshot" @saved="emit('changed', $event)" />
        </ElTabPane>
        <ElTabPane name="account" label="登录账号" lazy>
          <div class="employee-section-heading"><h3>登录信息</h3></div>
          <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
          <dl class="employee-facts">
            <div><dt>登录名</dt><dd>{{ employee.username || '—' }}</dd></div>
            <div><dt>账号状态</dt><dd>{{ !employee.username ? '未开户' : employee.enabled ? '已启用' : '已停用' }}</dd></div>
          </dl>
          <div v-if="accountManageable(employee)" class="employee-actions">
            <template v-if="employee.username">
              <ElButton class="admin-action" plain :disabled="accountBusy || loading" @click="accountOperation = 'rename'">修改登录名</ElButton>
              <ElButton class="admin-action" plain :disabled="accountBusy || loading" @click="accountOperation = 'reset'">重置密码</ElButton>
              <ElButton v-if="employee.enabled || !isLeft" class="admin-action" :type="employee.enabled ? 'danger' : 'primary'" plain
                :loading="accountBusy" :disabled="loading" @click="toggleAccount">{{ employee.enabled ? '停用账号' : '启用账号' }}</ElButton>
            </template>
            <ElButton v-else-if="!isLeft" class="admin-action" :icon="Plus" :disabled="loading" type="primary" @click="accountOperation = 'open'">开通账号</ElButton>
          </div>
        </ElTabPane>
      </ElTabs>
    </div>
  </AdminDrawer>

  <AccountEditor v-if="accountOperation && accountManageable(employee)" :employee="employee" :operation="accountOperation"
    @close="accountOperation = undefined" @saved="accountSaved" />
  <OffboardingDialog v-if="offboarding && offboardingAllowed(employee)" :employee="employee" :organizations="snapshot.organizations"
    @close="closeOffboarding" @saved="offboardingSaved" />
</template>
