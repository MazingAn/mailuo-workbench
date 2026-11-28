<script setup lang="ts">
import { confirmAction } from '../primitives/confirm-action'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { computed, nextTick, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ArrowLeft, EditPen, OfficeBuilding, RefreshRight, SetUp, User } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElMessage, ElTabPane, ElTabs, ElTag } from 'element-plus'
import type { CrmOption, CustomerCard } from '../../api/crm'
import { errorMessage } from '../../api/workstation'
import { crmContext, readCustomer, refreshCrmContext } from '../../application/crm'
import { viewer } from '../../application/session'
import CustomerAttributesPanel from './CustomerAttributesPanel.vue'
import CustomerCareerPanel from './CustomerCareerPanel.vue'
import CustomerEditor from './CustomerEditor.vue'
import CustomerRelationshipsPanel from './CustomerRelationshipsPanel.vue'
import './customer-page.css'

const props = defineProps<{ personId?: string }>()
const route = useRoute()
const router = useRouter()
const card = shallowRef<CustomerCard>()
const affiliation = shallowRef<CrmOption>()
const profileCompany = shallowRef<CrmOption>()
const newCompany = ref<{ department: string }>()
const profileEditor = ref<InstanceType<typeof CustomerEditor>>()
const attributesEditor = ref<InstanceType<typeof CustomerAttributesPanel>>()
const relationshipsEditor=ref<InstanceType<typeof CustomerRelationshipsPanel>>()
const loading = ref(true)
const error = ref('')
const editingProfile = ref(false)
const tab = ref<'profile' | 'career' | 'attributes' | 'relationships'>('profile')
const attributesOpened = ref(false)
let requestNumber = 0

const isNew = computed(() => !props.personId)
const scope = computed(() => crmContext.value?.customerScopes.PERSON)
const canEdit = computed(() => scope.value?.managed.some(item => item.id === card.value?.organizationId) ?? false)
const canReadAttributes = computed(() => scope.value?.attributesReadable.some(item => item.id === card.value?.organizationId) ?? false)
const canMaintainAttributes = computed(() => scope.value?.attributesWritable.some(item => item.id === card.value?.organizationId) ?? false)
const canReadHistory = computed(() => scope.value?.feedbackReadable.some(item => item.id === card.value?.organizationId) ?? false)
const departmentName = computed(() => crmContext.value?.readableOrganizations.find(item => item.id === card.value?.organizationId)?.name)
const preferredDepartment = computed(() => typeof route.query.department === 'string' ? route.query.department : undefined)
const originCompany = computed(() => typeof route.query.company === 'string' ? route.query.company : undefined)
const title = computed(() => isNew.value ? '新建自然人客户' : card.value?.name ?? '自然人客户')

async function load() {
  const request = ++requestNumber
  const id = props.personId
  loading.value = true
  error.value = ''
  card.value = undefined
  affiliation.value = undefined
  profileCompany.value = undefined
  attributesOpened.value = false
  tab.value = 'profile'
  try {
    const [context, person] = await Promise.all([refreshCrmContext(), id ? readCustomer(id) : undefined])
    if (request !== requestNumber) return
    if (person && person.type !== 'PERSON') throw new Error('当前资料没有自然人客户档案')
    if (!id && !context.customerScopes.PERSON?.managed.length) throw new Error('当前账号没有自然人客户建档权限')
    card.value = person
    editingProfile.value = !person || route.query.edit === '1' && canEdit.value
    if (person && (route.query.section === 'attributes' || route.query.section === 'relationships')) tab.value = route.query.section
    const companyId = person ? person.companyId : originCompany.value
    if (companyId) {
      const companyRequest = readCustomer(companyId).then(company => {
        if (request !== requestNumber || company.type !== 'COMPANY') return
        affiliation.value = { id: company.id, name: company.name }
        if (!person) profileCompany.value = affiliation.value
      }).catch(() => undefined)
      if (!person) await companyRequest
    }
  } catch (failure) {
    if (request === requestNumber) error.value = errorMessage(failure)
  } finally {
    if (request === requestNumber) loading.value = false
  }
}

watch(() => props.personId, () => void load(), { immediate: true })
watch(tab, value => { if (value === 'attributes') attributesOpened.value = true })

function returnToList(companyId = originCompany.value) {
  return router.push({ name: 'crm-customers', query: companyId ? { company: companyId } : {} })
}

async function confirmDiscard() {
  try {
    await confirmAction('离开后，本次修改将丢失。', '放弃未保存的修改？', {
      confirmButtonText: '放弃修改', cancelButtonText: '继续编辑', type: 'warning',
      customClass: 'admin-theme admin-confirm',
    })
    return true
  } catch { return false }
}

function canLeave() {
  if (profileEditor.value?.busy || attributesEditor.value?.busy||relationshipsEditor.value?.busy) return false
  if (!viewer.value || !profileEditor.value?.hasChanges && !attributesEditor.value?.hasChanges&&!relationshipsEditor.value?.hasChanges) return true
  return confirmDiscard()
}
onBeforeRouteLeave(canLeave)
onBeforeRouteUpdate((to, from) => to.params.personId === from.params.personId || canLeave())

async function closeProfile() {
  if (isNew.value) { await returnToList(); return }
  if (profileEditor.value?.hasChanges && !await confirmDiscard()) return
  editingProfile.value = false
  profileCompany.value = undefined
}

async function saved(person: CustomerCard) {
  if (isNew.value) {
    ElMessage.success('客户已建档')
    await router.replace({ name: 'crm-person', params: { personId: person.id }, query: { company: originCompany.value } })
  } else {
    card.value = person
    editingProfile.value = false
    if (profileCompany.value?.id === person.companyId) affiliation.value = profileCompany.value
    else if (affiliation.value?.id !== person.companyId) {
      affiliation.value = undefined
      if (person.companyId) void readCustomer(person.companyId).then(company => {
        if (card.value?.companyId === company.id) affiliation.value = { id: company.id, name: company.name }
      }).catch(() => undefined)
    }
    profileCompany.value = undefined
    ElMessage.success('客户档案已保存')
  }
}

async function beforeSectionChange(next: string | number, current: string | number) {
  if (next === current) return true
  const activeEditor = current === 'profile' ? profileEditor.value : current === 'attributes' ? attributesEditor.value : current==='relationships'?relationshipsEditor.value:undefined
  if (activeEditor?.busy) return false
  if (activeEditor?.hasChanges) {
    if (!await confirmDiscard()) return false
    if (current === 'profile') {
      editingProfile.value = false
      profileCompany.value = undefined
    } else if(current==='attributes')attributesEditor.value?.cancel()
    else relationshipsEditor.value?.cancel()
  }
  return true
}

async function openAttributes() {
  if (!await beforeSectionChange('attributes', tab.value)) return
  tab.value = 'attributes'
  attributesOpened.value = true
  await nextTick()
  attributesEditor.value?.startEditing()
}

function companyCreated(company: CustomerCard) {
  newCompany.value = undefined
  profileCompany.value = { id: company.id, name: company.name }
  ElMessage.success('单位已建档')
}
</script>

<template>
  <section class="crm-page crm-person-page admin-theme" aria-labelledby="person-title">
    <AdminPageToolbar title-id="person-title" :title="title" :icon="User">
      <template v-if="card" #title-meta>
        <div class="crm-person-meta">
          <ElTag size="small" effect="plain" :type="card.enabled ? 'success' : 'info'">{{ card.enabled ? '启用' : '停用' }}</ElTag>
          <span v-if="departmentName">{{ departmentName }}</span>
        </div>
      </template>
      <template #actions>
        <ElButton class="admin-action" :icon="ArrowLeft" plain @click="returnToList()">返回客户管理</ElButton>
        <ElButton v-if="card && canMaintainAttributes && tab !== 'attributes'" class="admin-action" :icon="SetUp" type="primary" @click="openAttributes">
          维护客户属性
        </ElButton>
      </template>
    </AdminPageToolbar>

    <div v-if="error">
      <ElAlert class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
      <ElButton class="admin-action" plain :icon="RefreshRight" @click="load">重新读取</ElButton>
    </div>
    <p v-else-if="loading" class="admin-load-error" role="status">正在读取客户资料…</p>
    <div v-else-if="isNew && crmContext">
      <CustomerEditor ref="profileEditor" inline type="PERSON" :context="crmContext" :preferred-department="preferredDepartment"
        :preset-company="profileCompany" @close="closeProfile" @saved="saved" @create-company="newCompany = { department: $event }" />
    </div>

    <ElTabs v-else-if="card" v-model="tab" class="crm-tabs" aria-label="客户资料" :before-leave="beforeSectionChange">
      <ElTabPane name="profile" label="客户档案">
          <div v-if="!editingProfile" class="admin-section-toolbar">
            <h2 class="admin-section-heading">基本资料</h2>
            <div v-if="canEdit" class="admin-toolbar-actions">
              <ElButton class="admin-action" :icon="EditPen" plain @click="editingProfile = true">编辑档案</ElButton>
            </div>
          </div>
          <CustomerEditor v-if="editingProfile && crmContext" ref="profileEditor" :key="card.id"
            inline type="PERSON" :context="crmContext" :existing="card"
            :preset-company="profileCompany" @close="closeProfile" @saved="saved"
            @create-company="newCompany = { department: $event }" />
          <dl v-else class="crm-profile-facts">
            <div><dt>客户编号</dt><dd>{{ card.customerNumber || '—' }}</dd></div>
            <div><dt>负责部门</dt><dd>{{ departmentName || card.organizationId }}</dd></div>
            <div class="crm-fact-wide"><dt>归口单位</dt><dd>
              <ElButton v-if="affiliation" type="primary" link :icon="OfficeBuilding" @click="returnToList(affiliation.id)">{{ affiliation.name }}</ElButton>
              <span v-else>{{ card.companyId ? '已关联' : '未关联' }}</span>
            </dd></div>
            <div><dt>联系电话</dt><dd>{{ card.phone || '—' }}</dd></div>
            <div><dt>邮箱</dt><dd>{{ card.email || '—' }}</dd></div>
            <div class="crm-fact-wide"><dt>备注</dt><dd class="admin-text-wrap">{{ card.notes || '—' }}</dd></div>
          </dl>
      </ElTabPane>
      <ElTabPane name="career" label="任职经历" lazy>
          <CustomerCareerPanel :key="card.id" :person-id="card.id" :affiliation-name="affiliation?.name" :can-maintain="canEdit" />
      </ElTabPane>
      <ElTabPane name="relationships" label="关系与访谈" lazy>
        <CustomerRelationshipsPanel ref="relationshipsEditor" :key="card.id" :customer-id="card.id" :can-maintain="canEdit" />
      </ElTabPane>
      <ElTabPane name="attributes" label="客户属性">
        <CustomerAttributesPanel v-if="attributesOpened"
          ref="attributesEditor" :key="card.id + ':' + card.organizationId" :person-id="card.id"
          :can-read="canReadAttributes" :can-maintain="canMaintainAttributes" :can-read-history="canReadHistory" />
      </ElTabPane>
    </ElTabs>

    <CustomerEditor v-if="newCompany && crmContext" type="COMPANY" :context="crmContext" :preferred-department="newCompany.department"
      @close="newCompany = undefined" @saved="companyCreated" />
  </section>
</template>

