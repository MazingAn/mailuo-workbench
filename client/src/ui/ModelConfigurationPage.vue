<script setup lang="ts">
import AdminPage from './primitives/AdminPage.vue'
import AdminDialog from './primitives/AdminDialog.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Cpu, EditPen, Plus, RefreshRight, User } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElInputNumber, ElMessage, ElOption, ElSelect, ElSwitch, ElTable, ElTableColumn, ElTag } from 'element-plus'
import type { Employee } from '../api/contracts'
import type { ModelAllowance, ModelOption, ModelProvider, ModelSelection, ModelSubscription } from '../api/models'
import { errorMessage } from '../api/workstation'
import { discoverProviderModels, loadModelSettings, loadModelAllowances, loadModelEmployees, saveModel, saveModelAllowance, setDefaultModel } from '../application/models'

const models = ref<ModelSubscription[]>([])
const providers = ref<ModelProvider[]>([])
const people = ref<Employee[]>([])
const defaultId = ref<string | null>(null)
const editor = ref<ModelSelection>()
const currentRoute = computed(() => models.value.find(route => route.providerId === editor.value?.providerId))
const needsKey = computed(() => currentRoute.value?.needsKey ?? true)
const availableProviders = computed(() => providers.value.filter(provider =>
  !models.value.some(route => route.providerId === provider.id)))
const providerOptions = computed(() => editor.value?.version ? providers.value : availableProviders.value)
const modelOptions = ref<ModelOption[]>([])
const canQuery = computed(() => !!editor.value?.providerId && (!needsKey.value || !!editor.value.apiKey?.trim()))
const querying = ref(false)
const queryError = ref('')
const queried = ref(false)
const canSave = computed(() => !querying.value && modelOptions.value.some(model => model.id === editor.value?.modelId))
let queryTimer: ReturnType<typeof setTimeout> | undefined
let queryRevision = 0
const grant = ref<ModelAllowance>()
const grantModel = computed(() => models.value.find(model => model.id === grant.value?.routeId))
const busy = ref(false)
const error = ref('')
const formError = ref('')

async function load() {
  const result = await loadModelSettings()
  models.value = result.routes
  providers.value = result.providers
  defaultId.value = result.defaultRouteId
}
async function refresh() {
  busy.value = true
  error.value = ''
  try { await load() } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(() => { void refresh() })

function edit(routeId?: string) {
  formError.value = ''
  const route = models.value.find(item => item.id === routeId)
  if (routeId && !route?.providerId) return
  if (route?.providerId) {
    editor.value = { providerId: route.providerId, modelId: '', apiKey: null, enabled: route.enabled, version: route.version }
  } else {
    editor.value = { providerId: '', modelId: '', apiKey: null, enabled: true, version: 0 }
  }
}

function resetQuery() {
  clearTimeout(queryTimer)
  queryRevision++
  querying.value = false
  queried.value = false
  queryError.value = ''
  modelOptions.value = []
}
onBeforeUnmount(resetQuery)

watch(() => [editor.value, editor.value?.providerId, editor.value?.apiKey?.trim()], () => {
  resetQuery()
  if (!editor.value) return
  editor.value.modelId = ''
  formError.value = ''
  if (canQuery.value) queryTimer = setTimeout(() => { void queryModels() }, editor.value.apiKey?.trim() ? 650 : 0)
}, { flush: 'sync' })

function closeEditor() {
  editor.value = undefined
}

function selectProvider(providerId: string) {
  if (editor.value) editor.value = { ...editor.value, providerId, apiKey: null }
}

async function queryModels() {
  const current = editor.value
  if (!current || !canQuery.value || querying.value || busy.value) return
  const previousModel = current.modelId || currentRoute.value?.modelId
  resetQuery()
  current.modelId = ''
  const revision = queryRevision
  querying.value = true
  try {
    const options = await discoverProviderModels(current.providerId, current.apiKey?.trim() || null)
    if (revision !== queryRevision) return
    modelOptions.value = options
    queried.value = true
    current.modelId = options.find(model => model.id === previousModel)?.id ?? ''
  } catch (failure) {
    if (revision === queryRevision) queryError.value = errorMessage(failure)
  } finally {
    if (revision === queryRevision) querying.value = false
  }
}

async function save() {
  if (!editor.value || busy.value || !canSave.value) return
  const input = { ...editor.value, apiKey: editor.value.apiKey?.trim() || null }
  if (!input.providerId || !input.modelId || needsKey.value && !input.apiKey) {
    formError.value = '请选择供应商和模型，并填写 接口密钥。'
    return
  }
  busy.value = true
  formError.value = ''
  try {
    await saveModel(input)
    closeEditor()
    await load()
    ElMessage.success('已保存模型订阅')
  } catch (failure) { formError.value = errorMessage(failure) }
  finally { busy.value = false }
}

async function toggleModel(routeId: string) {
  const route = models.value.find(item => item.id === routeId)
  if (!route?.providerId || !route.available || busy.value) return
  busy.value = true
  error.value = ''
  try {
    await saveModel({ providerId: route.providerId, modelId: route.modelId, version: route.version,
      apiKey: null, enabled: !route.enabled })
    await load()
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}

async function chooseDefault(routeId: string) {
  busy.value = true
  error.value = ''
  try {
    await setDefaultModel(routeId)
    await load()
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}

function authorize(routeId: string) {
  formError.value = ''
  grant.value = { personId: '', routeId, dailyLimit: 200000, enabled: true }
  if (!people.value.length) void loadModelEmployees().then(data => {
    people.value = data
  }).catch(() => {})
}

async function readAllowance(personId: string) {
  const current = grant.value
  if (!personId.trim() || !current) return
  formError.value = ''
  try {
    const rows = await loadModelAllowances(personId.trim())
    if (grant.value !== current || current.personId !== personId) return
    const existing = rows.find(row => row.routeId === current.routeId)
    current.dailyLimit = existing?.dailyLimit ?? 200000
    current.enabled = existing?.enabled ?? true
  } catch (failure) { formError.value = errorMessage(failure) }
}

async function saveAllowance() {
  if (!grant.value || !grant.value.personId.trim() || busy.value) return
  busy.value = true
  formError.value = ''
  try {
    await saveModelAllowance({ ...grant.value, personId: grant.value.personId.trim() })
    grant.value = undefined
    ElMessage.success('已保存员工模型授权')
  } catch (failure) { formError.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <AdminPage aria-labelledby="model-title">
      <AdminPageToolbar title-id="model-title" title="大模型配置" :icon="Cpu">
        <template #actions>
          <ElButton class="admin-action" @click="$router.push({ name: 'company-model-usage' })">公司模型用量</ElButton>
          <ElButton class="admin-action" @click="$router.push({ name: 'meeting-budget-settings' })">会议额度</ElButton>
          <ElButton class="admin-action" @click="$router.push({ name: 'speech-configuration' })">语音配置</ElButton>
          <ElButton class="admin-action" :icon="RefreshRight" :disabled="busy" @click="refresh">刷新</ElButton>
          <ElButton class="admin-action" type="primary" :icon="Plus" :disabled="busy || !availableProviders.length" @click="edit()">添加模型</ElButton>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="error" class="admin-load-error" type="error" show-icon :title="error" :closable="false" />
      <div class="table-frame admin-table-frame">
        <ElTable height="100%" :data="models" row-key="id" class="admin-table" empty-text="尚未配置公司模型">
          <ElTableColumn label="模型与供应商" min-width="116">
            <template #default="{ row }">
              <div class="model-identity"><strong>{{ row.modelName }}</strong><small>{{ row.name }}</small></div>
            </template>
          </ElTableColumn>
          <ElTableColumn label="状态" width="98">
            <template #default="{ row }">
              <ElTag v-if="!row.available" size="small" type="warning">{{ row.needsKey ? '待更新密钥' : '待更新配置' }}</ElTag>
              <ElTag v-else-if="row.id === defaultId" size="small">全局默认</ElTag>
              <ElTag v-else size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '已启用' : '已停用' }}</ElTag>
            </template>
          </ElTableColumn>
          <ElTableColumn label="操作" min-width="140" align="right">
            <template #default="{ row }">
              <div class="model-actions">
                <ElButton :icon="User" text size="small" :disabled="busy" @click="authorize(row.id)">员工授权</ElButton>
                <ElButton v-if="row.providerId" :icon="EditPen" text size="small" :disabled="busy" @click="edit(row.id)">修改</ElButton>
                <ElButton v-if="row.providerId && row.available" text size="small" :disabled="busy" @click="toggleModel(row.id)">
                  {{ row.enabled ? '停用' : '启用' }}
                </ElButton>
                <ElButton text size="small" :disabled="busy || !row.enabled || !row.available || row.id === defaultId" @click="chooseDefault(row.id)">设为默认</ElButton>
              </div>
            </template>
          </ElTableColumn>
        </ElTable>
      </div>
    <template #overlays>

    <AdminDialog v-if="editor" :model-value="true" :title="editor.version ? '修改模型订阅' : '添加模型'" width="min(480px, 95vw)"
      append-to-body align-center class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" @update:model-value="!$event && closeEditor()">
      <ElForm class="admin-form" label-position="top" :disabled="busy" @submit.prevent="save">
        <ElFormItem label="供应商" required>
          <ElSelect :model-value="editor.providerId" :disabled="!!editor.version" placeholder="选择供应商"
            popper-class="admin-theme admin-select-menu" @update:model-value="selectProvider">
            <ElOption v-for="provider in providerOptions" :key="provider.id" :label="provider.name" :value="provider.id" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="接口密钥" :required="needsKey">
          <ElInput v-model="editor.apiKey" type="password" show-password autocomplete="off"
            :disabled="!editor.providerId" :maxlength="2048" :placeholder="needsKey ? '粘贴供应商的 接口密钥' : '留空时沿用已保存的密钥'">
            <template #append>
              <ElButton :icon="RefreshRight" :loading="querying" :disabled="!canQuery" @click="queryModels">查询模型</ElButton>
            </template>
          </ElInput>
        </ElFormItem>
        <ElAlert v-if="queryError" type="error" :title="queryError" show-icon :closable="false" />
        <ElFormItem label="模型" required>
          <ElSelect v-model="editor.modelId" filterable :disabled="!modelOptions.length"
            :placeholder="querying ? '正在查询供应商…' : modelOptions.length ? '搜索或选择模型' : '查询后选择模型'"
            popper-class="admin-theme admin-select-menu">
            <ElOption v-for="model in modelOptions" :key="model.id" :value="model.id"
              :label="model.name === model.id ? model.id : model.name + ' · ' + model.id" />
          </ElSelect>
          <div v-if="queried && !modelOptions.length" class="model-query-note">供应商没有返回适用于文字对话的模型。</div>
          <div v-else-if="queried" class="model-query-note">供应商返回 {{ modelOptions.length }} 个模型。能否调用以该账号的权限和额度为准。</div>
          <div v-if="currentRoute && !editor.modelId" class="model-query-note">当前模型 {{ currentRoute.modelName }}</div>
        </ElFormItem>
        <ElAlert v-if="formError" type="error" :title="formError" show-icon :closable="false" />
        <div class="admin-form-actions"><ElButton type="primary" native-type="submit" :loading="busy" :disabled="!canSave">保存模型</ElButton></div>
      </ElForm>
    </AdminDialog>
    <AdminDialog v-if="grant" :model-value="true" title="员工模型授权" width="min(460px, 95vw)" append-to-body align-center
      class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" @update:model-value="!$event && (grant = undefined)">
      <ElForm class="admin-form" label-position="top" :disabled="busy" @submit.prevent="saveAllowance">
        <p v-if="grantModel" class="model-grant-target"><strong>{{ grantModel.modelName }}</strong> · {{ grantModel.name }}</p>
        <ElFormItem label="员工" required>
          <ElSelect v-if="people.length" v-model="grant.personId" filterable placeholder="搜索员工姓名" popper-class="admin-theme admin-select-menu"
            @change="readAllowance">
            <ElOption v-for="person in people" :key="person.id" :label="person.displayName" :value="person.id" />
          </ElSelect>
          <ElInput v-else v-model="grant.personId" placeholder="输入员工编号" @change="readAllowance" />
        </ElFormItem>
        <ElFormItem label="每日令牌额度"><ElInputNumber v-model="grant.dailyLimit" :min="1" :max="1000000000" /></ElFormItem>
        <ElFormItem label="允许使用此模型"><ElSwitch v-model="grant.enabled" /></ElFormItem>
        <ElAlert v-if="formError" type="error" :title="formError" show-icon :closable="false" />
        <div class="admin-form-actions"><ElButton type="primary" native-type="submit" :disabled="!grant.personId" :loading="busy">保存授权</ElButton></div>
      </ElForm>
    </AdminDialog>
  </template>
  </AdminPage>
</template>

<style scoped>
.model-identity { display: grid; gap: 2px; line-height: 1.45; white-space: normal; overflow-wrap: anywhere; }
.model-identity strong { color: var(--text); font-weight: 550; }
.model-identity small, .model-grant-target { color: var(--muted); font-size: 12px; }
.model-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 2px 4px; }
.model-actions :deep(.el-button + .el-button) { margin-left: 0; }
.model-grant-target { margin: 0; overflow-wrap: anywhere; }
.model-grant-target strong { color: var(--text); }
.model-query-note {
  width: 100%;
  margin-top: 6px;
  color: var(--el-text-color-secondary);
  font-size: var(--el-font-size-small);
  line-height: 1.5;
}
</style>


