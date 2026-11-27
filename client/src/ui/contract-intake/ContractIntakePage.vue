<script setup lang="ts">
import { confirmAction } from '../primitives/confirm-action'
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { Delete, Document, Plus, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElMessage, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import type { FulfillmentStatus, IntakeContractItem, IntakeCustomer, IntakeRecord, WorkingDraftInfo } from '../../api/contract-intake'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import { contractLocation, contractMode, rememberContract } from '../../application/contract-workspace'
import { deleteIntakeContract, displayContractNumber, fulfillmentLabels, fulfillmentTag,
  listIntakeContracts, listWorkingContracts, loadIntakeContext, searchIntakeCustomers } from '../../application/contract-intake'
import ContractAgentIntake from './ContractAgentIntake.vue'
import ContractDetailsDrawer from './ContractDetailsDrawer.vue'
import ContractCustomerSelect from './ContractCustomerSelect.vue'
import ContractFulfillmentDialog from './ContractFulfillmentDialog.vue'
import ContractFollowUpDrawer from './ContractFollowUpDrawer.vue'
import './contract-intake.css'
import { organizationFor, readConversationOrganization, saveConversationOrganization, refreshConversationOrganization } from '../../application/conversation-organization'
import ConversationOrganizer from '../history/ConversationOrganizer.vue'

const route = useRoute(), router = useRouter()
const mode = computed(() => route.name === 'contract-conversation' ? 'agent' : contractMode(route.query))
const showingAgent = computed(() => mode.value === 'agent')
const requestedDraft = computed(() => typeof route.params.draftId === 'string' && route.params.draftId
  ? route.params.draftId : typeof route.query.draft === 'string' ? route.query.draft : undefined)
const showingWorkspace = computed(() => showingAgent.value || !!requestedDraft.value && route.query.scope !== 'list' || route.query.view === 'manual')
const editor = ref<InstanceType<typeof ContractAgentIntake>>()
const organizations = shallowRef<string[]>([]), materialOrganizations = shallowRef<string[]>([])
const registrationUnavailableReason = ref(''), loadingContext = ref(true), contextError = ref('')
const canDraft = computed(() => organizations.value.length > 0)
const agentBusy = ref(false)
const contracts = shallowRef<IntakeContractItem[]>([]), drafts = shallowRef<WorkingDraftInfo[]>([])
const historyOffset = ref(0), draftOffset = ref(0), moreRecords = ref(false), moreDrafts = ref(false)
const historyLoading = ref(false), historyError = ref(''), draftLoading = ref(false), draftError = ref('')
const listTab = ref<'contracts' | 'drafts' | 'deleted'>('contracts')
const organizingDraft = shallowRef<WorkingDraftInfo>()
const visibleDrafts = computed(() => drafts.value.filter(draft =>
  (organizationFor('CONTRACT_DRAFT', draft.id)?.state ?? 'ACTIVE') === (listTab.value === 'deleted' ? 'DELETED' : 'ACTIVE')))
const changingRecord = ref(false)
const statusFilter = ref<FulfillmentStatus | null>(null), deleting = ref<string>()
const detailId = ref(''), viewing = ref(false), detailVersion=ref(0)
const fulfillmentTarget = shallowRef<IntakeRecord>(), followUpTarget = ref<string>()
const materialLabels: Record<string, string> = { DRAFT: '草稿', PENDING: '审核中', APPROVED: '已发布', RETURNED: '已退回', RESTRICTED: '按权限查看' }
let historyRequest = 0, draftRequest = 0
const agentCustomer = shallowRef<IntakeCustomer>()
const customers = shallowRef<IntakeCustomer[]>([]), customerLoading = ref(false), customerError = ref(''), moreCustomers = ref(false)
const agentSearchTerm = ref(''), agentCustomerId = ref('')
let customerRequest = 0, customerOffset = 0
watch(agentCustomerId, id => { agentCustomer.value = customers.value.find(customer => customer.id === id) })
async function searchAgentCustomers(query: string, append = false) {
  const request = ++customerRequest; agentSearchTerm.value = query.trim(); customerLoading.value = true
  try {
    const result = await searchIntakeCustomers(query, append ? customerOffset : 0)
    if (request !== customerRequest) return
    customers.value = append ? [...customers.value, ...result.items] : result.items
    customerOffset = (append ? customerOffset : 0) + result.items.length; moreCustomers.value = result.hasMore
  } catch (failure) { customerError.value = errorMessage(failure) }
  finally { if (request === customerRequest) customerLoading.value = false }
}
function resetAgentCustomer() { agentCustomer.value = undefined; agentCustomerId.value = ''; agentSearchTerm.value = ''; customers.value = [] }
async function refreshContext() {
  loadingContext.value = true; contextError.value = ''
  try {
    const context = await loadIntakeContext()
    organizations.value = context.managedOrganizations; materialOrganizations.value = context.materialOrganizations ?? context.managedOrganizations
    registrationUnavailableReason.value = context.registrationUnavailableReason ?? ''
    await Promise.all([readHistory(), canDraft.value ? readDrafts() : undefined])
  } catch (failure) { contextError.value = errorMessage(failure) }
  finally { loadingContext.value = false }
}
async function readHistory(offset = 0) {
  const request = ++historyRequest; historyLoading.value = true; historyError.value = ''
  try {
    const rows = await listIntakeContracts(offset, statusFilter.value)
    if (request !== historyRequest) return
    contracts.value = rows; historyOffset.value = offset; moreRecords.value = rows.length === 50
  } catch (failure) { if (request === historyRequest) historyError.value = errorMessage(failure) }
  finally { if (request === historyRequest) historyLoading.value = false }
}
async function readDrafts(offset = 0) {
  const request = ++draftRequest; draftLoading.value = true; draftError.value = ''
  try {
    const [rows] = await Promise.all([listWorkingContracts(offset, false), refreshConversationOrganization()])
    if (request !== draftRequest) return
    drafts.value = rows; draftOffset.value = offset; moreDrafts.value = rows.length === 30
  } catch (failure) { if (request === draftRequest) draftError.value = errorMessage(failure) }
  finally { if (request === draftRequest) draftLoading.value = false }
}
async function changeRecordState(id: string, deleted: boolean) {
  if (changingRecord.value) return
  if (deleted) {
    try { await confirmAction('将这条未完成录入移到已删除录入，可恢复继续填写。', '删除录入记录', { type: 'warning', confirmButtonText: '删除' }) } catch { return }
  }
  changingRecord.value = true
  try {
    const entry = await readConversationOrganization('CONTRACT_DRAFT', id)
    await saveConversationOrganization('CONTRACT_DRAFT', id, {
      version: entry.version, category: entry.category, projectId: entry.projectId, state: deleted ? 'DELETED' : 'ACTIVE',
    })
    await readDrafts(draftOffset.value)
  } catch (failure) { draftError.value = errorMessage(failure) }
  finally { changingRecord.value = false }
}
function selectContext(draftId?: string, contractId?: string) {
  if (draftId === requestedDraft.value && contractId === route.query.contract) return
  void router.replace(contractLocation(mode.value, { ...route.query, draft: draftId, contract: contractId, detail: undefined, scope: undefined }))
}
async function showList(tab: 'contracts' | 'drafts') {
  listTab.value = tab
  await router.push({ name: 'contract-intake', query: { ...route.query, view: 'ledger', scope: 'list', detail: undefined } })
  if (tab === 'drafts') await readDrafts()
  else await readHistory()
}
async function changeMode(view: 'agent' | 'ledger') { await router.push(contractLocation(view, { ...route.query, draft: requestedDraft.value })) }
async function newManual() {
  if (!canDraft.value) return
  await editor.value?.createManual()
  if (editor.value?.currentId) await router.push(contractLocation('ledger', { draft: editor.value.currentId }))
}
async function openWorking(id: string, view: 'agent' | 'ledger') { await router.push(contractLocation(view, { draft: id })) }
async function continueContract(id: string) {
  try {
    await router.push({ name: 'contract-follow-up-chat', params: { contractId: id } })
  } catch (failure) {
    ElMessage.error(errorMessage(failure))
  }
}
function openDraft(id: string) { detailId.value=id;viewing.value=true }
async function openRecord(id: string) {
  await router.push(contractLocation('ledger', { draft: editor.value?.currentId === id ? id : undefined, contract: id, detail: '1', scope: 'list' }))
}
async function removeContract(id: string) {
  try {
    await confirmAction('合同将从台账移除，相关履约待办关闭，材料保留供审计。', '删除合同', { type: 'warning', confirmButtonText: '删除合同', cancelButtonText: '取消', autofocus: false })
    deleting.value = id; await deleteIntakeContract(id); viewing.value = false; await readHistory(historyOffset.value)
  } catch (failure) { if (failure !== 'cancel' && failure !== 'close') ElMessage.error(errorMessage(failure)) }
  finally { deleting.value = undefined }
}
function openFulfillment(id: string) { fulfillmentTarget.value = contracts.value.find(contract => contract.id === id) }
async function fulfillmentChanged(id: string) {
  await editor.value?.refreshState()
  await readHistory(historyOffset.value)
  if (viewing.value && detailId.value === id) detailVersion.value++
}
watch(statusFilter, () => { void readHistory() })
watch(showingWorkspace, active => { if (!active) { void readHistory(historyOffset.value); if (canDraft.value) void readDrafts(draftOffset.value) } })
watch(() => route.query, query => { rememberContract({ ...query, draft: requestedDraft.value ?? null }); if (query.detail === '1' && typeof query.contract === 'string') void openDraft(query.contract) }, { immediate: true })
watch(viewing, value => { if (!value && route.query.detail) void router.replace({ query: { ...route.query, detail: undefined } }) })
onBeforeRouteUpdate(async to => {
  if (to.name === route.name && to.query.view === route.query.view && to.query.scope === route.query.scope
      && (to.params.draftId || to.query.draft) === editor.value?.currentId) return true
  return await editor.value?.prepareNavigation() ?? true
})
onBeforeRouteLeave(async () => !viewer.value || (await editor.value?.prepareNavigation() ?? true))
onMounted(async () => {
  await refreshContext(); await nextTick()
  if (route.query.view === 'manual' && !requestedDraft.value && canDraft.value) await newManual()
})
</script>

<template>
  <section class="intake-page admin-theme" :class="{ 'intake-page-chat': showingWorkspace && canDraft, 'intake-page-ledger': !showingWorkspace }" aria-label="合同管理">
    <AdminPageToolbar v-if="!showingWorkspace || !canDraft" title-id="intake-title" :title="showingAgent ? '合同对话' : listTab === 'drafts' ? '未完成录入' : listTab === 'deleted' ? '已删除录入' : '合同台账'" :icon="Document">
      <template #actions>
        <ElButton v-if="canDraft" :disabled="agentBusy" :icon="Plus" @click="newManual">手工录入合同</ElButton>
        <ElButton v-if="canDraft" :disabled="agentBusy" type="primary" @click="router.push(contractLocation('agent', {}))">新建合同录入对话</ElButton>
      </template>
    </AdminPageToolbar>
    <ElAlert v-if="contextError" type="error" :title="contextError" :closable="false" show-icon />
    <p v-if="loadingContext" role="status">正在读取合同权限…</p>
    <ElAlert v-if="!loadingContext && !canDraft" type="info" :title="showingAgent ? '当前账号暂不能办理合同录入对话' : '当前账号暂不能新建合同'"
      :description="registrationUnavailableReason || '请核对当前任职与合同权限。现有合同仍按服务器授权查看。'" :closable="false" show-icon />
    <section v-show="!showingWorkspace" class="intake-panel intake-history" aria-label="合同业务列表">
      <div class="admin-section-toolbar">
        <div class="admin-filters">
          <ElButton :type="listTab === 'contracts' ? 'primary' : 'default'" plain @click="listTab = 'contracts'">合同台账</ElButton>
          <ElButton v-if="canDraft" :type="listTab === 'drafts' ? 'primary' : 'default'" plain @click="listTab = 'drafts'; readDrafts()">未完成录入</ElButton>
          <ElButton v-if="canDraft" :type="listTab === 'deleted' ? 'primary' : 'default'" plain @click="listTab = 'deleted'; readDrafts()">已删除录入</ElButton>
          <ElSelect v-if="listTab === 'contracts'" v-model="statusFilter" clearable :value-on-clear="null" placeholder="全部履约状态" aria-label="按履约状态筛选" popper-class="admin-theme admin-select-menu">
            <ElOption v-for="(label, status) in fulfillmentLabels" :key="status" :label="label" :value="status" />
          </ElSelect>
        </div>
        <ElButton :icon="RefreshRight" :loading="historyLoading || draftLoading" @click="refreshContext">刷新</ElButton>
      </div>
      <ElAlert v-if="historyError || draftError" type="error" :title="listTab === 'contracts' ? historyError : draftError" :closable="false" />
      <ElTable v-if="listTab === 'contracts'" class="admin-table" :data="contracts" height="100%" row-key="id" empty-text="没有符合条件的合同">
        <ElTableColumn label="合同编号" prop="number" width="165" show-overflow-tooltip><template #default="{ row }">{{ displayContractNumber(row.number) }}</template></ElTableColumn>
        <ElTableColumn label="合同标题" prop="title" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <button v-if="row.canViewDraft" type="button" class="intake-ledger-link intake-ledger-title" :aria-label="'查看合同详情：' + row.title" @click="openRecord(row.id)">{{ row.title }}</button>
            <template v-else>{{ row.title }}</template>
          </template>
        </ElTableColumn>
        <ElTableColumn label="签署日期" prop="signedOn" width="120" />
        <ElTableColumn label="履约状态" width="108"><template #default="{ row }">
          <component :is="row.canMaintainFulfillment ? 'button' : 'span'" :type="row.canMaintainFulfillment ? 'button' : undefined"
            :aria-label="row.canMaintainFulfillment ? '查看履约状态：' + row.title : undefined"
            :class="{ 'intake-ledger-link': row.canMaintainFulfillment }" @click="row.canMaintainFulfillment && openFulfillment(row.id)">
            <ElTag effect="plain" :type="fulfillmentTag(row.fulfillmentStatus)">{{ fulfillmentLabels[(row.fulfillmentStatus ?? 'UNRECORDED') as FulfillmentStatus] }}</ElTag>
          </component>
        </template></ElTableColumn>
        <ElTableColumn label="材料状态" width="94"><template #default="{ row }">{{ materialLabels[row.status] || row.status }}</template></ElTableColumn>
        <ElTableColumn label="操作" width="220" fixed="right" align="right"><template #default="{ row }"><div class="intake-ledger-actions">
          <ElButton v-if="row.canViewDraft" link type="primary" @click="openRecord(row.id)">合同详情</ElButton>
          <ElButton v-if="row.canMaintainFulfillment || row.canFinance || (row.canViewDraft && canDraft)" link type="primary" @click="continueContract(row.id)">打开合同对话</ElButton>
          <ElButton v-if="row.canMaintainFulfillment" link type="primary" @click="openFulfillment(row.id)">履约状态</ElButton>
          <ElButton v-if="row.canViewDraft && row.canMaintainFulfillment || row.canFinance" link type="primary" @click="followUpTarget = row.id">履约跟进</ElButton>
          <ElButton v-if="row.canDelete" link type="danger" :icon="Delete" :loading="deleting === row.id" @click="removeContract(row.id)">删除</ElButton>
        </div></template></ElTableColumn>
      </ElTable>
      <ElTable v-else class="admin-table" :data="visibleDrafts" height="100%" row-key="id" :empty-text="listTab === 'deleted' ? '暂无已删除的录入记录' : '暂无未完成的合同录入'">
        <ElTableColumn label="合同事项" min-width="240" show-overflow-tooltip><template #default="{ row }">{{ row.title || row.filename || '未命名合同' }}</template></ElTableColumn>
        <ElTableColumn prop="filename" label="原件" min-width="180" show-overflow-tooltip />
        <ElTableColumn label="办理状态" width="140"><template #default="{ row }"><ElTag :type="row.registered ? 'success' : 'warning'" effect="plain">{{ row.registered ? '已登记到台账' : '未完成录入' }}</ElTag></template></ElTableColumn>
        <ElTableColumn label="操作" width="320" align="right"><template #default="{ row }">
          <ElButton v-if="listTab === 'deleted'" link type="primary" :disabled="changingRecord" @click="changeRecordState(row.id, false)">恢复录入</ElButton>
          <template v-else><ElButton link @click="organizingDraft = row as WorkingDraftInfo">整理录入</ElButton><ElButton link type="primary" @click="openWorking(row.id, 'ledger')">继续填写</ElButton><ElButton link type="primary" @click="openWorking(row.id, 'agent')">打开对话</ElButton><ElButton link type="danger" :disabled="changingRecord" @click="changeRecordState(row.id, true)">删除录入</ElButton></template>
        </template></ElTableColumn>
      </ElTable>
      <div class="intake-history-nav"><ElButton :disabled="listTab === 'contracts' ? historyLoading || !historyOffset : draftLoading || !draftOffset" @click="listTab === 'contracts' ? readHistory(historyOffset - 50) : readDrafts(draftOffset - 30)">上一页</ElButton><ElButton :disabled="listTab === 'contracts' ? historyLoading || !moreRecords : draftLoading || !moreDrafts" @click="listTab === 'contracts' ? readHistory(historyOffset + 50) : readDrafts(draftOffset + 30)">下一页</ElButton></div>
    </section>
    <ContractAgentIntake v-if="canDraft" ref="editor" v-show="showingWorkspace" :class="{ 'intake-form': !showingAgent }"
      :active="showingWorkspace" :presentation="showingAgent ? 'agent' : 'business'" :requested-draft-id="requestedDraft" :customer="agentCustomer"
      @context="selectContext" @switch-mode="changeMode" @reset="resetAgentCustomer" @busy="agentBusy = $event" @open-record="openRecord" @open-follow-up="followUpTarget = $event">
      <template #navigation><ElButton text :disabled="agentBusy" @click="changeMode(showingAgent ? 'ledger' : 'agent')">{{ showingAgent ? '业务方式办理' : '继续对话' }}</ElButton><ElButton text :disabled="agentBusy" @click="showList('contracts')">合同台账</ElButton><ElButton text :disabled="agentBusy" @click="showList('drafts')">未完成录入</ElButton><ElButton v-if="!requestedDraft" text @click="newManual">手工录入</ElButton></template>
      <template #customer="{ disabled }"><ContractCustomerSelect v-model="agentCustomerId" :options="agentSearchTerm && !customerLoading ? customers.filter(customer => customer.enabled && organizations.includes(customer.organizationId)) : []" :search="searchAgentCustomers" aria-label="关联客户" :loading="!!agentSearchTerm && customerLoading" :more="!!agentSearchTerm && moreCustomers" :disabled="disabled" @more="searchAgentCustomers(agentSearchTerm, true)" /><ElAlert v-if="customerError" type="warning" :title="customerError" :closable="false" /></template>
    </ContractAgentIntake>
    <ContractDetailsDrawer v-if="viewing&&detailId" :key="detailId+':'+detailVersion" :contract-id="detailId" @close="viewing=false" />
    <ContractFulfillmentDialog v-if="fulfillmentTarget" :contract="fulfillmentTarget"
      @close="fulfillmentTarget = undefined" @saved="fulfillmentChanged" />
    <ContractFollowUpDrawer v-if="followUpTarget" :contract-id="followUpTarget" @close="followUpTarget = undefined" @changed="readHistory(historyOffset)" />
    <ConversationOrganizer v-if="organizingDraft" heading="整理录入记录" kind="CONTRACT_DRAFT" :subject-id="organizingDraft.id" :title="organizingDraft.title || organizingDraft.filename" @close="organizingDraft = undefined" @saved="organizingDraft = undefined; readDrafts(draftOffset)" />
  </section>
</template>

<style scoped>
.intake-ledger-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;gap:6px 10px;padding-block:4px}
.intake-ledger-actions .el-button{margin-left:0}
</style>
