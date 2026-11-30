<script setup lang="ts">
import { ref } from 'vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput } from 'element-plus'
import type { Allocation, FlowView } from '../../api/finance'
import { errorMessage } from '../../api/workstation'
import { financeActions } from '../../application/finance'
import { invoiceAmount } from '../../application/invoices'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = defineProps<{ original: Allocation; currency: string }>()
const emit = defineEmits<{ close: []; reversed: [result: FlowView] }>()
const reason = ref(''), busy = ref(false), error = ref('')
let submittedReason = '', requestId = ''
async function reverse() {
  const value = reason.value.trim()
  if (!value || value.length > 500 || busy.value) return
  // A retry of the same confirmation must keep its request ID if the response was lost.
  if (submittedReason !== value) { requestId = crypto.randomUUID(); submittedReason = value }
  busy.value = true; error.value = ''
  try { emit('reversed', await financeActions.reverse(props.original.flowId, props.original.id, requestId, value)) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>
<template>
  <AdminDialog :model-value="true" title="冲正核销回执" width="min(530px,94vw)" :show-close="!busy"
    :close-on-click-modal="false" :close-on-press-escape="!busy" @update:model-value="!$event && !busy && emit('close')">
    <ElForm label-position="top" :disabled="busy" @submit.prevent="reverse">
      <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <dl class="finance-reversal-facts">
        <div><dt>原回执号</dt><dd>{{original.id}}</dd></div>
        <div><dt>银行流水号</dt><dd>{{original.reference}}</dd></div>
        <div><dt>发票号码</dt><dd>{{original.invoiceNumber}}</dd></div>
        <div><dt>整笔冲回金额</dt><dd><strong>{{invoiceAmount(original.amount)}} {{currency}}</strong></dd></div>
      </dl>
      <p class="finance-muted">确认后，流水和发票各恢复上述可核销金额，保留原回执及冲正记录。</p>
      <ElFormItem label="冲正原因" required><ElInput v-model="reason" aria-label="冲正原因" type="textarea"
        :rows="3" maxlength="500" show-word-limit placeholder="说明本次核销需要冲回的原因" /></ElFormItem>
      <div class="finance-dialog-actions"><ElButton :disabled="busy" @click="emit('close')">取消</ElButton>
        <ElButton native-type="submit" type="danger" :disabled="!reason.trim()" :loading="busy">确认冲正</ElButton></div>
    </ElForm>
  </AdminDialog>
</template>
