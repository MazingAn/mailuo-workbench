<script setup lang="ts">
import { computed, ref, shallowRef, toRaw, watch } from 'vue'
import { Check, EditPen, RefreshRight } from '@element-plus/icons-vue'
import {
  ElAlert, ElButton, ElCollapse, ElCollapseItem, ElDescriptions, ElDescriptionsItem, ElEmpty, ElForm,
  ElFormItem, ElInput, ElMessage, ElOption, ElRadioButton, ElRadioGroup, ElSelect, ElSpace, ElTag, ElText,
} from 'element-plus'
import type { CustomerAttributeDraft, CustomerAttributeSection, CustomerAttributeView } from '../../api/customer-attributes'
import type { FeedbackCategory, FeedbackSource } from '../../api/customer-feedback'
import { errorMessage } from '../../api/workstation'
import { loadCustomerAttributes, saveCustomerAttributes } from '../../application/customer-attributes'
import { describeFeedbackSelections, feedbackCategories, feedbackSources } from '../../application/customer-feedback'
import CustomerFeedbackPanel from './CustomerFeedbackPanel.vue'

const props = defineProps<{ personId: string; canRead: boolean; canMaintain: boolean; canReadHistory: boolean }>()
type Section = Omit<CustomerAttributeSection, 'source'> & { source: FeedbackSource | '' }
type Sections = Record<FeedbackCategory, Section>

function blank(): Section {
  return { selections: {}, source: '', observedOn: '', observation: '', guidance: '' }
}

const categories: FeedbackCategory[] = ['WORK', 'PERSONAL', 'HOSPITALITY']
const view = shallowRef<CustomerAttributeView>()
const sections = ref<Sections>({ WORK: blank(), PERSONAL: blank(), HOSPITALITY: blank() })
const category = ref<FeedbackCategory>('WORK')
const draft = computed(() => sections.value[category.value])
const dimensions = computed(() => view.value?.dimensions.filter(item => item.category === category.value) ?? [])
const summary = computed(() => describeFeedbackSelections(dimensions.value, draft.value.selections))
const loading = ref(false)
const busy = ref(false)
const editing = ref(false)
const error = ref('')
const submitError = ref('')
const openHistory = ref<string[]>([])
const baseline = ref('')
let loadRequest = 0
const hasChanges = computed(() => editing.value && JSON.stringify(sections.value) !== baseline.value)
const dateTime = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })
defineExpose({ hasChanges, busy, startEditing, cancel })

function startEditing() {
  if (props.canMaintain) editing.value = true
}

function hydrate() {
  const existing = view.value?.profile.sections
  const fill = (group: FeedbackCategory): Section => {
    const stored = existing?.[group]
    return stored ? structuredClone(toRaw(stored)) : blank()
  }
  sections.value = { WORK: fill('WORK'), PERSONAL: fill('PERSONAL'), HOSPITALITY: fill('HOSPITALITY') }
  baseline.value = JSON.stringify(sections.value)
}

async function load() {
  const request = ++loadRequest
  loading.value = true
  error.value = ''
  try {
    const result = await loadCustomerAttributes(props.personId)
    if (request !== loadRequest) return
    view.value = result
    hydrate()
  } catch (failure) {
    if (request === loadRequest) error.value = errorMessage(failure)
  } finally {
    if (request === loadRequest) loading.value = false
  }
}
watch(() => props.canRead, permitted => {
  if (permitted) void load()
  else {
    ++loadRequest
    loading.value = false
    view.value = undefined
    cancel()
  }
}, { immediate: true })

function setChoices(code: string, value: string | string[] | null | undefined) {
  const choices = Array.isArray(value) ? value : value ? [value] : []
  if (choices.length) draft.value.selections[code] = choices
  else delete draft.value.selections[code]
}

function cancel() {
  hydrate()
  editing.value = false
  submitError.value = ''
}

async function submit() {
  if (!view.value || !props.canMaintain || busy.value || !hasChanges.value) return
  const changes: CustomerAttributeDraft = { version: view.value.profile.version, sections: {} }
  submitError.value = ''
  for (const id of categories) {
    const section = sections.value[id]
    const observation = section.observation?.trim() || null
    const guidance = section.guidance?.trim() || null
    if (!Object.keys(section.selections).length && !observation && !guidance) continue
    if (!section.source || id === 'HOSPITALITY' && section.selections.food_restrictions?.includes('other') && !observation) {
      category.value = id
      submitError.value = !section.source ? '请填写「' + feedbackCategories[id] + '」的信息来源' : '请在依据与补充中填写具体忌口'
      return
    }
    changes.sections[id] = { ...section, source: section.source, observation, guidance }
  }
  busy.value = true
  try {
    const profile = await saveCustomerAttributes(props.personId, changes)
    if (!view.value || !props.canRead) return
    view.value = { ...view.value, profile }
    hydrate()
    editing.value = false
    ElMessage.success('客户属性已保存')
  } catch (failure) { submitError.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <section aria-label="客户属性">
    <header v-if="canRead && view" class="admin-section-toolbar">
      <ElRadioGroup v-model="category" aria-label="属性分类" :disabled="busy">
        <ElRadioButton v-for="id in categories" :key="id" :value="id">{{ feedbackCategories[id] }}</ElRadioButton>
      </ElRadioGroup>
      <ElTag v-if="!canMaintain" size="small" effect="plain" type="info">只读</ElTag>
      <ElText v-if="view.profile.updatedAt" type="info" size="small">
        {{ dateTime.format(new Date(view.profile.updatedAt)) }} 更新<span v-if="view.profile.updatedByName"> · {{ view.profile.updatedByName }}</span>
      </ElText>
      <div v-if="canMaintain && !editing" class="admin-toolbar-actions">
        <ElButton type="primary" class="admin-action" :icon="EditPen" @click="startEditing">维护属性</ElButton>
      </div>
    </header>
    <ElAlert v-if="!canRead" class="admin-form-error" type="info" title="当前账号没有此客户的属性权限"
      description="管理员可在「客户管理 → 维护岗位」配置自然人客户维护，或在「权限配置 → 客户档案」按负责部门授予属性权限。"
      :closable="false" show-icon />
    <ElText v-else-if="loading" type="info" role="status">正在读取客户属性…</ElText>
    <div v-else-if="error">
      <ElAlert class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
      <ElButton class="admin-action" plain :icon="RefreshRight" @click="load">重新读取</ElButton>
    </div>
    <template v-else-if="view">
      <ElForm v-if="editing && canMaintain" class="admin-form" label-position="top" :disabled="busy" @submit.prevent="submit">
        <div class="admin-form-grid">
          <ElFormItem v-for="field in dimensions" :key="field.code" :label="field.label">
            <ElSelect :key="field.code" :multiple="field.maxChoices > 1" :multiple-limit="field.maxChoices"
              :model-value="field.maxChoices > 1 ? (draft.selections[field.code] ?? []) : draft.selections[field.code]?.[0]"
              :value-on-clear="undefined" :placeholder="field.maxChoices === 1 ? '请选择' : '最多选 ' + field.maxChoices + ' 项'"
              clearable filterable popper-class="admin-theme admin-select-menu" @update:model-value="setChoices(field.code, $event)">
              <ElOption v-for="option in field.options" :key="option.code" :label="option.label" :value="option.code" />
            </ElSelect>
            <small class="admin-field-hint">{{ field.prompt }}</small>
          </ElFormItem>
        </div>
        <h3 class="form-section-title">来源与补充</h3>
        <div class="admin-form-grid">
          <ElFormItem label="信息来源">
            <ElSelect v-model="draft.source" placeholder="有填写内容时请选择" popper-class="admin-theme admin-select-menu">
              <ElOption v-for="(name, source) in feedbackSources" :key="source" :value="source"
                :label="source === 'REPORTED' ? name + '（待核实）' : name" />
            </ElSelect>
          </ElFormItem>
          <ElFormItem label="确认日期">
            <ElInput v-model="draft.observedOn" placeholder="例如 2026.11 或 2026.11.20" :maxlength="32" clearable />
          </ElFormItem>
        </div>
        <ElFormItem label="依据与补充">
          <ElInput v-model="draft.observation" type="textarea" :autosize="{ minRows: 2, maxRows: 6 }" :maxlength="2000"
            show-word-limit placeholder="记录具体场景、客户原话、未列出的口味或忌口" />
        </ElFormItem>
        <ElFormItem label="下次沟通或接待建议">
          <ElInput v-model="draft.guidance" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" :maxlength="1200"
            show-word-limit placeholder="补充下次可以执行的做法" />
        </ElFormItem>
        <ElAlert v-if="submitError" type="error" :title="submitError" show-icon :closable="false" />
        <footer class="admin-form-actions">
          <ElButton class="admin-action" @click="cancel">取消修改</ElButton>
          <ElButton class="admin-action" type="primary" native-type="submit" :icon="Check" :loading="busy" :disabled="!hasChanges">保存客户属性</ElButton>
        </footer>
      </ElForm>

      <ElDescriptions v-else-if="view.profile.sections[category]" :column="2" border>
        <ElDescriptionsItem label="信息来源">
          <ElTag v-if="draft.source" size="small" effect="plain" :type="draft.source === 'REPORTED' ? 'warning' : 'info'">
            {{ feedbackSources[draft.source] }}{{ draft.source === 'REPORTED' ? ' · 待核实' : '' }}
          </ElTag>
        </ElDescriptionsItem>
        <ElDescriptionsItem label="确认日期">{{ draft.observedOn || '—' }}</ElDescriptionsItem>
        <ElDescriptionsItem v-for="field in summary" :key="field.code" :label="field.label" :span="2">
          <ElSpace wrap size="small">
            <ElTag v-for="option in field.options" :key="option" size="small" effect="plain">{{ option }}</ElTag>
          </ElSpace>
        </ElDescriptionsItem>
        <ElDescriptionsItem v-if="draft.observation" label="依据与补充" :span="2">
          <span class="admin-text-wrap">{{ draft.observation }}</span>
        </ElDescriptionsItem>
        <ElDescriptionsItem v-if="draft.guidance" label="下次沟通或接待建议" :span="2">
          <span class="admin-text-wrap">{{ draft.guidance }}</span>
        </ElDescriptionsItem>
      </ElDescriptions>
      <ElEmpty v-else :image-size="60" :description="'尚未填写' + feedbackCategories[category] + '属性'" />
    </template>

    <ElCollapse v-if="canReadHistory && !editing" v-model="openHistory">
      <ElCollapseItem name="history" title="过往调研记录">
        <CustomerFeedbackPanel v-if="openHistory.includes('history')" :person-id="personId" />
      </ElCollapseItem>
    </ElCollapse>
  </section>
</template>

