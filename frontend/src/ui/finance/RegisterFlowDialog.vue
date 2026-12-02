<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElAlert, ElButton, ElDatePicker, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { FinanceOrganization, FlowInput, FlowView, InvoiceBalance } from '../../api/finance'
import { errorMessage } from '../../api/workstation'
import { cents, directionForInvoice, financeActions, flowLabels, isRefund } from '../../application/finance'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = defineProps<{ organizations: FinanceOrganization[]; organizationId: string; invoice?: InvoiceBalance }>()
const emit = defineEmits<{ close: []; saved: [view: FlowView] }>()
const now = new Date()
const today = [now.getFullYear(), String(now.getMonth() + 1).padStart(2,'0'), String(now.getDate()).padStart(2,'0')].join('-')
const form = ref<FlowInput>({organizationId:props.organizationId, direction:props.invoice ? directionForInvoice(props.invoice) : 'RECEIPT',
  bookedOn:today, reference:'', counterparty:props.invoice?.counterparty ?? '', currency:props.invoice?.currency ?? 'CNY', amount:'', notes:null})
const id = crypto.randomUUID(), busy = ref(false), error = ref('')
const valid = computed(() => !!form.value.organizationId && !!form.value.bookedOn && form.value.bookedOn <= today
  && !!form.value.reference.trim() && !!form.value.counterparty.trim() && /^[A-Za-z]{3}$/.test(form.value.currency) && (cents(form.value.amount) ?? 0n) > 0n)
async function save() {
  if (!valid.value || busy.value) return
  busy.value = true; error.value = ''
  try {
    const view = await financeActions.register(id, {...form.value, reference:form.value.reference.trim(),
      counterparty:form.value.counterparty.trim(), currency:form.value.currency.toUpperCase(), notes:form.value.notes?.trim() || null})
    emit('saved',view)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>
<template>
  <AdminDialog :model-value="true" title="登记资金流水" width="min(570px,94vw)" :show-close="!busy"
    :close-on-click-modal="false" :close-on-press-escape="!busy" @update:model-value="!$event && !busy && emit('close')">
    <ElForm class="finance-form" label-position="top" :disabled="busy" @submit.prevent="save">
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <div class="finance-form-grid">
        <ElFormItem label="归属部门" required><ElSelect v-model="form.organizationId" aria-label="归属部门">
          <ElOption v-for="org in organizations" :key="org.id" :value="org.id" :label="org.name" />
        </ElSelect></ElFormItem>
        <ElFormItem label="收付方向" required><ElSelect v-model="form.direction" aria-label="收付方向">
          <ElOption v-for="(label,direction) in flowLabels" :key="direction" :value="direction" :label="label" />
        </ElSelect></ElFormItem>
        <ElFormItem label="记账日期" required><ElDatePicker v-model="form.bookedOn" aria-label="记账日期" value-format="YYYY-MM-DD" :disabled-date="(date: Date) => date > new Date()" /></ElFormItem>
        <ElFormItem label="银行流水号" required><ElInput v-model="form.reference" aria-label="银行流水号" maxlength="128" /></ElFormItem>
        <ElFormItem class="finance-full" label="交易对方" required><ElInput v-model="form.counterparty" aria-label="交易对方" maxlength="200" placeholder="与银行凭证一致的单位名称" /></ElFormItem>
        <ElFormItem label="流水金额" required><ElInput v-model="form.amount" aria-label="流水金额" inputmode="decimal" :placeholder="isRefund(form.direction)?'填写实际退款正金额':'0.00'" maxlength="17" /></ElFormItem>
        <details class="finance-full supplemental-fields"><summary>币种与备注 · {{form.currency}}</summary>
          <div class="finance-form-grid">
        <ElFormItem label="币种" required><ElInput v-model="form.currency" aria-label="币种" maxlength="3" /></ElFormItem>
        <ElFormItem class="finance-full" label="备注"><ElInput v-model="form.notes" aria-label="备注" type="textarea" :rows="2" maxlength="1000" /></ElFormItem>
          </div>
        </details>
      </div>
      <div class="finance-dialog-actions"><ElButton :disabled="busy" @click="emit('close')">取消</ElButton>
        <ElButton type="primary" native-type="submit" :disabled="!valid" :loading="busy">确认登记流水</ElButton></div>
    </ElForm>
  </AdminDialog>
</template>
