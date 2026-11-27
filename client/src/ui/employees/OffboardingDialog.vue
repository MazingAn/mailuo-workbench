<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElSelectV2 } from 'element-plus'
import type { Employee, OffboardingPreview, Organization } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { confirmOffboarding, previewOffboarding } from '../../application/employees'

const props = defineProps<{ employee: Employee; organizations: Organization[] }>()
const emit = defineEmits<{ close: [refresh: boolean]; saved: [message: string] }>()
const plan = shallowRef<OffboardingPreview>()
const assignments = reactive(new Map<string, string>())
const loading = ref(false)
const saving = ref(false)
const stale = ref(false)
const attempted = ref(false)
const error = ref('')
const departments = computed(() => new Map(props.organizations.map(org => [org.id, org.displayName])))
const recipientOptions = computed(() => plan.value?.recipients.map(person => ({ value: person.id, label: `${person.displayName} · ${person.id}` })) ?? [])
const canConfirm = computed(() => !!plan.value && !stale.value && !loading.value
  && plan.value.tasks.every(task => assignments.has(task.id)))

async function load() {
  if (loading.value || saving.value) return
  loading.value = true
  error.value = ''
  try {
    const next = await previewOffboarding(props.employee.id)
    const priorVersions = new Map(plan.value?.tasks.map(task => [task.id, task.version]))
    const recipients = new Set(next.recipients.map(person => person.id))
    const retained = next.tasks.flatMap(task => {
      const recipient = assignments.get(task.id)
      return recipient && recipients.has(recipient) && priorVersions.get(task.id) === task.version ? [[task.id, recipient] as const] : []
    })
    assignments.clear()
    for (const [taskId, recipient] of retained) assignments.set(taskId, recipient)
    plan.value = next
    stale.value = false
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}

async function confirm() {
  if (!plan.value || !canConfirm.value || saving.value) return
  saving.value = true
  attempted.value = true
  error.value = ''
  try {
    await confirmOffboarding(props.employee.id, plan.value, assignments)
    emit('saved', '离职交接已完成')
  } catch (failure) {
    stale.value = true
    error.value = errorMessage(failure)
  } finally { saving.value = false }
}

onMounted(load)
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" :title="`离职交接 · ${employee.displayName}`" width="min(690px, calc(100% - 32px))"
    align-center append-to-body :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving"
    @close="emit('close', attempted)">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取离职交接清单…</p>
    <template v-else-if="plan">
      <p v-if="stale" class="employee-muted">重新预览后可继续办理剩余事项。</p>
      <dl class="employee-facts offboarding-facts">
        <div><dt>登录账号</dt><dd>{{ plan.accountEnabled ? '将停用' : '无启用账号' }}</dd></div>
        <div><dt>当前任职</dt><dd>结束 {{ plan.appointmentCount }} 项</dd></div>
        <div><dt>未来任职</dt><dd>撤销 {{ plan.futureAppointmentCount }} 项</dd></div>
      </dl>
      <div class="employee-section-heading"><h3>待交接任务（{{ plan.tasks.length }}）</h3></div>
      <ElAlert v-if="plan.tasks.length && !plan.recipients.length" class="admin-form-error" type="warning"
        title="当前范围内暂无可接手的员工" :closable="false" show-icon />
      <p v-else-if="!plan.tasks.length" class="employee-muted">没有待交接的任务。</p>
      <div v-if="plan.tasks.length" class="offboarding-tasks">
        <div v-for="task in plan.tasks" :key="task.id" class="offboarding-task">
          <div class="offboarding-task-title"><strong>{{ task.title }}</strong>
            <small class="employee-muted">{{ departments.get(task.organizationId) ?? task.organizationId }}</small></div>
          <ElSelectV2 popper-class="admin-theme admin-select-menu" :model-value="assignments.get(task.id)" :options="recipientOptions" :disabled="saving || stale || !recipientOptions.length"
            filterable placeholder="搜索接手人" :aria-label="`为${task.title}选择接手人`" @update:model-value="assignments.set(task.id, $event)" />
        </div>
      </div>
    </template>
    <div class="admin-form-actions">
      <ElButton class="admin-action" plain :disabled="saving" @click="emit('close', attempted)">关闭</ElButton>
      <ElButton class="admin-action" plain v-if="stale || (error && !plan)" :loading="loading" @click="load">重新预览</ElButton>
      <ElButton class="admin-action" type="danger" :loading="saving" :disabled="!canConfirm" @click="confirm">确认离职并交接</ElButton>
    </div>
  </AdminDialog>
</template>
