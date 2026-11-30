<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { Check, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElCheckbox, ElCheckboxGroup, ElForm, ElFormItem, ElMessage, ElRadioButton, ElRadioGroup, ElSelectV2 } from 'element-plus'
import type { ContentLabelAssignment, ContentLabelSubject } from '../../api/contracts'
import { errorMessage, WorkstationError } from '../../api/workstation'
import { contractLabels, readContractLabels, saveContractLabels } from '../../application/contract-labels'
import type { ContractLabelCode } from '../../application/contract-labels'

const props = defineProps<{ employees: { value: string; label: string }[]; departments: { value: string; label: string }[]; directoryLoading: boolean }>()
const emit = defineEmits<{ verify: [] }>()
const subjectType = ref<ContentLabelSubject['subjectType']>('PERSON')
const selection = ref('')
const subjectId = computed(() => selection.value?.trim() ?? '')
const subjectOptions = computed(() => subjectType.value === 'PERSON' ? props.employees : props.departments)
const assignment = shallowRef<ContentLabelAssignment>()
const draft = ref<ContractLabelCode[]>([])
const loading = ref(false)
const saving = ref(false)
const needsReload = ref(false)
const error = ref('')
let requestNumber = 0
const labels: { code: ContractLabelCode; name: string; description: string }[] = [
  { code: 'FINANCE', name: '财务', description: '合同的价款、币种和价款出处。' },
  { code: 'TECHNICAL', name: '技术', description: '合同的技术摘录和技术出处。' },
]
const dirty = computed(() => {
  if (!assignment.value) return false
  const saved = contractLabels(assignment.value)
  return labels.some(({ code }) => saved.includes(code) !== draft.value.includes(code))
})

function changeSubjectType(type: ContentLabelSubject['subjectType']) {
  if (subjectType.value === type) return
  selection.value = ''
  subjectType.value = type
}

async function load() {
  const request = ++requestNumber
  assignment.value = undefined
  draft.value = []
  error.value = ''
  needsReload.value = false
  loading.value = !!subjectId.value
  if (!subjectId.value) return
  const target = { subjectType: subjectType.value, subjectId: subjectId.value }
  try {
    const loaded = await readContractLabels(target)
    if (request === requestNumber) {
      assignment.value = loaded
      draft.value = contractLabels(loaded)
    }
  } catch (failure) {
    if (request === requestNumber) error.value = errorMessage(failure)
  } finally {
    if (request === requestNumber) loading.value = false
  }
}

watch([subjectType, subjectId], () => { void load() })

async function save() {
  if (!assignment.value || !dirty.value || needsReload.value || loading.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    const saved = await saveContractLabels(assignment.value, draft.value)
    assignment.value = saved
    draft.value = contractLabels(saved)
    ElMessage.success('合同内容标签已保存')
  } catch (failure) {
    if (failure instanceof WorkstationError && failure.status === 409) needsReload.value = true
    error.value = needsReload.value ? '该对象的标签已被更新，请点击重新读取后再编辑。' : errorMessage(failure)
  } finally { saving.value = false }
}
</script>

<template>
  <section class="contract-label-page" aria-label="合同内容标签">
    <ElForm class="admin-form" label-position="top" :disabled="saving" @submit.prevent="save">
      <div class="contract-label-fields">
        <ElFormItem label="授权对象">
          <ElRadioGroup :model-value="subjectType" aria-label="授权对象类型" @update:model-value="changeSubjectType($event as ContentLabelSubject['subjectType'])">
            <ElRadioButton value="PERSON">员工</ElRadioButton>
            <ElRadioButton value="DEPARTMENT">部门</ElRadioButton>
          </ElRadioGroup>
        </ElFormItem>
        <ElFormItem :label="subjectType === 'PERSON' ? '员工' : '部门'" for="contract-label-subject">
          <ElSelectV2 :key="subjectType" id="contract-label-subject" v-model="selection" :options="subjectOptions" :loading="directoryLoading"
            popper-class="admin-theme admin-select-menu" filterable clearable allow-create default-first-option
            :placeholder="subjectType === 'PERSON' ? '搜索姓名或输入员工 ID' : '搜索部门或输入部门 ID'" />
        </ElFormItem>
        <ElButton class="admin-action" :icon="RefreshRight" plain :loading="loading" :disabled="!subjectId" @click="load">重新读取</ElButton>
      </div>
      <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <p class="contract-label-hint">员工的有效标签合并个人授权与当前有效任职部门的授权。</p>
      <section v-if="assignment" aria-labelledby="contract-direct-labels">
        <h2 id="contract-direct-labels">直接授予的标签</h2>
        <ElCheckboxGroup v-model="draft" class="contract-label-options" :disabled="needsReload" aria-label="直接授予的合同内容标签">
          <div v-for="label in labels" :key="label.code" class="contract-label-option" :class="{ 'contract-label-selected': draft.includes(label.code) }">
            <ElCheckbox :value="label.code">{{ label.name }}</ElCheckbox>
            <p>{{ label.description }}</p>
          </div>
        </ElCheckboxGroup>
      </section>
      <p v-else-if="!subjectId" class="contract-label-hint">选择员工或部门后，勾选标签授予，取消勾选并保存即可撤销。</p>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="emit('verify')">去验证合同权限</ElButton>
        <ElButton class="admin-action" :icon="Check" type="primary" native-type="submit" :loading="saving"
          :disabled="!dirty || loading || needsReload">保存标签</ElButton>
      </div>
    </ElForm>
  </section>
</template>

<style scoped>
.contract-label-page { flex: 1; min-height: 0; overflow: auto; padding: 18px; background: #fff; }
.contract-label-fields { display: grid; grid-template-columns: max-content minmax(0, 1fr) max-content; align-items: end; gap: 10px 14px; }
.contract-label-page h2 { margin: 0 0 10px; color: var(--el-text-color-primary); font-size: 15px; }
.contract-label-hint { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; }
.contract-label-options { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.contract-label-option { padding: var(--space-2) var(--space-3) var(--space-3); border: 1px solid var(--el-border-color-light); border-radius: var(--el-border-radius-base); }
.contract-label-option p { margin: 0; color: var(--el-text-color-regular); font-size: 13px; }
.contract-label-selected { border-color: var(--el-color-primary-light-5); background: var(--el-color-primary-light-9); }
@media (max-width: 820px) { .contract-label-fields { grid-template-columns: minmax(0, 1fr); } }
</style>
