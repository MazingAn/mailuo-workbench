<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElAlert, ElButton } from 'element-plus'
import { errorMessage } from '../../api/workstation'
import { loadFollowUp } from '../../application/contract-follow-up'
import type { FollowUpPlan } from '../../api/contract-follow-up'
import AdminDialog from '../primitives/AdminDialog.vue'
import ContractFollowUpPriorities from './ContractFollowUpPriorities.vue'
const props = defineProps<{ contractId: string }>()
defineEmits<{ close: []; edit: [id:string] }>()
const plan=ref<FollowUpPlan>(), error=ref('')
async function load() {
  error.value=''
  try { plan.value=await loadFollowUp(props.contractId) }
  catch (failure) { error.value=errorMessage(failure) }
}
onMounted(load)
</script>
<template>
  <AdminDialog :model-value="true" title="履约跟进" width="min(640px, 94vw)" @update:model-value="!$event && $emit('close')">
    <ElAlert v-if="error" type="error" :title="error" :closable="false" />
    <ContractFollowUpPriorities v-else-if="plan" :plan="plan" @edit="$emit('edit',$event)"><template #empty><p>当前没有待跟进的履约事项。</p></template></ContractFollowUpPriorities>
    <p v-else role="status">正在读取履约节点…</p>
    <template #footer><ElButton v-if="error" @click="load">重新读取</ElButton><ElButton @click="$emit('close')">关闭</ElButton></template>
  </AdminDialog>
</template>
