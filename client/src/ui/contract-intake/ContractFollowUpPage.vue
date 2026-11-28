<script setup lang="ts">
import { computed,onBeforeUnmount,watch, ref, shallowRef } from 'vue'
import { useRoute, onBeforeRouteLeave,onBeforeRouteUpdate } from 'vue-router'
import { ElAlert, ElButton,ElMessage } from 'element-plus'
import type { FollowUpPlan } from '../../api/contract-follow-up'
import { loadFollowUp } from '../../application/contract-follow-up'
import { startConversation } from '../../application/conversation-organization'
import { errorMessage } from '../../api/workstation'
import ContractFollowUpChat from './ContractFollowUpChat.vue'
import ContractDetailsDrawer from './ContractDetailsDrawer.vue'

const route = useRoute()
const plan = shallowRef<FollowUpPlan>(), error = ref(''), busy = ref(false), composerHost = ref<HTMLElement>(),threadHost=ref<HTMLElement>()
const contractId = computed(()=>String(route.params.contractId))
const showDetails=ref(false)
const loading=ref(true)
let request=0
async function load(id=contractId.value){
  const token=++request;loading.value=true;plan.value=undefined;error.value='';showDetails.value=false
  try {
    const result = await loadFollowUp(id)
    if(token!==request)return
    await startConversation('CONTRACT_FOLLOW_UP', id)
    if(token===request)plan.value = result
  } catch (failure) { if(token===request)error.value = errorMessage(failure) }
  finally{if(token===request)loading.value=false}
}
watch(contractId,id=>{void load(id)},{immediate:true})
onBeforeUnmount(()=>{request++})
function mayLeave(){
  if (!busy.value) return true
  ElMessage.info('请等待本轮对话完成')
  return false
}
onBeforeRouteLeave(mayLeave);onBeforeRouteUpdate(mayLeave)
</script>

<template>
  <section class="contract-follow-up-page" aria-label="合同对话">
    <div ref="threadHost" class="contract-follow-up-thread">
      <header class="mw-thread-heading contract-chat-heading"><div><small v-if="plan?.number">{{plan.number}}</small><h1>{{ plan?.title || '合同对话' }}</h1></div><ElButton v-if="plan" @click="showDetails=true">合同详情</ElButton></header>
      <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <ElButton v-if="error&&!loading" @click="load()">重新读取</ElButton>
      <p v-if="loading" role="status">正在读取合同与对话…</p>
      <ContractFollowUpChat v-if="plan" :key="contractId" :contract-id="contractId" :plan="plan" :speech-context="[plan.title,plan.contract?.partyA,plan.contract?.partyB].filter(Boolean).join('\n')" :composer-target="composerHost" :scroll-target="threadHost" @busy="busy = $event" @changed="plan=$event" />
    </div>
    <div ref="composerHost" />
    <ContractDetailsDrawer v-if="showDetails" :key="contractId" :contract-id="contractId" @close="showDetails=false" @changed="plan = $event" />
  </section>
</template>

<style scoped>
.contract-follow-up-page { max-width: 840px; height: 100%; margin: auto; padding: 0 var(--space-4) var(--space-4); display: flex; flex-direction: column; gap: var(--space-4); min-height: 0; }
.contract-follow-up-thread { flex: 1; min-height: 0; overflow: auto; }
.contract-follow-up-page h1 { overflow-wrap: anywhere; }
.contract-chat-heading { position:sticky;top:0;z-index:2;background:var(--surface);padding-block:calc(var(--space-4) + 8px) 12px;border-bottom:1px solid var(--line);display:flex;gap:16px;align-items:flex-start;justify-content:space-between; }.contract-chat-heading>div{min-width:0}.contract-chat-heading h1{margin:4px 0 0}.contract-chat-heading small{color:var(--muted);font-size:11px}.contract-chat-heading>.el-button{flex-shrink:0;margin-top:4px}
@media(max-width:540px){.contract-chat-heading{flex-wrap:wrap;gap:10px}}
</style>
