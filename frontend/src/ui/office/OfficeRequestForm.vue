<script setup lang="ts">
import { computed, reactive, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import AdminDialog from '../primitives/AdminDialog.vue'
import OfficeRequestDictation from './OfficeRequestDictation.vue'
import type { OfficeDetails, OfficeKind } from '../../api/office-requests'
import { submitOfficeRequest } from '../../application/office-requests'
import { errorMessage } from '../../api/workstation'

const props = defineProps<{ open: boolean; initialFields?: Partial<OfficeDetails>; submitRequest?: typeof submitOfficeRequest }>()
const emit = defineEmits<{ close: []; submitted: [request: { id: string }] }>()
function empty() {
  return { kind: 'REIMBURSEMENT' as OfficeKind, reason: '', amount: '', voucher: '',
    startAt: '', endAt: '', leaveType: '', overtimeBasis: '' }
}
const draft = reactive(empty())
if (props.initialFields) Object.assign(draft, Object.fromEntries(
  Object.entries(props.initialFields).filter(([name, value]) => Object.hasOwn(draft, name) && typeof value === 'string')))
const options: Record<OfficeKind, string> = { REIMBURSEMENT: '报销', LEAVE: '请假', COMP_TIME: '调休' }
const key = ref(crypto.randomUUID())
const attachment = shallowRef<File>()
const busy = ref(false)
const error = ref('')
const fileInput = ref<HTMLInputElement>()
function applyDraft(suggestion: Partial<OfficeDetails> & {kind: OfficeKind}) {
  draft.kind = suggestion.kind
  for (const name of ['reason', 'amount', 'voucher', 'startAt', 'endAt', 'leaveType', 'overtimeBasis'] as const) {
    const value = suggestion[name]
    if (!draft[name].trim() && value) draft[name] = value
  }
}
const valid = computed(() => {
  if (!draft.reason.trim()) return false
  if (draft.kind === 'REIMBURSEMENT') return /^\d{1,12}(\.\d{1,2})?$/.test(draft.amount)
      && Number(draft.amount) > 0 && !!(draft.voucher.trim() || attachment.value)
  return !!draft.startAt && draft.endAt > draft.startAt
      && !!(draft.kind === 'LEAVE' ? draft.leaveType : draft.overtimeBasis).trim()
})

function selectFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!file.size || file.size > 4 * 1024 * 1024 || !/\.(pdf|png|jpe?g)$/i.test(file.name)) {
    error.value = '请选择 4 MB 以内的 PDF、PNG 或 JPEG 凭据'
    return
  }
  attachment.value = file
  error.value = ''
}
async function submit() {
  if (busy.value || !valid.value) return
  busy.value = true
  error.value = ''
  try {
    const details: OfficeDetails = {kind: draft.kind, reason: draft.reason.trim()}
    if (draft.kind === 'REIMBURSEMENT') {
      details.amount = draft.amount
      details.voucher = draft.voucher.trim() || undefined
    } else {
      details.startAt = draft.startAt
      details.endAt = draft.endAt
      if (draft.kind === 'LEAVE') details.leaveType = draft.leaveType.trim()
      else details.overtimeBasis = draft.overtimeBasis.trim()
    }
    const send = props.submitRequest ?? submitOfficeRequest
    const result = await send(key.value, details, draft.kind === 'REIMBURSEMENT' ? attachment.value : undefined)
    Object.assign(draft, empty())
    attachment.value = undefined
    key.value = crypto.randomUUID()
    emit('submitted', result)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>
<template>
  <AdminDialog :model-value="open" title="发起申请" width="min(540px, 94vw)" :show-close="!busy"
    :close-on-click-modal="false" :close-on-press-escape="!busy" @update:model-value="!$event && !busy && emit('close')">
    <ElForm id="office-request-form" label-position="top" :disabled="busy" @submit.prevent="submit">
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <OfficeRequestDictation :key="key" :active="open" :disabled="busy" @apply="applyDraft" />
      <ElFormItem label="申请类型" required>
        <ElSelect v-model="draft.kind" aria-label="申请类型" @change="error = ''">
          <ElOption v-for="(label, type) in options" :key="type" :value="type" :label="label" />
        </ElSelect>
      </ElFormItem>
      <template v-if="draft.kind === 'REIMBURSEMENT'">
        <ElFormItem label="报销金额（元）" required>
          <ElInput v-model="draft.amount" inputmode="decimal" aria-label="报销金额" placeholder="0.00" maxlength="15" />
        </ElFormItem>
        <ElFormItem label="报销凭据" required>
          <ElInput v-model="draft.voucher" aria-label="凭据编号或说明" placeholder="填写凭据编号或说明，也可以上传原件" maxlength="300" />
          <div class="office-file">
            <input ref="fileInput" type="file" hidden accept=".pdf,.png,.jpg,.jpeg" @change="selectFile">
            <ElButton size="small" @click="fileInput?.click()">{{ attachment ? '更换原件' : '选择原件' }}</ElButton>
            <span>{{ attachment?.name || 'PDF、PNG 或 JPEG，最大 4 MB' }}</span>
            <ElButton v-if="attachment" link @click="attachment = undefined">移除</ElButton>
          </div>
        </ElFormItem>
      </template>
      <template v-else>
        <ElFormItem v-if="draft.kind === 'LEAVE'" label="假别" required>
          <ElInput v-model="draft.leaveType" aria-label="假别" placeholder="例如年假、事假" maxlength="40" />
        </ElFormItem>
        <ElFormItem v-else label="调休依据" required>
          <ElInput v-model="draft.overtimeBasis" aria-label="调休依据" placeholder="填写加班日期、时段或登记编号" maxlength="300" />
        </ElFormItem>
        <div class="office-dates">
          <ElFormItem label="开始时间" required><input v-model="draft.startAt" type="datetime-local" aria-label="开始时间" :disabled="busy" required></ElFormItem>
          <ElFormItem label="结束时间" required><input v-model="draft.endAt" type="datetime-local" aria-label="结束时间" :min="draft.startAt" :disabled="busy" required></ElFormItem>
        </div>
      </template>
      <ElFormItem label="申请事由" required>
        <ElInput v-model="draft.reason" type="textarea" :rows="3" maxlength="2000" aria-label="申请事由"
          :placeholder="draft.kind === 'REIMBURSEMENT' ? '说明这笔费用的用途' : '填写本次申请的原因'" />
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="busy" @click="emit('close')">关闭</ElButton>
      <ElButton type="primary" :loading="busy" :disabled="!valid" @click="submit">提交审批</ElButton>
    </template>
  </AdminDialog>
</template>
<style scoped>
.office-file { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-top: 8px; min-width: 0; }
.office-file span { overflow-wrap: anywhere; color: var(--el-text-color-secondary); font-size: 12px; }
.office-dates { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(190px,100%), 1fr)); gap: 0 14px; }
.office-dates input { width: 100%; min-width: 0; box-sizing: border-box; padding: 0 10px; min-height: 34px; border: 1px solid var(--el-border-color); border-radius: 4px; color: var(--el-text-color-primary); font: inherit; }
</style>
