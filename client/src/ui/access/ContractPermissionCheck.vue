<script setup lang="ts">
import { computed, onActivated, onDeactivated, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { RefreshRight, Search } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElOption, ElSelect, ElSelectV2, ElTag } from 'element-plus'
import type { ContractCheck, ContractVerification, ContractVerificationOptions } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { checkContractAccess, loadContractVerificationOptions } from '../../application/access'

defineProps<{ employees: { value: string; label: string }[]; directoryLoading: boolean }>()
const draft = reactive<ContractCheck>({ personId: '', operation: '', contractId: '' })
const options = shallowRef<ContractVerificationOptions>()
const result = shallowRef<ContractVerification>()
const loading = ref(false)
const checking = ref(false)
const optionsError = ref('')
const checkError = ref('')
let checkNumber = 0
const offset = ref(0)
const more = ref(false)
const contracts = computed(() => options.value?.contracts.map(contract => ({ value: contract.id,
  label: `${contract.number} · ${contract.title}` })) ?? [])
const canCheck = computed(() => !!options.value && Boolean(draft.personId?.trim() && draft.operation && draft.contractId?.trim()))
const activePart = computed(() => options.value?.operations.find(operation => operation.id === draft.operation)?.partId)
const labels: Record<string, string> = { FINANCE: '财务', TECHNICAL: '技术' }
const statuses = { ALLOWED: { label: '允许', type: 'success' }, DENIED: { label: '拒绝', type: 'error' },
  UNAVAILABLE: { label: '暂无法验证', type: 'warning' } } as const

function clearCheck() {
  ++checkNumber
  result.value = undefined
  checkError.value = ''
  checking.value = false
}

watch(draft, clearCheck)
onActivated(clearCheck)
onDeactivated(clearCheck)

async function load(reset: boolean) {
  if (loading.value) return
  loading.value = true
  optionsError.value = ''
  try {
    const start = reset ? 0 : offset.value
    const loaded = await loadContractVerificationOptions(start)
    const combined = new Map((reset ? [] : options.value?.contracts ?? []).map(contract => [contract.id, contract]))
    for (const contract of loaded.contracts) combined.set(contract.id, contract)
    options.value = { ...loaded, contracts: [...combined.values()] }
    offset.value = start + loaded.contracts.length
    more.value = loaded.contracts.length === 50
  } catch (error) { optionsError.value = errorMessage(error) }
  finally { loading.value = false }
}

async function submit() {
  if (checking.value || !canCheck.value) return
  const request = ++checkNumber
  checking.value = true
  result.value = undefined
  checkError.value = ''
  try {
    const checked = await checkContractAccess({ ...draft, personId: draft.personId.trim(), contractId: draft.contractId.trim() })
    if (request === checkNumber) result.value = checked
  } catch (error) { if (request === checkNumber) checkError.value = errorMessage(error) }
  finally { if (request === checkNumber) checking.value = false }
}

onMounted(() => load(true))
</script>

<template>
  <div class="contract-verification">
    <ElAlert v-if="optionsError" class="admin-form-error" type="error" :title="optionsError" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="checking" @submit.prevent="submit">
      <div class="contract-check-fields">
        <ElFormItem label="员工" for="contract-check-person" required>
          <ElSelectV2 id="contract-check-person" v-model="draft.personId" :options="employees" :loading="directoryLoading"
            popper-class="admin-theme admin-select-menu" filterable clearable allow-create default-first-option placeholder="搜索姓名或输入员工编号" />
        </ElFormItem>
        <ElFormItem label="操作" for="contract-check-action" required>
          <ElSelect id="contract-check-action" v-model="draft.operation" popper-class="admin-theme admin-select-menu" placeholder="选择操作">
            <ElOption v-for="operation in options?.operations ?? []" :key="operation.id" :value="operation.id" :label="operation.name" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="合同" for="contract-check-record" required>
          <ElSelectV2 id="contract-check-record" v-model="draft.contractId" :options="contracts" :loading="loading"
            popper-class="admin-theme admin-select-menu" filterable clearable allow-create default-first-option placeholder="搜索合同或输入合同 ID" />
        </ElFormItem>
      </div>
      <div class="admin-form-actions">
        <ElButton v-if="more" class="admin-action" plain :disabled="loading" @click="load(false)">加载更多合同</ElButton>
        <ElButton class="admin-action" plain :icon="RefreshRight" :loading="loading" @click="load(true)">刷新合同</ElButton>
        <ElButton class="admin-action" type="primary" :icon="Search" native-type="submit" :loading="checking" :disabled="!canCheck">验证权限</ElButton>
      </div>
    </ElForm>
    <ElAlert v-if="checkError" type="error" :title="checkError" :closable="false" show-icon />
    <ElAlert v-if="result" :type="statuses[result.status].type" :title="statuses[result.status].label" :description="result.reason" :closable="false" show-icon />

    <section v-if="options" aria-labelledby="contract-parts-title">
      <h2 id="contract-parts-title">合同内容分类</h2>
      <dl class="contract-access-parts">
        <div v-for="part in options.parts" :key="part.id" :class="{ 'contract-part-active': part.id === activePart }">
          <dt>{{ part.name }}</dt>
          <dd>{{ part.fields.join('、') }}</dd>
          <dd v-if="part.labels.length" class="contract-part-labels">
            <ElTag v-for="label in part.labels" :key="label" size="small" effect="plain">{{ labels[label] ?? label }}</ElTag>
          </dd>
        </div>
      </dl>
    </section>
  </div>
</template>

<style scoped>
.contract-verification { flex: 1; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 14px; padding: 18px; background: #fff; }
.contract-check-fields { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-3); }
.contract-verification h2 { margin: 0 0 10px; color: var(--el-text-color-primary); font-size: 15px; }
.contract-access-parts { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; margin: 0; }
.contract-access-parts > div { min-width: 0; padding: 10px var(--space-3); border: 1px solid var(--el-border-color-light); border-radius: var(--el-border-radius-base); }
.contract-access-parts > .contract-part-active { border-color: var(--el-color-primary-light-5); background: var(--el-color-primary-light-9); }
.contract-access-parts dt { font-weight: 600; }
.contract-access-parts dd { margin: 5px 0 0; color: var(--el-text-color-regular); }
.contract-part-labels { display: flex; flex-wrap: wrap; gap: var(--space-1); }
@media (max-width: 900px) { .contract-check-fields { grid-template-columns: minmax(0, 1fr); } }
</style>
