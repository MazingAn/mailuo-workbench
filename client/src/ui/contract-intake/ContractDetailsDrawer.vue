<script setup lang="ts">
import {onMounted,onBeforeUnmount,shallowRef,ref} from 'vue'
import {ElAlert,ElButton} from 'element-plus'
import AdminDrawer from '../primitives/AdminDrawer.vue'
import ContractRecordDetail from './ContractRecordDetail.vue'
import {loadIntakeDraft,openContractOriginal} from '../../application/contract-intake'
import type {IntakeDraft} from '../../api/contract-intake'
import type {FollowUpPlan} from '../../api/contract-follow-up'
import {loadFollowUp} from '../../application/contract-follow-up'
import {errorMessage} from '../../api/workstation'
import InvoiceLinksPanel from '../invoices/InvoiceLinksPanel.vue'

const props=defineProps<{contractId:string}>()
const emit=defineEmits<{close:[]}>()
const record=shallowRef<IntakeDraft>(),loading=ref(true),opening=ref(false),error=ref('')
const currentPlan=shallowRef<FollowUpPlan>()
let version=0
const materials:Record<string,string>={DRAFT:'草稿',PENDING:'审核中',APPROVED:'已发布',RETURNED:'已退回',RESTRICTED:'按权限查看'}
async function load(){
  const token=++version;loading.value=true;error.value='';record.value=undefined;currentPlan.value=undefined
  try{
    const value=await loadIntakeDraft(props.contractId)
    // 审核人仍可读材料；只有跟进权限允许时才读取独立的最新履约事实。
    const plan=value.contract.canMaintainFulfillment||value.contract.canFinance ? await loadFollowUp(props.contractId) : undefined
    if(token===version){record.value=value;currentPlan.value=plan}
  }catch(failure){if(token===version)error.value=errorMessage(failure)}
  finally{if(token===version)loading.value=false}
}
onMounted(load);onBeforeUnmount(()=>{version++})
async function original(page?:number){const value=record.value;if(!value?.contract.canOpenOriginal||!value.filename||opening.value)return;opening.value=true;try{await openContractOriginal(value.contract.id,value.filename,value.contract.revision,page)}catch(failure){error.value=errorMessage(failure)}finally{opening.value=false}}
</script>
<template>
  <AdminDrawer :model-value="true" title="合同详情" size="min(760px, 96vw)" modal-class="admin-theme" @update:model-value="!$event&&emit('close')">
    <p v-if="loading" role="status">正在读取合同详情…</p>
    <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
    <ElButton v-if="error&&!record" @click="load">重新读取</ElButton>
    <ContractRecordDetail v-if="record" :record="record" :current-plan="currentPlan" :material-status="materials[record.contract.status]||record.contract.status" :opening-original="opening" @open-original="original" />
    <InvoiceLinksPanel v-if="record" :contract-id="contractId" />
  </AdminDrawer>
</template>
