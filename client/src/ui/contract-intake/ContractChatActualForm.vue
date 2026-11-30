<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElOption, ElSelect } from 'element-plus'
import AdminDialog from '../primitives/AdminDialog.vue'
import ContractActualEditor from './ContractActualEditor.vue'
import type { FollowUpActualAction, FollowUpPlan } from '../../api/contract-follow-up'
import { createFollowUpDateSubmission, loadFollowUp } from '../../application/contract-follow-up'
import { manualActualEvidencePrefix } from '../../application/contract-intake'
import { errorMessage } from '../../api/workstation'

const props = defineProps<{ contractId: string; nodeId?: string; proposal?: FollowUpActualAction }>()
const emit = defineEmits<{ close: []; changed: [plan: FollowUpPlan, nodeId: string]; busy: [value: boolean] }>()
const plan = ref<FollowUpPlan>(), selected = ref(''), loading = ref(true), saving = ref(false), error = ref('')
const submitDate = createFollowUpDateSubmission()
const eligible = computed(() => (plan.value?.nodes ?? []).filter(node => node.canEditActual
  && node.state !== 'STOPPED' && ['PAYMENT', 'DELIVERY'].includes(node.kind)))
const node = computed(() => eligible.value.find(node => node.id === selected.value))
const proposal = computed(() => props.proposal?.nodeId === selected.value ? props.proposal : undefined)
const initialDate = computed(() => proposal.value?.date || node.value?.actualOn)
const initialEvidence = computed(() => proposal.value?.evidence || (node.value?.actualSource ?? '')
  .replace(manualActualEvidencePrefix, '').replace(/^经办人确认$/, ''))
const affected = computed(() => node.value ? plan.value?.nodes.filter(item => item.prerequisiteNodeId === node.value?.id)
  .map(item => item.label) : [])

onMounted(async () => {
  try {
    // 每次打开重新授权，历史建议不能沿用旧的编辑资格。
    plan.value = await loadFollowUp(props.contractId)
    const target = props.proposal?.nodeId ?? props.nodeId
    if (target) {
      if (eligible.value.some(node => node.id === target)) selected.value = target
      else error.value = '这项记录当前不可修改，请核对履约状态或重新选择。'
    }
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
})

async function save(date: string, evidence: string) {
  if (!node.value || saving.value) return
  saving.value = true; error.value = ''; emit('busy', true)
  try {
    const nodeId = node.value.id
    const updated = await submitDate(props.contractId, node.value, false, date, evidence)
    emit('changed', updated, nodeId); emit('close')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false; emit('busy', false) }
}
</script>

<template>
  <AdminDialog :model-value="true" title="核对并修改履约记录" class="admin-theme admin-dialog" modal-class="admin-dialog-overlay"
    width="min(560px, 92vw)" append-to-body :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving"
    @update:model-value="!$event && !saving && emit('close')">
    <section class="chat-actual-form" aria-label="合同履约修改表单" :aria-busy="loading || saving">
      <p class="chat-actual-note">请核对实际发生日期和凭证，确认后保存。</p>
      <p v-if="loading" role="status">正在读取可修改的履约记录…</p>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <template v-if="!loading && plan">
        <label class="chat-actual-select">履约事项
          <ElSelect v-model="selected" aria-label="选择履约事项" placeholder="选择需要补录或修改的事项" :disabled="saving">
            <ElOption v-for="item in eligible" :key="item.id" :label="item.label" :value="item.id" />
          </ElSelect>
        </label>
        <p v-if="!eligible.length" class="chat-actual-note">当前没有可修改的履约记录。</p>
        <template v-if="node">
          <p v-if="proposal?.date" class="chat-actual-proposal">对话建议：<strong>{{ proposal.date }}</strong><span>当前记录：{{ node.actualOn || '未录入' }}</span></p>
          <ContractActualEditor :key="node.id" :label="node.label" :initial-date="initialDate" :initial-evidence="initialEvidence"
            :limit="500" :affected="affected" :busy="saving" @close="emit('close')" @save="save" />
        </template>
      </template>
    </section>
  </AdminDialog>
</template>

<style scoped>
.chat-actual-form { display: grid; gap: 16px; }
.chat-actual-note { margin: 0; font-size: 12px; color: var(--muted); line-height: 1.7; }
.chat-actual-select { display: grid; gap: 6px; font-size: 12px; }
.chat-actual-proposal { display: flex; flex-wrap: wrap; gap: 6px; margin: 0; padding: 10px 12px; background: var(--brand-soft); border-radius: 8px; font-size: 13px; }
.chat-actual-proposal span { margin-left: auto; color: var(--muted); font-size: 12px; }
</style>
