<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { Document } from '@element-plus/icons-vue'
import type { CustomerInterview } from '../../api/customer-relationships'
import type { CustomerCard } from '../../api/crm'
import { readCustomer } from '../../application/crm'
import { customerRelationshipActions } from '../../application/customer-relationships'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import AdminPage from '../primitives/AdminPage.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import CustomerInterviewRecord from './CustomerInterviewRecord.vue'

const props = defineProps<{ personId: string; interviewId: string }>()
const router = useRouter(), route=useRoute()
const record = shallowRef<CustomerInterview>()
const customer = shallowRef<CustomerCard>()
const loading = ref(false), error = ref('')
let sequence = 0
async function load() {
  const ticket = ++sequence, { personId, interviewId } = props
  record.value = undefined
  customer.value = undefined
  error.value = ''
  loading.value = true
  try {
    if (!viewer.value) return
    const result = await customerRelationshipActions.interview(personId, interviewId)
    if (result.id !== interviewId || result.customerId !== personId) throw new Error('访谈与客户编号不匹配，请重新打开回执')
    if (ticket !== sequence) return
    record.value = result
    const owner = await readCustomer(result.customerId)
    if (ticket === sequence) customer.value = owner
  } catch (failure) {
    if (ticket === sequence) error.value = errorMessage(failure)
  } finally { if (ticket === sequence) loading.value = false }
}
watch([() => props.personId, () => props.interviewId, viewer], load, {immediate:true})
function returnToCustomer() {
  const owner = customer.value
  if (!owner) return
  return owner.type === 'COMPANY'
    ? router.push({name:'crm-customers', query:{company:owner.id, section:'relationships'}})
    : router.push({name:'crm-person', params:{personId:owner.id}, query:{section:'relationships'}})
}
</script>
<template>
  <AdminPage aria-labelledby="interview-title">
    <AdminPageToolbar title-id="interview-title" title="访谈记录" :icon="Document">
      <template #actions>
        <ElButton v-if="typeof route.query.fromTask==='string'" @click="router.push({name:'my-task-detail',params:{taskId:route.query.fromTask},query:{view:route.query.taskView,q:route.query.taskSearch}})">返回待办</ElButton>
        <ElButton v-if="customer" @click="returnToCustomer">返回客户档案</ElButton>
        <ElButton v-else-if="error" @click="router.push({name:'crm-customers'})">客户管理</ElButton>
        <ElButton :loading="loading" @click="load">刷新</ElButton>
      </template>
    </AdminPageToolbar>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取访谈记录…</p>
    <div v-if="record" class="interview-content"><p v-if="customer" class="interview-customer">访谈对象 · {{ customer.name }}</p><CustomerInterviewRecord :record="record" /></div>
  </AdminPage>
</template>
<style scoped>
.interview-content { overflow: auto; padding: var(--space-3); }
.interview-customer { margin: 0 0 12px; color: var(--muted); }
</style>
