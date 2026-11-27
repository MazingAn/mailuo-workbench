<script setup lang="ts">
import {computed,ref,shallowRef,watch} from 'vue'
import {useRouter} from 'vue-router'
import {ElAlert,ElButton,ElForm,ElFormItem,ElInput,ElOption,ElSelect,ElTag} from 'element-plus'
import type {CustomerGraph,CustomerInterview,InterviewInput} from '../../api/customer-relationships'
import {customerRelationshipActions as actions} from '../../application/customer-relationships'
import {errorMessage} from '../../api/workstation'
import AdminDialog from '../primitives/AdminDialog.vue'
import {confirmAction} from '../primitives/confirm-action'
import ContractDetailsDrawer from '../contract-intake/ContractDetailsDrawer.vue'
import InvoiceLinksPanel from '../invoices/InvoiceLinksPanel.vue'

const props=defineProps<{customerId:string;canMaintain:boolean}>(),router=useRouter()
const graph=shallowRef<CustomerGraph>(),history=shallowRef<{items:CustomerInterview[];hasMore:boolean}>()
const loading=ref(false),saving=ref(false),error=ref(''),formError=ref(''),notice=ref(''),page=ref(0)
const dialog=ref(false),mode=ref<'relationships'|'interview'>('relationships'),choices=ref<{id:string;name:string}[]>([])
const owner=ref<string>(),collaborators=ref<string[]>([]),original=ref(''),details=ref('')
const interview=ref<InterviewInput>({requestId:'',subject:'',outcome:'',nextStep:''})
const people=computed(()=>graph.value?.nodes.filter(node=>node.type==='PERSON')??[])
const contracts=computed(()=>graph.value?.nodes.filter(node=>node.type==='CONTRACT')??[])
const busy=computed(()=>saving.value)
const serialized=()=>mode.value==='relationships'?JSON.stringify([owner.value,collaborators.value]):JSON.stringify(interview.value)
const hasChanges=computed(()=>dialog.value&&serialized()!==original.value)
const recordedTime=(at:string)=>new Date(at).toLocaleString('zh-CN',{hour12:false})
let sequence=0
function role(id:string){return graph.value?.edges.find(e=>e.fromId===id&&e.type!=='CONTRACT')?.type==='OWNER'?'负责人':'协作员工'}
async function load(target=0){
  if(saving.value)return
  const token=++sequence,id=props.customerId;loading.value=true;error.value='';graph.value=undefined;history.value=undefined;page.value=target
  try{const [relations,records]=await Promise.all([actions.graph(id),props.canMaintain?actions.history(id,target):undefined]);if(token===sequence){graph.value=relations;history.value=records}}
  catch(failure){if(token===sequence)error.value=errorMessage(failure)}finally{if(token===sequence)loading.value=false}
}
watch(()=>[props.customerId,props.canMaintain],()=>{cancel();void load()},{immediate:true})
function cancel(){dialog.value=false;formError.value=''}
async function openRelationships(){
  if(!graph.value||!props.canMaintain)return
  formError.value='';error.value='';loading.value=true;const id=props.customerId,token=sequence
  try{const result=await actions.assignees(id);if(token!==sequence)return;choices.value=result;owner.value=graph.value.edges.find(e=>e.type==='OWNER')?.fromId;collaborators.value=graph.value.edges.filter(e=>e.type==='COLLABORATOR').map(e=>e.fromId);mode.value='relationships';original.value=serialized();dialog.value=true}
  catch(failure){if(token===sequence)error.value=errorMessage(failure)}finally{if(token===sequence)loading.value=false}
}
function openInterview(){mode.value='interview';interview.value={requestId:crypto.randomUUID(),subject:'',outcome:'',nextStep:''};original.value=serialized();formError.value='';dialog.value=true}
async function closeEditor(done:()=>void){
  if(saving.value)return
  if(hasChanges.value)try{await confirmAction('本次内容尚未保存，确定放弃吗？','放弃未保存的修改')}catch{return}
  cancel();done()
}
async function save(){
  if(saving.value||!props.canMaintain||!graph.value)return
  saving.value=true;formError.value='';const id=props.customerId,token=sequence
  try{
    if(mode.value==='relationships'){
      if(owner.value&&collaborators.value.includes(owner.value)){formError.value='负责人和协作员工不能重复';return}
      const result=await actions.replace(id,{version:graph.value.version,ownerId:owner.value??null,collaboratorIds:collaborators.value});if(token!==sequence)return;graph.value=result;notice.value='客户负责人和协作员工已保存。'
    }else{await actions.record(id,interview.value);if(token!==sequence)return;notice.value='访谈已登记，沟通结果与下一步已保留。'}
    cancel();saving.value=false;await load(mode.value==='interview'?0:page.value)
  }catch(failure){if(token===sequence)formError.value=errorMessage(failure)}finally{if(token===sequence)saving.value=false}
}
defineExpose({hasChanges,busy,cancel})
</script>

<template>
  <section class="customer-relationships" aria-label="客户关系与访谈">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ElAlert v-if="notice" :title="notice" type="success" @close="notice=''" show-icon />
    <header class="relation-toolbar"><h2 class="admin-section-heading">客户关系</h2><div><ElButton :disabled="loading||saving||dialog" @click="load(page)">刷新</ElButton><ElButton v-if="canMaintain" :disabled="loading||!graph" @click="openRelationships">维护关系</ElButton></div></header>
    <p v-if="loading" role="status">正在读取客户关系与访谈…</p>
    <div v-else class="relation-people"><article v-for="person in people" :key="person.id"><span>{{role(person.id)}}</span><strong>{{person.name}}</strong><ElTag v-if="person.availableForCustomer===false" type="warning" size="small">当前不可安排工作</ElTag></article><p v-if="graph&&!people.length" class="relation-muted">尚未指定负责人或协作员工。</p></div>
    <section v-if="contracts.length" class="relation-contracts" aria-label="客户关联合同"><h3>关联合同</h3><article v-for="contract in contracts" :key="contract.id"><div><strong>{{contract.name}}</strong><small>{{contract.contract?.number}}</small></div><ElButton v-if="contract.contract&&(contract.contract.canViewDraft||contract.contract.canFinance||contract.contract.canTechnical)" @click="details=contract.id">合同详情</ElButton><ElButton v-if="contract.contract&&(contract.contract.canMaintainFulfillment||contract.contract.canFinance)" @click="router.push({name:'contract-follow-up-chat',params:{contractId:contract.id}})">进入对话</ElButton></article></section>
    <header class="relation-toolbar"><h2 class="admin-section-heading">访谈与跟进</h2><ElButton v-if="canMaintain" type="primary" :disabled="loading" @click="openInterview">记录访谈</ElButton></header>
    <p v-if="!canMaintain" class="relation-muted">访谈记录由客户维护岗位查阅与登记。</p><p v-else-if="!loading&&!history?.items.length" class="relation-muted">暂无访谈记录。登记沟通结果与下一步后，可在这里持续回看。</p>
    <article v-for="record in history?.items||[]" :key="record.id" class="interview-card"><header><strong>{{record.subject}}</strong><time>{{recordedTime(record.recordedAt)}}</time></header><dl><template v-if="record.outcome"><dt>沟通结果</dt><dd>{{record.outcome}}</dd></template><template v-if="record.nextStep"><dt>下一步</dt><dd>{{record.nextStep}}</dd></template></dl><small>登记人 · {{record.recordedByName}}</small></article>
    <footer v-if="page>0||history?.hasMore" class="relation-toolbar"><span>第 {{page+1}} 页</span><div><ElButton :disabled="loading||page===0" @click="load(page-1)">上一页</ElButton><ElButton :disabled="loading||!history?.hasMore" @click="load(page+1)">下一页</ElButton></div></footer>
    <AdminDialog v-model="dialog" :title="mode==='relationships'?'维护客户关系':'记录客户访谈'" width="min(640px,94vw)" :before-close="closeEditor" :close-on-click-modal="false">
      <ElAlert v-if="formError" :title="formError" type="error" :closable="false" show-icon />
      <ElForm label-position="top" :disabled="saving" @submit.prevent="save">
        <template v-if="mode==='relationships'"><ElFormItem label="负责人"><ElSelect v-model="owner" aria-label="客户负责人" clearable filterable><ElOption v-for="person in choices" :key="person.id" :value="person.id" :label="person.name" /></ElSelect></ElFormItem><ElFormItem label="协作员工"><ElSelect v-model="collaborators" aria-label="客户协作员工" multiple filterable><ElOption v-for="person in choices" :key="person.id" :value="person.id" :label="person.name" :disabled="person.id===owner" /></ElSelect></ElFormItem><p class="relation-muted">按客户负责部门及有效市场任职选择员工，保存时再次校验。</p></template>
        <template v-else><ElFormItem label="访谈主题" required><ElInput v-model="interview.subject" aria-label="访谈主题" maxlength="200" /></ElFormItem><ElFormItem label="沟通结果"><ElInput v-model="interview.outcome" aria-label="沟通结果" type="textarea" :rows="4" maxlength="2000" /></ElFormItem><ElFormItem label="下一步"><ElInput v-model="interview.nextStep" aria-label="访谈下一步" type="textarea" :rows="3" maxlength="2000" /></ElFormItem><p class="relation-muted">沟通结果与下一步至少填写一项。记录会保留登记人及登记时间。</p></template>
        <div class="admin-form-actions"><ElButton @click="closeEditor(()=>dialog=false)">取消</ElButton><ElButton type="primary" native-type="submit" :loading="saving" :disabled="mode==='interview'&&(!interview.subject.trim()||!interview.outcome.trim()&&!interview.nextStep.trim())">确认保存</ElButton></div>
      </ElForm>
    </AdminDialog>
    <ContractDetailsDrawer v-if="details" :contract-id="details" @close="details=''" />
    <InvoiceLinksPanel :customer-id="customerId" />
  </section>
</template>
<style scoped>
.customer-relationships{display:grid;gap:16px;min-width:0}.relation-toolbar,.relation-toolbar>div{display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap}.relation-people{display:flex;gap:12px;flex-wrap:wrap}.relation-people article{display:grid;gap:6px;padding:14px 18px;border:1px solid var(--line);border-radius:10px;min-width:150px}.relation-people span,.relation-muted,.interview-card small,.interview-card time{color:var(--muted);font-size:12px}.relation-contracts{display:grid;gap:10px}.relation-contracts h3{font-size:14px}.relation-contracts article{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.relation-contracts article>div{flex:1;min-width:180px;overflow-wrap:anywhere}.relation-contracts small{display:block;color:var(--muted);margin-top:5px}.interview-card{border:1px solid var(--line);border-radius:10px;padding:18px;overflow-wrap:anywhere}.interview-card header{display:flex;justify-content:space-between;gap:10px;flex-wrap:wrap}.interview-card dl{margin:16px 0;display:grid;gap:8px}.interview-card dt{font-size:12px;color:var(--muted)}.interview-card dd{margin:0;white-space:pre-wrap;line-height:1.6}.customer-relationships :deep(.el-select){width:100%}
</style>
