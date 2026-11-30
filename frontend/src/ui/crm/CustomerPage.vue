<script setup lang="ts">
import AdminPage from '../primitives/AdminPage.vue'
import AdminDrawer from '../primitives/AdminDrawer.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter,onBeforeRouteLeave } from 'vue-router'
import { EditPen, OfficeBuilding, Plus, RefreshRight, Search, SetUp, Setting, StarFilled, Upload, User, View } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElDescriptions, ElDescriptionsItem, ElIcon, ElInput, ElMessage, ElOption, ElTabPane, ElTabs, ElRate, ElSelect, ElTable, ElTableColumn, ElTag, vLoading } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import type { CustomerCard, CustomerPage, CustomerType } from '../../api/crm'
import { errorMessage } from '../../api/workstation'
import { crmContext, findCustomers, readCustomer, refreshCrmContext } from '../../application/crm'
import { adminTableTooltip } from '../admin-theme'
import './customer-page.css'
import '../primitives/business-records.css'
import CustomerEditor from './CustomerEditor.vue'
import CustomerMaintenanceDialog from './CustomerMaintenanceDialog.vue'
import CustomerImportDialog from './CustomerImportDialog.vue'
import CustomerNatureDialog from './CustomerNatureDialog.vue'
import CustomerRelationshipsPanel from './CustomerRelationshipsPanel.vue'
import {confirmAction} from '../primitives/confirm-action'

const customerTabs = [
  { name: 'PERSON', label: '自然人客户' },
  { name: 'COMPANY', label: '单位客户' },
] as const
const PAGE_SIZE = 20
const route = useRoute()
const router = useRouter()
const type = ref<CustomerType>(typeof route.query.company === 'string' ? 'COMPANY' : 'PERSON')
const query = ref('')
const search = ref('')
const department = ref('')
const pageNumber = ref(1)
const page = shallowRef<CustomerPage>()
const loadingContext = ref(true)
const loading = ref(false)
const error = ref('')
let listRequest = 0

const editor = shallowRef<{ existing?: CustomerCard; department?: string }>()
const showMaintenance = ref(false)
const showUnitNatures = ref(false)
const importingType = ref<CustomerType>()
const showingDetail = ref(false)
const relationshipsEditor=ref<InstanceType<typeof CustomerRelationshipsPanel>>()
async function mayCloseDetail(){
  if(relationshipsEditor.value?.busy)return false
  if(relationshipsEditor.value?.hasChanges)try{await confirmAction('客户关系或访谈尚未保存，确定放弃吗？','放弃未保存的修改')}catch{return false}
  relationshipsEditor.value?.cancel();return true
}
async function closeDetail(done:()=>void){if(await mayCloseDetail())done()}
onBeforeRouteLeave(mayCloseDetail)
const detail = shallowRef<CustomerCard>()
const detailError = ref('')
const detailLoading = ref(false)
const relationshipSection = ref<HTMLElement>()
watch(relationshipSection, section => {
  if (section && (route.query.activity === 'interviews' || (route.query.section === 'relationships' && route.query.company === detail.value?.id)))
    section.scrollIntoView({block:'start'})
}, {flush:'post'})
let detailRequest = 0
const linkedPeople = shallowRef<CustomerPage>()
const linkedPage = ref(1)
const linkedLoading = ref(false)
const linkedError = ref('')
let linkedRequest = 0

const context = crmContext
const readable = computed(() => context.value?.customerScopes[type.value]?.readable ?? [])
const managed = computed(() => context.value?.customerScopes[type.value]?.managed ?? [])
const importable = computed(() => context.value?.customerScopes[type.value]?.importable ?? [])
const canCreate = computed(() => managed.value.length > 0)
const isPerson = computed(() => type.value === 'PERSON')
const typeName = computed(() => isPerson.value ? '自然人' : '单位')
const typeIcon = computed(() => isPerson.value ? User : OfficeBuilding)

function departmentName(id: string) { return context.value?.readableOrganizations.find(org => org.id === id)?.name ?? id }
function natureName(id: string | null) {
  if (!id) return '—'
  const nature = context.value?.unitNatures.find(item => item.id === id)
  if (nature) return nature.name + (nature.enabled ? '' : '（已停用）')
  const legacy = context.value?.classifications.find(item => item.id === id)
  return legacy ? legacy.name + '（原分类）' : '原有分类'
}
function canEdit(organizationId: string, kind = type.value) {
  return context.value?.customerScopes[kind]?.managed.some(org => org.id === organizationId) ?? false
}
function companyName(id: string | null) {
  const names = page.value?.companyNames
  return id && names && Object.hasOwn(names, id) ? names[id] : undefined
}

async function loadList() {
  const request = ++listRequest
  if (loadingContext.value || !readable.value.length) {
    loading.value = false
    return
  }
  const pageIndex = pageNumber.value
  loading.value = true
  error.value = ''
  try {
    const result = await findCustomers({
      type: type.value, q: search.value, organizationId: department.value || undefined,
      offset: (pageIndex - 1) * PAGE_SIZE, limit: PAGE_SIZE,
    })
    if (request !== listRequest) return
    if (pageIndex > 1 && !result.items.length) {
      pageNumber.value = pageIndex - 1
      return
    }
    page.value = result
  } catch (failure) { if (request === listRequest) error.value = errorMessage(failure) }
  finally { if (request === listRequest) loading.value = false }
}

async function refresh() {
  loadingContext.value = true
  error.value = ''
  ++listRequest
  loading.value = false
  try { await refreshCrmContext() }
  catch (failure) { error.value = errorMessage(failure); return }
  finally { loadingContext.value = false }
  if (!readable.value.length) page.value = undefined
  await loadList()
}

watch(query, (value, _, cleanup) => {
  const timer = setTimeout(() => { search.value = value.trim() }, 250)
  cleanup(() => clearTimeout(timer))
})
watch([type, search, department], () => {
  page.value = undefined
  if (department.value && !readable.value.some(org => org.id === department.value)) department.value = ''
  if (pageNumber.value === 1) void loadList()
  else pageNumber.value = 1
})
watch(pageNumber, loadList)
onMounted(() => {
  void refresh()
  if (typeof route.query.company === 'string') void openDetail(route.query.company)
})

async function loadLinkedPeople(number = 1) {
  const companyId = detail.value?.id
  if (!companyId || detail.value?.type !== 'COMPANY') return
  const request = ++linkedRequest
  linkedLoading.value = true
  linkedError.value = ''
  try {
    const result = await findCustomers({ type: 'PERSON', q: '', companyId, offset: (number - 1) * PAGE_SIZE, limit: PAGE_SIZE })
    if (request === linkedRequest) {
      linkedPeople.value = result
      linkedPage.value = number
    }
  } catch (failure) {
    if (request === linkedRequest) linkedError.value = errorMessage(failure)
  } finally { if (request === linkedRequest) linkedLoading.value = false }
}

async function openDetail(id: string) {
  const request = ++detailRequest
  ++linkedRequest
  showingDetail.value = true
  detailLoading.value = true
  detailError.value = ''
  detail.value = undefined
  linkedPeople.value = undefined
  linkedPage.value = 1
  linkedError.value = ''
  try {
    const card = await readCustomer(id)
    if (request !== detailRequest) return
    if (card.type !== 'COMPANY') throw new Error('所选记录不是单位客户')
    detail.value = card
    void loadLinkedPeople()
  } catch (failure) { if (request === detailRequest) detailError.value = errorMessage(failure) }
  finally { if (request === detailRequest) detailLoading.value = false }
}

function openEditor(customer?: CustomerCard) {
  if (customer?.type === 'PERSON') return openPerson(customer.id, true)
  if (!customer && isPerson.value) return router.push({ name: 'crm-person-new', query: { department: department.value || undefined } })
  editor.value = customer
    ? { existing: customer }
    : { department: department.value }
}

function openPerson(personId: string, editing = false, company?: string, section?: 'attributes') {
  const selected = section ?? (!editing && route.query.activity === 'interviews' ? 'relationships' : undefined)
  return router.push({ name: 'crm-person', params: { personId }, query: { edit: editing ? '1' : undefined, company, section:selected } })
}

function editListedCustomer(id: string) {
  const customer = page.value?.items.find(item => item.id === id)
  if (customer) openEditor(customer)
}

function openLinkedPerson() {
  if (!detail.value || detail.value.type !== 'COMPANY') return
  return router.push({ name: 'crm-person-new', query: { department: detail.value.organizationId, company: detail.value.id } })
}

async function saved(card: CustomerCard) {
  const original = editor.value?.existing
  editor.value = undefined
  ElMessage.success(original ? '客户资料已更新' : '客户已建档')
  void loadList()
  if (showingDetail.value && detail.value?.id === card.id) await openDetail(card.id)
}
</script>

<template>
  <AdminPage class="crm-page crm-list-page" aria-labelledby="crm-title">
    <AdminPageToolbar title-id="crm-title" title="客户管理" :icon="User">
      <template #actions>
        <ElButton v-if="context?.canConfigure" class="admin-action" :icon="Setting" plain @click="showMaintenance = true">维护岗位</ElButton>
        <ElButton v-if="!isPerson && context?.canManageUnitNatures" class="admin-action" :icon="Setting" plain
          @click="showUnitNatures = true">分类管理</ElButton>
        <ElButton class="admin-action" :icon="RefreshRight" plain :loading="loadingContext" @click="refresh">刷新</ElButton>
        <ElButton v-if="importable.length" class="admin-action" :icon="Upload" plain :disabled="loadingContext"
          @click="importingType = type">批量导入</ElButton>
        <ElButton v-if="canCreate" class="admin-action" :icon="Plus" type="primary"
          :disabled="loadingContext" @click="openEditor()">新增{{ typeName }}</ElButton>
      </template>
    </AdminPageToolbar>
    <p v-if="route.query.activity === 'interviews'">选择客户并打开详情，进入「关系与访谈」。</p>
    <ElTabs v-model="type" class="crm-tabs crm-list-tabs" aria-label="客户类型">
      <ElTabPane v-for="item in customerTabs" :key="item.name" :name="item.name" :label="item.label">
        <template v-if="type === item.name">
          <div v-if="readable.length" class="admin-filters crm-list-filters" role="search" aria-label="筛选客户">
            <ElInput v-model="query" class="admin-search" :prefix-icon="Search" clearable :maxlength="200"
              placeholder="搜索名称、别称、电话或编号" aria-label="搜索客户" />
            <ElSelect v-model="department" class="admin-department" filterable clearable :value-on-clear="''"
              placeholder="全部部门" popper-class="admin-theme admin-select-menu" aria-label="负责部门">
              <ElOption v-for="org in readable" :key="org.id" :label="org.name" :value="org.id" />
            </ElSelect>
          </div>
          <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
          <div class="table-frame admin-table-frame business-record-viewport">
            <ElTable v-loading="loading || loadingContext" class="admin-table business-record-table" :data="page?.items ?? []" row-key="id"
              height="100%" table-layout="fixed" tooltip-effect="light" :tooltip-options="adminTableTooltip"
              :empty-text="!loadingContext && !readable.length ? '当前账号没有客户资料读取范围' : (search || department ? '未找到匹配的客户' : '暂无' + typeName + '客户')">
              <ElTableColumn :label="isPerson ? '姓名' : '单位名称'" class-name="record-title" min-width="135" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="crm-customer-name">
                    <ElIcon aria-hidden="true"><component :is="typeIcon" /></ElIcon><span>{{ row.name }}</span>
                  </span>
                </template>
              </ElTableColumn>
              <ElTableColumn label="客户编号" prop="customerNumber" class-name="record-field crm-number-cell" width="106" show-overflow-tooltip />
              <ElTableColumn v-if="isPerson" key="company" label="归口单位" class-name="record-field crm-company-cell" min-width="145" show-overflow-tooltip>
                <template #default="{ row }">
                  <ElButton v-if="companyName(row.companyId)" class="admin-row-action" type="primary" link
                    @click="openDetail(row.companyId)">{{ companyName(row.companyId) }}</ElButton>
                  <span v-else class="crm-muted">{{ row.companyId ? '已关联' : '未关联' }}</span>
                </template>
              </ElTableColumn>
              <ElTableColumn v-else key="nature" label="单位性质" class-name="record-field crm-nature-cell" min-width="122" show-overflow-tooltip>
                <template #default="{ row }">{{ natureName(row.categoryId) }}</template>
              </ElTableColumn>
              <ElTableColumn v-if="!isPerson" key="rating" label="星级" class-name="record-field crm-rating-cell" width="84" align="center">
                <template #default="{ row }">
                  <span v-if="row.rating?.stars" class="crm-rating-label"><ElIcon aria-hidden="true"><StarFilled /></ElIcon>{{ row.rating.stars }} 星</span>
                  <span v-else class="crm-muted">未分级</span>
                </template>
              </ElTableColumn>
              <ElTableColumn label="联系电话" class-name="record-field crm-phone-cell" min-width="125" show-overflow-tooltip>
                <template #default="{ row }">{{ row.phone || '—' }}</template>
              </ElTableColumn>
              <ElTableColumn label="负责部门" class-name="record-field crm-org-cell" min-width="115" show-overflow-tooltip>
                <template #default="{ row }">{{ departmentName(row.organizationId) }}</template>
              </ElTableColumn>
              <ElTableColumn label="状态" class-name="crm-status-cell" width="76" align="center">
                <template #default="{ row }"><ElTag :type="row.enabled ? 'success' : 'info'" size="small" effect="plain">{{ row.enabled ? '启用' : '停用' }}</ElTag></template>
              </ElTableColumn>
              <ElTableColumn label="操作" class-name="record-actions" :width="isPerson ? 219 : 134" align="right" fixed="right">
                <template #default="{ row }">
                  <ElButton class="admin-row-action" type="primary" link :icon="View" @click="row.type === 'PERSON' ? openPerson(row.id) : openDetail(row.id)">详情</ElButton>
                  <ElButton v-if="canEdit(row.organizationId)" class="admin-row-action" type="primary" link :icon="EditPen" @click="editListedCustomer(row.id)">编辑</ElButton>
                  <ElButton v-if="row.type === 'PERSON'" class="admin-row-action" type="primary" link :icon="SetUp"
                    @click="openPerson(row.id, false, undefined, 'attributes')">客户属性</ElButton>
                </template>
              </ElTableColumn>
            </ElTable>
          </div>
          <footer v-if="readable.length" class="table-footer crm-pagination" aria-label="客户分页">
            <span aria-live="polite">第 {{ pageNumber }} 页 · 每页 {{ PAGE_SIZE }} 条</span>
            <div>
              <ElButton size="small" :disabled="loading || pageNumber <= 1" @click="pageNumber--">上一页</ElButton>
              <ElButton size="small" :disabled="loading || !page?.hasMore" @click="pageNumber++">下一页</ElButton>
            </div>
          </footer>
        </template>
      </ElTabPane>
    </ElTabs>
    <template #overlays>

    <AdminDrawer v-model="showingDetail" title="客户详情" size="min(820px, 94vw)" append-to-body :before-close="closeDetail"
      modal-class="admin-theme admin-dialog-overlay" class="admin-theme admin-drawer">
      <p v-if="detailLoading" role="status" class="crm-muted">正在读取客户资料…</p>
      <ElAlert v-else-if="detailError" type="error" :title="detailError" :closable="false" show-icon />
      <div v-else-if="detail" class="crm-detail">
        <header class="crm-detail-heading">
          <div>
            <h2>{{ detail.name }}</h2>
            <ElTag effect="plain" size="small">单位客户</ElTag>
            <ElTag :type="detail.enabled ? 'success' : 'info'" effect="plain" size="small">{{ detail.enabled ? '启用' : '停用' }}</ElTag>
          </div>
          <ElButton v-if="canEdit(detail.organizationId, detail.type)" class="admin-action" plain :icon="EditPen" @click="openEditor(detail)">编辑</ElButton>
        </header>
        <ElDescriptions :column="1" border>
          <ElDescriptionsItem label="客户编号">{{ detail.customerNumber || '—' }}</ElDescriptionsItem>
          <ElDescriptionsItem label="负责部门">{{ departmentName(detail.organizationId) }}</ElDescriptionsItem>
          <ElDescriptionsItem v-if="detail.contactName" label="原登记联系人">{{ detail.contactName }}</ElDescriptionsItem>
          <ElDescriptionsItem label="单位性质">{{ natureName(detail.categoryId) }}</ElDescriptionsItem>
          <ElDescriptionsItem label="客户星级">
            <ElRate v-if="detail.rating?.stars" :model-value="detail.rating.stars" disabled
              :aria-label="detail.rating.stars + ' 星'" />
            <span v-else class="crm-muted">未分级</span>
          </ElDescriptionsItem>
          <ElDescriptionsItem v-if="detail.rating?.stars" label="分级理由">
            <span class="crm-notes">{{ detail.rating.reason }}</span>
          </ElDescriptionsItem>
          <ElDescriptionsItem label="别称与代号">
            <div v-if="detail.aliases.length" class="crm-aliases">
              <ElTag v-for="alias in detail.aliases" :key="alias" effect="plain">{{ alias }}</ElTag>
            </div>
            <span v-else>—</span>
          </ElDescriptionsItem>
          <ElDescriptionsItem label="电话">{{ detail.phone || '—' }}</ElDescriptionsItem>
          <ElDescriptionsItem label="邮箱">{{ detail.email || '—' }}</ElDescriptionsItem>
          <ElDescriptionsItem label="备注"><span class="crm-notes">{{ detail.notes || '—' }}</span></ElDescriptionsItem>
        </ElDescriptions>
        <div ref="relationshipSection"><CustomerRelationshipsPanel ref="relationshipsEditor" :key="detail.id" :customer-id="detail.id" :can-maintain="canEdit(detail.organizationId,detail.type)" /></div>
        <section aria-labelledby="linked-people-title">
          <div class="crm-detail-heading">
            <h3 id="linked-people-title">归口自然人</h3>
            <ElButton v-if="context?.customerScopes.PERSON?.managed.length && detail.enabled" :icon="Plus"
              class="admin-action" plain @click="openLinkedPerson">新增自然人</ElButton>
          </div>
          <ElAlert v-if="linkedError" class="crm-linked-error" type="error" :title="linkedError" :closable="false" show-icon />
          <ElTable v-loading="linkedLoading" class="admin-table" :data="linkedPeople?.items ?? []" max-height="280" row-key="id"
            empty-text="暂无可查看的归口自然人">
            <ElTableColumn prop="name" label="姓名" min-width="105" show-overflow-tooltip />
            <ElTableColumn label="电话" min-width="125" show-overflow-tooltip>
              <template #default="{ row }">{{ row.phone || '—' }}</template>
            </ElTableColumn>
            <ElTableColumn label="操作" width="74" align="right">
              <template #default="{ row }"><ElButton link type="primary" @click="openPerson(row.id, false, detail?.id)">详情</ElButton></template>
            </ElTableColumn>
          </ElTable>
          <div v-if="linkedPage > 1 || linkedPeople?.hasMore" class="table-footer crm-pagination">
            <span>第 {{ linkedPage }} 页</span>
            <div>
              <ElButton size="small" :disabled="linkedLoading || linkedPage <= 1" @click="loadLinkedPeople(linkedPage - 1)">上一页</ElButton>
              <ElButton size="small" :disabled="linkedLoading || !linkedPeople?.hasMore" @click="loadLinkedPeople(linkedPage + 1)">下一页</ElButton>
            </div>
          </div>
        </section>
      </div>
    </AdminDrawer>

    <CustomerEditor v-if="editor && context" type="COMPANY" :existing="editor.existing"
      :preferred-department="editor.department" :context="context" @close="editor = undefined" @saved="saved" />
    <CustomerMaintenanceDialog v-if="showMaintenance" @close="showMaintenance = false" @changed="refresh" />
    <CustomerNatureDialog v-if="showUnitNatures" @close="showUnitNatures = false" @changed="refresh" />
    <CustomerImportDialog v-if="importingType && context" :type="importingType"
      :departments="context.customerScopes[importingType]?.importable ?? []" :preferred-department="department"
      @close="importingType = undefined" @imported="loadList" />
  </template>
  </AdminPage>
</template>

<style scoped>
.crm-customer-name { display: inline-flex; align-items: center; gap: 7px; max-width: 100%; font-weight: 500; }
.crm-customer-name .el-icon { color: var(--el-color-primary); }
.crm-customer-name span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.crm-muted { color: var(--el-text-color-secondary); }
.crm-rating-label { display: inline-flex; align-items: center; gap: var(--space-1); }
.crm-rating-label .el-icon { color: var(--el-color-warning-dark-2); }
.crm-pagination { align-items: center; justify-content: space-between; font-size: 13px; color: var(--el-text-color-secondary); }
.crm-detail { display: grid; grid-template-columns: minmax(0,1fr); gap: 18px; min-width: 0; }
.crm-detail > section { min-width: 0; }
.crm-detail-heading { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 9px; }
.crm-detail-heading h2 { margin: 0 0 7px; font-size: 18px; overflow-wrap: anywhere; }
.crm-detail-heading h3 { margin: 0; font-size: 15px; }
.crm-detail-heading .el-tag + .el-tag { margin-inline-start: 6px; }
.crm-detail-heading + .el-table, .crm-linked-error { margin-top: 9px; }
.crm-detail :deep(.el-descriptions__label) { width: 93px; font-weight: 500; }
.crm-detail :deep(.el-descriptions__content), .crm-notes { overflow-wrap: anywhere; }
.crm-notes { white-space: pre-wrap; }
.crm-aliases { display: flex; flex-wrap: wrap; gap: 5px; }
</style>
