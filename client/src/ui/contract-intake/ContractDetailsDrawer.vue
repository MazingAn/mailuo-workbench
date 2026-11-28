<script setup lang="ts">
import {watch,onBeforeUnmount,shallowRef,ref} from 'vue'
import {ElAlert,ElButton} from 'element-plus'
import AdminDrawer from '../primitives/AdminDrawer.vue'
import ContractRecordDetail from './ContractRecordDetail.vue'
import {displayContractNumber,loadIntakeDraft,openContractOriginal} from '../../application/contract-intake'
import type {IntakeDraft} from '../../api/contract-intake'
import type {FollowUpPlan} from '../../api/contract-follow-up'
import {isRecordedAcceptance,loadFollowUp} from '../../application/contract-follow-up'
import {errorMessage} from '../../api/workstation'
import InvoiceLinksPanel from '../invoices/InvoiceLinksPanel.vue'
import ContractActualReceipt from './ContractActualReceipt.vue'
import ContractChatActualForm from './ContractChatActualForm.vue'
import ContractFollowUpPriorities from './ContractFollowUpPriorities.vue'

const props=defineProps<{contractId:string}>()
const emit=defineEmits<{close:[];changed:[plan:FollowUpPlan]}>()
const record=shallowRef<IntakeDraft>(),loading=ref(true),opening=ref(false),error=ref('')
const currentPlan=shallowRef<FollowUpPlan>()
const editingNode=ref<string>(),receiptNodeId=ref<string>(),saving=ref(false)
let version=0
const materials:Record<string,string>={DRAFT:'草稿',PENDING:'审核中',APPROVED:'已发布',RETURNED:'已退回',RESTRICTED:'按权限查看'}
async function load(){
  const token=++version;loading.value=true;error.value='';record.value=undefined;currentPlan.value=undefined
  editingNode.value=undefined;receiptNodeId.value=undefined
  try{
    const value=await loadIntakeDraft(props.contractId)
    // 审核人仍可读材料；只有跟进权限允许时才读取独立的最新履约事实。
    const plan=value.contract.canMaintainFulfillment||value.contract.canFinance ? await loadFollowUp(props.contractId) : undefined
    if(token===version){record.value=value;currentPlan.value=plan}
  }catch(failure){if(token===version)error.value=errorMessage(failure)}
  finally{if(token===version)loading.value=false}
}
watch(()=>props.contractId,load,{immediate:true});onBeforeUnmount(()=>{version++})
function editActual(nodeId:string) {
  receiptNodeId.value=undefined
  editingNode.value=nodeId
}
function actualSaved(updated:FollowUpPlan,nodeId:string) {
  if(updated.contractId!==props.contractId)return
  currentPlan.value=updated
  receiptNodeId.value=nodeId
  emit('changed',updated)
}
async function original(page?:number){const value=record.value;if(!value?.contract.canOpenOriginal||!value.filename||opening.value)return;opening.value=true;try{await openContractOriginal(value.contract.id,value.filename,value.contract.revision,page)}catch(failure){error.value=errorMessage(failure)}finally{opening.value=false}}
</script>
<template>
  <AdminDrawer :model-value="true" title="合同详情" class="contract-details-drawer" size="min(760px, 96vw)" modal-class="admin-theme" :show-close="!saving"
    :close-on-click-modal="!saving" :close-on-press-escape="!saving" @update:model-value="!$event&&!saving&&emit('close')">
    <template #header>
      <div class="contract-drawer-heading">
        <template v-if="record">
          <small>合同详情 <span>·</span> 合同编号 {{ displayContractNumber(record.contract.number) || '未登记' }}</small>
          <h2>{{ record.contract.title || '未登记合同标题' }}</h2>
        </template>
        <h2 v-else>合同详情</h2>
      </div>
    </template>
    <p v-if="loading" role="status">正在读取合同详情…</p>
    <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
    <ElButton v-if="error&&!record" @click="load">重新读取</ElButton>
    <ContractRecordDetail v-if="record" :record="record" :current-plan="currentPlan" :material-status="materials[record.contract.status]||record.contract.status"
      :opening-original="opening" @open-original="original" @edit-actual="editActual" @project-opened="emit('close')">
      <template #followUp>
        <ContractActualReceipt v-if="currentPlan && receiptNodeId" :plan="currentPlan" :node-id="receiptNodeId" @dismiss="receiptNodeId = undefined" />
        <ContractFollowUpPriorities v-if="currentPlan" :plan="currentPlan" :disabled="saving" :show-archive="!isRecordedAcceptance(currentPlan, receiptNodeId)" @edit="editActual" />
      </template>
    </ContractRecordDetail>
    <InvoiceLinksPanel v-if="record" :contract-id="contractId" />
  </AdminDrawer>
  <ContractChatActualForm v-if="editingNode" :contract-id="contractId" :node-id="editingNode" @close="editingNode = undefined" @busy="saving = $event" @changed="actualSaved" />
</template>

<style scoped>
.contract-drawer-heading { min-width: 0; }
.contract-drawer-heading small { display: block; font-size: 12px; color: var(--muted); }
.contract-drawer-heading small span { margin-inline: 3px; }
.contract-drawer-heading h2 { margin: 3px 0 0; font-size: 21px; line-height: 1.35; overflow-wrap: anywhere; }
:global(.contract-details-drawer.el-drawer .el-drawer__header) { padding-block: 12px 10px; }
:global(.contract-details-drawer.el-drawer .el-drawer__body) { padding-block: 12px; }
</style>
