<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { Document } from '@element-plus/icons-vue'
import { Building2, CalendarDays, CheckCircle2, CircleUserRound, ClipboardList } from 'lucide-vue-next'
import type { CustomerInterview, InterviewReceipt } from '../../api/customer-relationships'
import type { CustomerCard } from '../../api/crm'
import { readCustomer } from '../../application/crm'
import { customerRelationshipActions } from '../../application/customer-relationships'
import { viewer } from '../../application/session'
import { errorMessage, WorkstationError } from '../../api/workstation'
import AdminPage from '../primitives/AdminPage.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'

const props = defineProps<{ personId: string; interviewId: string }>()
const router = useRouter(), route=useRoute()
const record = shallowRef<CustomerInterview>()
const customer = shallowRef<CustomerCard>()
const receipt = shallowRef<InterviewReceipt>(), linksError = ref('')
const latest = shallowRef<CustomerInterview[]>([]), historyError = ref(''), canOpenHistory = ref(false)
const timeline = computed(() => {
  const rows = latest.value.slice(0,5)
  if (record.value && !rows.some(item=>item.id === record.value?.id)) rows.push(record.value)
  return rows.sort((a,b)=>b.recordedAt.localeCompare(a.recordedAt))
})
const formatter = new Intl.DateTimeFormat('zh-CN', {dateStyle:'medium',timeStyle:'short',timeZone:'Asia/Shanghai'})
const formattedDate = (iso:string)=>formatter.format(new Date(iso))
const loading = ref(false), error = ref('')
let sequence = 0
async function load() {
  const ticket = ++sequence, { personId, interviewId } = props
  record.value = undefined
  customer.value = undefined
  receipt.value = undefined; linksError.value = ''
  latest.value = []; historyError.value = ''; canOpenHistory.value = false
  error.value = ''
  loading.value = true
  try {
    if (!viewer.value) return
    const result = await customerRelationshipActions.interview(personId, interviewId)
    if (result.id !== interviewId || result.customerId !== personId) throw new Error('访谈与客户编号不匹配，请重新打开回执')
    if (ticket !== sequence) return
    record.value = result
    const [owner, history, links] = await Promise.allSettled([readCustomer(personId),customerRelationshipActions.history(personId),
      result.recordedBy === viewer.value?.employeeId ? customerRelationshipActions.links(personId,interviewId) : null])
    if (ticket !== sequence) return
    if (owner.status === 'fulfilled') customer.value = owner.value
    else error.value = errorMessage(owner.reason)
    if (history.status === 'fulfilled') { latest.value = history.value.items; canOpenHistory.value = true }
    else if (!(history.reason instanceof WorkstationError && history.reason.status === 403)) historyError.value = errorMessage(history.reason)
    if (links.status === 'fulfilled') receipt.value = links.value ?? undefined
    else linksError.value = errorMessage(links.reason)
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
        <ElButton v-if="route.query.from==='interviews'" @click="router.push({name:'crm-interviews',query:{customer:personId}})">返回客户访谈</ElButton>
        <ElButton v-if="typeof route.query.fromTask==='string'" @click="router.push({name:'my-task-detail',params:{taskId:route.query.fromTask},query:{view:route.query.taskView,q:route.query.taskSearch}})">返回待办</ElButton>
        <ElButton v-if="customer" @click="returnToCustomer">返回客户档案</ElButton>
        <ElButton v-else-if="error" @click="router.push({name:'crm-customers'})">客户管理</ElButton>
        <ElButton :loading="loading" @click="load">刷新</ElButton>
      </template>
    </AdminPageToolbar>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取访谈记录…</p>
    <div v-if="record" class="interview-content">
      <aside class="interview-context" aria-label="客户与历次访谈">
        <section v-if="customer" class="interview-panel">
          <h2><component :is="customer.type === 'COMPANY' ? Building2 : CircleUserRound" />{{ customer.name }}</h2>
          <div class="interview-type">{{ customer.type === 'COMPANY' ? '单位客户' : '自然人客户' }}</div>
          <dl class="interview-facts"><template v-if="customer.customerNumber"><dt>客户编号</dt><dd>{{ customer.customerNumber }}</dd></template>
            <template v-if="customer.contactName"><dt>联系人</dt><dd>{{ customer.contactName }}</dd></template>
            <template v-if="customer.phone"><dt>联系电话</dt><dd>{{ customer.phone }}</dd></template>
            <template v-if="customer.email"><dt>电子邮箱</dt><dd>{{ customer.email }}</dd></template></dl>
        </section>
        <nav class="interview-panel" aria-label="访谈时间线"><h2>访谈时间线</h2>
          <ElAlert v-if="historyError" :title="historyError" type="warning" :closable="false" />
          <ol class="interview-timeline"><li v-for="item in timeline" :key="item.id">
            <RouterLink :to="{name:'crm-interview-detail',params:{personId,interviewId:item.id},query:route.query}"
              :aria-current="item.id === record.id ? 'page' : undefined">
              <strong>{{ item.subject }}</strong><time :datetime="item.recordedAt">{{ formattedDate(item.recordedAt) }}</time>
            </RouterLink>
          </li></ol>
          <ElButton v-if="customer && canOpenHistory" link type="primary" @click="returnToCustomer">查看客户全部访谈</ElButton>
        </nav>
      </aside>
      <article class="interview-panel interview-body" aria-label="访谈正文">
        <header><h2>{{ record.subject }}</h2><span class="interview-saved"><CheckCircle2 />已登记</span></header>
        <div class="interview-byline"><CalendarDays /><time :datetime="record.recordedAt">{{ formattedDate(record.recordedAt) }}</time><span>登记人 · {{ record.recordedByName }}</span></div>
        <h3>沟通结果</h3><p>{{ record.outcome || '本次未填写沟通结果' }}</p>
      </article>
      <aside class="interview-panel interview-follow" aria-label="访谈跟进"><h2><ClipboardList/>下一步</h2>
        <p>{{ record.nextStep || '本次未填写下一步' }}</p>
        <ElAlert v-if="linksError" type="warning" :title="linksError" :closable="false"/>
        <nav v-if="receipt" class="interview-receipt" aria-label="本次联办">
          <RouterLink :to="{name:'crm-person',params:{personId:receipt.contactId}}">查看{{receipt.contactCreated?'新增':'已关联'}}联系人</RouterLink>
          <RouterLink :to="{name:'my-task-detail',params:{taskId:receipt.taskId}}">查看跟进待办</RouterLink>
          <time :datetime="receipt.dueAt">截止于 {{formattedDate(receipt.dueAt)}}</time>
        </nav></aside>
    </div>
  </AdminPage>
</template>
<style scoped>
.interview-content { display: grid; grid-template-columns: minmax(170px,.8fr) minmax(270px,1.9fr) minmax(170px,.85fr); align-items: start; gap: 14px; overflow: auto; padding: 12px 2px; }
.interview-context { display: grid; gap: 12px; min-width: 0; }
.interview-panel { padding: 16px; min-width: 0; border: 1px solid var(--line); border-radius: 8px; background: var(--surface); overflow-wrap: anywhere; }
.interview-panel h2, .interview-body header, .interview-byline, .interview-saved { display: flex; gap: 8px; align-items: center; }
.interview-panel h2, .interview-panel h3 { margin: 0; font-size: 15px; }
.interview-panel svg { width: 16px; height: 16px; flex: none; }
.interview-type, .interview-byline, .interview-facts dt, .interview-timeline time { color: var(--muted); font-size: 12px; }
.interview-type { margin: 5px 0 0 24px; }
.interview-facts { display: grid; grid-template-columns: auto minmax(0,1fr); gap: 8px 12px; margin: 12px 0 0; font-size: 13px; }
.interview-facts:empty { display:none; }
.interview-facts dd { margin: 0; }
.interview-body header { justify-content: space-between; flex-wrap: wrap; }
.interview-body h2 { font-size: 20px; }
.interview-saved { color: var(--el-color-success-dark-2); background: var(--el-color-success-light-9); padding: 3px 7px; border-radius: 5px; font-size: 12px; }
.interview-byline { flex-wrap: wrap; margin-block: 12px 18px; padding-bottom: 14px; border-bottom: 1px solid var(--line); }
.interview-panel p { margin: 10px 0 0; white-space: pre-wrap; font-size: 14px; line-height: 1.7; }
.interview-timeline { list-style: none; padding: 0; margin: 10px 0; }
.interview-receipt { display:grid;gap:10px;margin-top:16px;font-size:13px }.interview-receipt a{color:var(--brand)}
.interview-timeline a { display: grid; gap: 4px; padding: 8px 10px; border-inline-start: 2px solid var(--line); color: var(--text); font-size: 13px; text-decoration: none; }
.interview-timeline a[aria-current=page] { border-color: var(--brand); background: var(--brand-soft); }
@media (max-width: 1080px) { .interview-content { grid-template-columns: minmax(180px, .85fr) minmax(0,1.65fr); } .interview-context { grid-row: span 2; } }
@media (max-width: 800px) { .interview-content { grid-template-columns: minmax(0,1fr); } .interview-body { grid-row: 1; } .interview-follow { grid-row: 2; } .interview-context { grid-row: 3; } }
</style>
