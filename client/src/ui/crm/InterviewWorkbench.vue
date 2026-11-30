<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, useRoute } from 'vue-router'
import { ElAlert, ElButton } from 'element-plus'
import { ClipboardList } from 'lucide-vue-next'
import type { CustomerCard } from '../../api/crm'
import type { CustomerInterview, InterviewReceipt } from '../../api/customer-relationships'
import { errorMessage } from '../../api/workstation'
import { dateTimeInstant } from '../../application/appointment-time'
import { crmContext, readCustomer, refreshCrmContext } from '../../application/crm'
import { customerRelationshipActions as actions } from '../../application/customer-relationships'
import { viewer } from '../../application/session'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { confirmAction } from '../primitives/confirm-action'
import InterviewCustomerPicker from './InterviewCustomerPicker.vue'
import CustomerInterviewRecord from './CustomerInterviewRecord.vue'

const route = useRoute()
const customer = shallowRef<CustomerCard>(), company = shallowRef<CustomerCard>()
const scopes = computed(() => ({PERSON:crmContext.value?.customerScopes.PERSON?.managed ?? [], COMPANY:crmContext.value?.customerScopes.COMPANY?.managed ?? []}))
const companyScopes = computed(() => ({COMPANY:crmContext.value?.customerScopes.COMPANY?.readable.filter(
  org => scopes.value.PERSON.some(managed => managed.id === org.id)) ?? []}))
const loadingCompany = ref(false)
const linkedAllowed = computed(() => !loadingCompany.value && (company.value ? scopes.value.PERSON.some(org => org.id === company.value?.organizationId) : !!companyScopes.value.COMPANY.length))
const error = ref(''), formError = ref(''), historyError = ref(''), companyError = ref('')
const initializing = ref(true), saving = ref(false), historyLoading = ref(false), historyPage = ref(0)
const history = shallowRef<{items:CustomerInterview[];hasMore:boolean}>()
const fresh = () => ({requestId:crypto.randomUUID(),subject:'',outcome:'',nextStep:'',linked:false,contactName:'',contactPhone:'',contactEmail:'',taskTitle:'',deadline:''})
const draft = ref(fresh()), saved = shallowRef<{id:string;receipt?:InterviewReceipt}>()
const dirty = computed(() => Boolean(draft.value.subject || draft.value.outcome || draft.value.nextStep || draft.value.linked))
const valid = computed(() => draft.value.subject.trim() && (draft.value.outcome.trim() || draft.value.nextStep.trim()) &&
  (!draft.value.linked || (linkedAllowed.value && company.value && draft.value.contactName.trim() && draft.value.taskTitle.trim() && draft.value.deadline)))
let historyTicket = 0, selection = 0, sessionTicket = 0
async function loadHistory(index:number) {
  const target = customer.value, ticket = ++historyTicket
  if (!target) return
  historyLoading.value = true; historyError.value = ''; history.value = undefined; historyPage.value = index
  try { const result = await actions.history(target.id,index); if (ticket === historyTicket) history.value = result }
  catch (e) { if (ticket === historyTicket) historyError.value = errorMessage(e) }
  finally { if (ticket === historyTicket) historyLoading.value = false }
}
async function choose(row:CustomerCard) {
  const ticket = ++selection
  customer.value = row; company.value = row.type === 'COMPANY' ? row : undefined
  loadingCompany.value = Boolean(row.type === 'PERSON' && row.companyId)
  draft.value = fresh(); saved.value = undefined; formError.value = ''; companyError.value = ''
  void loadHistory(0)
  if (row.type === 'PERSON' && row.companyId) {
    try { const owner = await readCustomer(row.companyId); if (ticket === selection && owner.enabled) company.value = owner }
    catch (e) { if (ticket === selection) companyError.value = errorMessage(e) }
    finally { if (ticket === selection) loadingCompany.value = false }
  }
}
function resetSelection() {
  selection++; historyTicket++; customer.value = undefined; company.value = undefined; saved.value = undefined
  history.value = undefined; draft.value = fresh(); error.value = ''
}
async function initialize() {
  const ticket = ++sessionTicket
  resetSelection(); initializing.value = true
  try {
    await refreshCrmContext()
    if (ticket !== sessionTicket) return
    const id = route.query.customer
    if (typeof id === 'string') {
      const row = await readCustomer(id)
      if (ticket === sessionTicket && row.enabled && scopes.value[row.type].some(o => o.id === row.organizationId)) await choose(row)
    }
  } catch (e) { if (ticket === sessionTicket) error.value = errorMessage(e) }
  finally { if (ticket === sessionTicket) initializing.value = false }
}
watch(() => viewer.value?.employeeId, () => { void initialize() }, {immediate:true})
async function canLeave() {
  if (saving.value) return false
  if (!dirty.value) return true
  try { await confirmAction('本次访谈还未保存，确定放弃吗？','放弃访谈草稿'); return true } catch { return false }
}
onBeforeRouteLeave(canLeave)
async function changeCustomer() { if (await canLeave()) resetSelection() }
async function submit() {
  const row = customer.value
  if (!row || !valid.value || saving.value || saved.value) return
  const ticket = selection
  saving.value = true; formError.value = ''
  try {
    const d = draft.value
    const input = {requestId:d.requestId,subject:d.subject,outcome:d.outcome,nextStep:d.nextStep}
    if (d.linked && company.value) {
      const receipt = await actions.confirm(row.id,{...input,companyId:company.value.id,contactName:d.contactName,
        contactPhone:d.contactPhone,contactEmail:d.contactEmail,taskTitle:d.taskTitle,dueAt:dateTimeInstant(d.deadline+'+08:00','截止时间')})
      if (ticket !== selection) return
      saved.value = {id:receipt.interviewId,receipt}
    } else {
      const record = await actions.record(row.id,input)
      if (ticket !== selection) return
      saved.value = {id:record.id}
    }
    draft.value = fresh(); void loadHistory(0)
  } catch (e) { if (ticket === selection) formError.value = errorMessage(e) }
  finally { saving.value = false }
}
function detail(id:string) { return {name:'crm-interview-detail',params:{personId:customer.value!.id,interviewId:id},query:{from:'interviews'}} }
</script>
<template>
  <section class="visit-work admin-theme" aria-labelledby="visit-heading">
    <AdminPageToolbar title-id="visit-heading" title="客户访谈" :icon="ClipboardList">
      <template #actions><ElButton v-if="customer" :disabled="saving" @click="changeCustomer">更换客户</ElButton></template>
    </AdminPageToolbar>
    <ElAlert v-if="error" type="error" :title="error" :closable="false"/>
    <p v-if="initializing" role="status">正在核对可办理的客户…</p>
    <InterviewCustomerPicker v-else-if="!customer" :scopes="scopes" label="选择访谈客户" @select="choose"/>
    <template v-else>
      <header class="visit-customer"><h2>{{customer.name}}</h2><span>{{customer.type==='COMPANY'?'单位客户':'自然人客户'}} · {{customer.customerNumber || customer.id}}</span></header>
      <div class="visit-layout">
        <section class="visit-panel">
          <template v-if="saved">
            <h3>访谈已登记</h3>
            <nav class="visit-links" aria-label="办理回执">
              <RouterLink :to="detail(saved.id)">查看访谈记录</RouterLink>
              <template v-if="saved.receipt">
                <RouterLink :to="{name:'crm-person',params:{personId:saved.receipt.contactId}}">查看{{saved.receipt.contactCreated?'新增':'已关联'}}联系人</RouterLink>
                <RouterLink :to="{name:'my-task-detail',params:{taskId:saved.receipt.taskId}}">查看跟进待办</RouterLink>
              </template>
            </nav>
            <ElButton @click="saved=undefined">再记一次访谈</ElButton>
          </template>
          <form v-else @submit.prevent="submit">
            <h3>记录访谈</h3>
            <fieldset :disabled="saving">
              <label>访谈主题<input v-model="draft.subject" maxlength="200" required/></label>
              <label>沟通结果<textarea v-model="draft.outcome" rows="3" maxlength="2000"/></label>
              <label>下一步<textarea v-model="draft.nextStep" rows="2" maxlength="2000"/></label>
              <small>沟通结果与下一步至少填写一项。</small>
              <label v-if="linkedAllowed" class="check"><input v-model="draft.linked" type="checkbox"/>同时登记联系人并创建我的跟进待办</label>
              <template v-if="draft.linked">
                <p v-if="company">联系人归口单位 · <strong>{{company.name}}</strong></p>
                <InterviewCustomerPicker v-else :scopes="companyScopes" label="选择联系人归口单位" @select="company=$event"/>
                <label>联系人姓名<input v-model="draft.contactName" maxlength="100" required/></label>
                <div class="visit-pair"><label>联系电话<input v-model="draft.contactPhone" maxlength="64"/></label>
                  <label>电子邮箱<input v-model="draft.contactEmail" type="email" maxlength="200"/></label></div>
                <label>我的待办事项<input v-model="draft.taskTitle" maxlength="200" required/></label>
                <label>截止时间（北京时间）<input v-model="draft.deadline" type="datetime-local" required/></label>
              </template>
              <small v-if="companyError">{{companyError}}</small>
            </fieldset>
            <ElAlert v-if="formError" type="error" :title="formError" :closable="false"/>
            <ElButton native-type="submit" type="primary" :loading="saving" :disabled="!valid">{{draft.linked?'确认登记访谈、联系人和待办':'保存访谈'}}</ElButton>
          </form>
        </section>
        <section class="visit-panel" aria-label="该客户的访谈历史"><h3>历次访谈</h3>
          <ElAlert v-if="historyError" type="error" :title="historyError" :closable="false"/>
          <p v-else-if="historyLoading" role="status">正在读取访谈记录…</p>
          <p v-else-if="!history?.items.length">该客户暂无访谈记录。</p>
          <CustomerInterviewRecord v-for="record in history?.items" :key="record.id" :record="record" can-open @open="$router.push(detail(record.id))"/>
          <nav v-if="historyPage || history?.hasMore" class="visit-links" aria-label="访谈分页">
            <ElButton :disabled="historyLoading || !historyPage" @click="loadHistory(historyPage-1)">上一页</ElButton>
            <ElButton :disabled="historyLoading || !history?.hasMore" @click="loadHistory(historyPage+1)">下一页</ElButton>
          </nav>
        </section>
      </div>
    </template>
  </section>
</template>
<style scoped>
.visit-work{height:100%;min-width:0;overflow:auto;box-sizing:border-box;padding:20px clamp(16px,2vw,32px);color:var(--text)}.visit-work>.visit-picker{max-width:860px;padding-block:18px}.visit-customer{display:flex;gap:12px;align-items:baseline;flex-wrap:wrap;margin:12px 0 16px}.visit-customer h2,.visit-panel h3{margin:0}.visit-customer span,.visit-work small{color:var(--muted)}.visit-layout{display:grid;grid-template-columns:minmax(280px,1.25fr) minmax(220px,1fr);gap:18px;align-items:start}.visit-panel{display:grid;gap:12px;min-width:0;border:1px solid var(--line);border-radius:8px;padding:16px}.visit-panel h3{font-size:17px}.visit-panel form,.visit-panel fieldset,.visit-panel label{display:grid;gap:7px}.visit-panel form,.visit-panel fieldset{gap:13px}.visit-panel fieldset{border:0;padding:0;margin:0;min-width:0}.visit-panel form>.el-button,.visit-panel>.el-button{justify-self:start}.visit-panel label{font-size:14px}.visit-panel input,.visit-panel textarea{box-sizing:border-box;width:100%;padding:8px;border:1px solid var(--line);border-radius:5px;background:var(--surface);color:inherit;font:inherit}.visit-panel .check,.visit-links{display:flex;gap:9px;align-items:center;flex-wrap:wrap}.visit-links a{color:var(--brand)}.visit-panel input[type=checkbox]{width:auto}.visit-pair{display:grid;grid-template-columns:1fr 1fr;gap:12px}.visit-panel p{margin:0}.visit-panel:has(.interview-card){align-content:start}
@media(max-width:850px){.visit-layout,.visit-pair{grid-template-columns:1fr}}
</style>
