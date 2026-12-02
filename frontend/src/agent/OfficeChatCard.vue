<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { ElButton } from 'element-plus'
import type { OfficeChatDraft } from '../api/chat-actions'
import type { Approval } from '../api/approvals'
import type { OfficeDetails } from '../api/office-requests'
import { errorMessage, WorkstationError } from '../api/workstation'
import { readOfficeChat, submitOfficeChat } from '../application/office-chat'
import { draftOfficeRequest } from '../application/office-requests'
import { approvalStatuses } from '../application/approvals'
import { viewer } from '../application/session'
import OfficeRequestForm from '../ui/office/OfficeRequestForm.vue'

const props = defineProps<{ draft: OfficeChatDraft; conversationId: string; turnId: string }>()
const binding = computed(() => ({ conversationId: props.conversationId, turnId: props.turnId }))
const receipt = shallowRef<Approval | null>(null), initial = shallowRef<Partial<OfficeDetails>>()
const open = ref(false), busy = ref(false), error = ref(''), draftWarning = ref('')
let revision = 0
async function load(wantForm = false) {
  if (busy.value) return
  const token = revision
  busy.value = true
  error.value = ''
  try {
    const value = await readOfficeChat(binding.value)
    if (revision !== token) return
    if (value.source !== props.draft.fields.source) throw new Error('办理卡与当前原话不符，请重开对话')
    receipt.value = value.receipt
    if (!wantForm || receipt.value) return
    if (!initial.value) {
      try {
        const fields = await draftOfficeRequest(value.source)
        if (revision !== token) return
        initial.value = fields
      } catch (e) {
        if (revision !== token || !viewer.value) return
        draftWarning.value = errorMessage(e) + '。可按原话手填申请。'
        initial.value = {}
      }
    }
    open.value = true
  } catch (e) {
    if (revision === token) { receipt.value = null; error.value = errorMessage(e) }
  } finally { if (revision === token) busy.value = false }
}
watch([binding, () => viewer.value?.employeeId], () => {
  revision++
  receipt.value = null; initial.value = undefined; open.value = false
  busy.value = false; draftWarning.value = ''
  if (viewer.value && props.conversationId) void load()
}, { immediate: true })
onBeforeUnmount(() => { revision++ })
function review() { void load(true) }
async function submit(key: string, details: OfficeDetails, file?: File) {
  const token = revision, item = binding.value
  try {
    return await submitOfficeChat(item, key, details, file)
  } catch (e) {
    // A lost response can follow a committed write. Only this employee's bound receipt counts.
    if (token !== revision) throw e
    if (e instanceof WorkstationError && e.status >= 400 && e.status < 500 && e.status !== 409) throw e
    const saved = await readOfficeChat(item).catch(() => undefined)
    if (token === revision && saved?.receipt) {
      if (e instanceof WorkstationError && e.status === 409) {
        open.value = false
        receipt.value = saved.receipt
        error.value = '该办理项已有申请。请查看原回执核对已提交的内容。'
        throw e
      }
      return saved.receipt
    }
    throw e
  }
}
function submitted() { open.value = false; void load() }
defineExpose({ review })
</script>
<template>
  <section class="office-chat-card" aria-label="办公申请核对卡" :aria-busy="busy">
    <header><strong>本人办公申请</strong><span>{{ receipt ? approvalStatuses[receipt.status] : busy ? '正在核对' : '待核对' }}</span></header>
    <p>{{ receipt?.item.title ?? draft.fields.source }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="draftWarning && !receipt" role="status">{{ draftWarning }}</p>
    <RouterLink v-if="receipt" :to="{ name: 'my-approvals', query: { id: receipt.id } }">查看申请回执</RouterLink>
    <ElButton v-else :loading="busy" type="primary" plain @click="review">核对申请</ElButton>
    <OfficeRequestForm v-if="initial && !receipt" :open="open" :initial-fields="initial" :submit-request="submit"
      @close="open = false" @submitted="submitted" />
  </section>
</template>
<style scoped>
.office-chat-card { max-width: 640px; padding: 14px 16px; border: 1px solid var(--line); border-radius: 10px; background: var(--surface); overflow-wrap: anywhere; }
header { display: flex; justify-content: space-between; align-items: baseline; gap: 8px; }
header span { color: var(--muted); font-size: 12px; }
p { margin: 9px 0; white-space: pre-wrap; }
a { color: var(--el-color-primary); }
[role=alert] { color: var(--el-color-danger); }
</style>
