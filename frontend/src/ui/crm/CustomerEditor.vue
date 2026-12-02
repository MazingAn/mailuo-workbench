<script setup lang="ts">
import FormSections from '../primitives/FormSections.vue'
import { computed, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { Check, OfficeBuilding, Plus } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElDialog, ElForm, ElFormItem, ElIcon, ElInput, ElOption, ElRate, ElSelect, ElSwitch } from 'element-plus'
import type { CrmContext, CrmOption, CustomerCard, CustomerType } from '../../api/crm'
import { errorMessage } from '../../api/workstation'
import { findCustomers, readCustomer, saveCustomer } from '../../application/crm'

const section = ref('身份与归口')

const props = defineProps<{
  type: CustomerType
  context: CrmContext
  existing?: CustomerCard
  presetCompany?: CrmOption
  preferredDepartment?: string
  inline?: boolean
}>()
const emit = defineEmits<{ close: []; saved: [card: CustomerCard]; createCompany: [department: string] }>()

const editing = Boolean(props.existing)
const isPerson = props.type === 'PERSON'
const orgs = props.context.customerScopes[props.type]?.managed ?? []
const canCreateCompany = computed(() => Boolean(props.context.customerScopes.COMPANY?.managed.length))
const canReadCompany = computed(() => Boolean(props.context.customerScopes.COMPANY?.readable.length))
const preferred = orgs.find(org => org.id === props.preferredDepartment)?.id
const draft = reactive<CustomerCard>(props.existing ? { ...props.existing } : {
  id: '', name: '', organizationId: preferred ?? (orgs.length === 1 ? orgs[0].id : ''),
  categoryId: null, contactName: null, phone: null, email: null, notes: null, enabled: true, version: 0,
  type: props.type, companyId: props.presetCompany?.id ?? null, aliases: [], rating: null,
})
const aliasText = ref(draft.aliases.join('\n'))
const stars = ref(draft.rating?.stars ?? 0)
const ratingReason = ref(draft.rating?.reason ?? '')
const recordKey = editing ? draft.id : crypto.randomUUID()
const busy = ref(false)
const error = ref('')
const companyError = ref('')
const companies = shallowRef<CrmOption[]>([])
const selectedCompany = shallowRef<CrmOption | undefined>(props.presetCompany)
const companyLoading = ref(false)
const moreCompanies = ref(false)
let companyRequest = 0
let companyQuery = ''
let companyOffset = 0

const title = computed(() => (editing ? '编辑' : '新增') + (isPerson ? '自然人客户' : '单位客户'))
const shell = computed(() => props.inline ? { 'aria-label': title.value } : {
  modelValue: true, title: title.value, width: 'min(640px, 94vw)', class: 'admin-theme admin-dialog',
  modalClass: 'admin-dialog-overlay', appendToBody: true, showClose: !busy.value,
  closeOnClickModal: !busy.value, closeOnPressEscape: !busy.value,
})
const snapshot = computed(() => JSON.stringify({ draft, aliases: aliasText.value, stars: stars.value, reason: ratingReason.value }))
const baseline = ref(snapshot.value)
const hasChanges = computed(() => snapshot.value !== baseline.value)
defineExpose({ hasChanges, busy })
const canSave = computed(() => Boolean(draft.name.trim() && draft.organizationId
  && (isPerson || !stars.value || ratingReason.value.trim())))
const unitNatures = computed(() => props.context.unitNatures.filter(item => item.enabled))
const currentNatureLabel = computed(() => {
  const id = props.existing?.categoryId
  const item = props.context.unitNatures.find(nature => nature.id === id)
  if (item) return item.name + '（已停用）'
  const legacy = props.context.classifications.find(category => category.id === id)
  return legacy ? legacy.name + '（原分类）' : '原有分类'
})
const selectedOption = computed(() => {
  if (!draft.companyId) return undefined
  return companies.value.find(company => company.id === draft.companyId)
    ?? (selectedCompany.value?.id === draft.companyId ? selectedCompany.value : undefined)
    ?? { id: draft.companyId, name: '现有归口企业' }
})
const companyOptions = computed(() => {
  const selected = selectedOption.value
  return selected && !companies.value.some(company => company.id === selected.id)
    ? [selected, ...companies.value] : companies.value
})

async function searchCompanies(query: string, append = false) {
  const request = ++companyRequest
  companyQuery = query.trim().slice(0, 200)
  const offset = append ? companyOffset : 0
  companyLoading.value = true
  companyError.value = ''
  try {
    const result = await findCustomers({ type: 'COMPANY', q: companyQuery, offset, limit: 25, enabledOnly: true })
    if (request !== companyRequest) return
    const matches = result.items.map(({ id, name }) => ({ id, name }))
    companies.value = append ? [...companies.value, ...matches] : matches
    companyOffset = offset + matches.length
    moreCompanies.value = result.hasMore
  } catch (failure) {
    if (request === companyRequest) companyError.value = errorMessage(failure)
  } finally {
    if (request === companyRequest) companyLoading.value = false
  }
}

function selectCompany(id: string | null | undefined) {
  selectedCompany.value = companyOptions.value.find(company => company.id === id)
  draft.companyId = id || null
}

watch(() => props.presetCompany, company => {
  if (company) {
    selectedCompany.value = company
    draft.companyId = company.id
  }
})

async function loadCurrentCompany() {
  const id = draft.companyId
  if (!id || selectedCompany.value?.id === id) return
  try {
    const company = await readCustomer(id)
    if (draft.companyId === id) selectedCompany.value = { id, name: company.name }
  } catch { /* The person record can be edited without access to the linked company record. */ }
}

onMounted(() => {
  if (isPerson && canReadCompany.value) {
    void loadCurrentCompany()
    void searchCompanies('')
  }
})

async function submit() {
  if (busy.value || !canSave.value) return
  busy.value = true
  error.value = ''
  try {
    const aliases = isPerson ? [] : aliasText.value.split(/\r?\n/).map(value => value.trim()).filter(Boolean)
    const rating = isPerson || !stars.value && !draft.rating ? null
      : { stars: stars.value || null, reason: stars.value ? ratingReason.value.trim() : null }
    const saved = await saveCustomer({ ...draft, aliases, rating, id: draft.id.trim() || recordKey })
    baseline.value = snapshot.value
    emit('saved', saved)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <component :is="inline ? 'section' : ElDialog" v-bind="shell"
    @update:model-value="!$event && emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm label-position="top" class="admin-form" :disabled="busy" @submit.prevent="submit">
      <FormSections v-model="section" label="客户档案栏目" :sections="['身份与归口', '联系方式', '档案补充']" />
      <template v-if="section === '身份与归口'">
      <div class="admin-form-grid">
        <ElFormItem :label="isPerson ? '姓名' : '单位名称'" required>
          <ElInput v-model="draft.name" :maxlength="200" :placeholder="isPerson ? '输入客户姓名' : '输入单位全称'" />
        </ElFormItem>
        <ElFormItem label="负责部门" required>
          <ElSelect v-model="draft.organizationId" filterable popper-class="admin-theme admin-select-menu" placeholder="选择负责部门">
            <ElOption v-for="org in orgs" :key="org.id" :label="org.name" :value="org.id" />
          </ElSelect>
        </ElFormItem>
      </div>
      <ElFormItem v-if="isPerson" label="归口单位">
        <div class="crm-company-field">
          <ElSelect :model-value="draft.companyId" @update:model-value="selectCompany" filterable remote clearable :disabled="!canReadCompany"
            :remote-method="searchCompanies" :loading="companyLoading" popper-class="admin-theme admin-select-menu"
            placeholder="可留空，按单位名称搜索">
            <ElOption v-for="company in companyOptions" :key="company.id" :label="company.name" :value="company.id" />
            <template #footer>
              <ElButton v-if="moreCompanies" text :loading="companyLoading" @click.stop="searchCompanies(companyQuery, true)">加载更多</ElButton>
            </template>
          </ElSelect>
          <ElButton v-if="canCreateCompany" plain class="admin-action" :icon="Plus"
            @click="emit('createCompany', draft.organizationId)">新建单位</ElButton>
        </div>
        <ElAlert v-if="companyError" type="warning" :title="companyError" :closable="false" show-icon />
      </ElFormItem>
      <ElFormItem v-else-if="existing?.contactName" label="原登记联系人">
        <ElInput v-model="draft.contactName" :maxlength="200" />
      </ElFormItem>
      </template>
      <ElFormItem v-if="!isPerson && section === '档案补充'" label="别称与内部代号">
        <ElInput v-model="aliasText" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" :maxlength="6029"
          placeholder="每行一个别称、曾用名或内部代号，最多 30 个" />
      </ElFormItem>
      <div v-if="section === '联系方式'" class="admin-form-grid">
        <ElFormItem label="电话"><ElInput v-model="draft.phone" :maxlength="64" inputmode="tel" /></ElFormItem>
        <ElFormItem label="邮箱"><ElInput v-model="draft.email" :maxlength="254" inputmode="email" /></ElFormItem>
        </div>
      <template v-if="section === '档案补充'">
      <div class="admin-form-grid">
        <ElFormItem label="客户编号">
          <ElInput v-if="editing" :model-value="draft.customerNumber || '—'" readonly />
          <ElInput v-else v-model="draft.id" :maxlength="128" placeholder="留空由系统分配" />
        </ElFormItem>
        <ElFormItem v-if="!isPerson" label="单位性质">
          <ElSelect v-model="draft.categoryId" filterable clearable placeholder="选择单位性质" popper-class="admin-theme admin-select-menu"
            :value-on-clear="null">
            <ElOption v-if="existing?.categoryId && !unitNatures.some(nature => nature.id === existing?.categoryId)"
              disabled :label="currentNatureLabel" :value="existing.categoryId" />
            <ElOption v-for="nature in unitNatures" :key="nature.id" :label="nature.name" :value="nature.id" />
          </ElSelect>
        </ElFormItem>
      </div>
      <ElFormItem v-if="!isPerson" label="客户星级">
        <div class="crm-rating-control">
          <ElRate v-model="stars" clearable aria-label="客户星级" />
          <span>{{ stars ? stars + ' 星' : '未分级' }}</span>
        </div>
      </ElFormItem>
      <ElFormItem v-if="!isPerson && stars" label="分级理由" for="crm-rating-reason" required>
        <ElInput id="crm-rating-reason" v-model="ratingReason" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }"
          :maxlength="500" show-word-limit placeholder="填写本次分级的依据" />
      </ElFormItem>
      <ElFormItem label="备注">
        <ElInput v-model="draft.notes" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" :maxlength="2000" />
      </ElFormItem>
      </template>
      <footer class="admin-form-actions">
        <ElSwitch v-model="draft.enabled" class="admin-form-status" aria-label="启用客户" active-text="启用客户" />
        <ElButton class="admin-action" @click="emit('close')">取消</ElButton>
        <ElButton type="primary" class="admin-action" :icon="Check" native-type="submit"
          :disabled="!canSave" :loading="busy">{{ inline ? '保存档案' : '保存客户' }}</ElButton>
      </footer>
    </ElForm>
  </component>
</template>

<style scoped>
.crm-company-field { display: flex; gap: var(--space-2); width: 100%; align-items: center; }
.crm-company-field .el-select { min-width: 0; }
.crm-company-field + .el-alert { margin-top: var(--space-2); }
.crm-rating-control { display: flex; align-items: center; gap: 9px; }
.crm-rating-control span { color: var(--el-text-color-secondary); }
</style>
