<script setup lang="ts">
import FormSections from '../primitives/FormSections.vue'
import { computed, nextTick, onMounted, reactive, ref, toRaw, watch } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElDatePicker, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { PersonOption, ProjectContext, ProjectField, ProjectInput, ProjectRecord, ProjectTemplate, ProjectView } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import AdminDialog from '../primitives/AdminDialog.vue'
import ResourceLookup from '../primitives/ResourceLookup.vue'

const section = ref('项目归属'), configuringRequired = ref(false)
const fieldsPanel = ref<HTMLElement>()

const props = defineProps<{ templates: ProjectTemplate[]; context: ProjectContext; existing?: ProjectRecord }>()
const emit = defineEmits<{ saved: [view: ProjectView]; cancel: [] }>()
const id = props.existing?.id ?? crypto.randomUUID()
const chosen = ref(props.existing?.template.id ?? '')
const editing = ref(!!props.existing)
const error = ref(''), busy = ref(false), owners = ref<PersonOption[]>([]), ownerLoading = ref(false)
const draft = reactive<ProjectInput>(props.existing ? structuredClone(toRaw(props.existing.information)) : {
  version: 0, name: '', organizationId: props.context.organizations.find(org => org.canManage)?.id ?? '', ownerId: viewer.value?.employeeId ?? '', customerId: null,
  templateId: '', templateVersion: 1, status: 'DRAFT', values: {}, required: {}, customFields: [],
})
const original = ref(JSON.stringify(draft))
const template = computed(() => props.existing?.template ?? props.templates.find(t => t.id === chosen.value))
const fields = computed(() => [...(template.value?.fields ?? []), ...draft.customFields])
const groups = computed(() => [...new Set(fields.value.map(f => f.group))])
const missing = computed(() => fields.value.filter(f => (draft.required[f.code] ?? f.required) && !draft.values[f.code]?.trim()))
const missingIdentity = computed(() => [[draft.name,'项目名称'],[draft.organizationId,'项目归属部门'],[draft.ownerId,'项目负责人']]
  .filter(([value]) => !value.trim()).map(([,label]) => label))
const missingCount = computed(() => missingIdentity.value.length + missing.value.length)
const departments = computed(() => props.context.organizations.filter(org => org.canManage))
const newField = reactive({ label: '', kind: 'TEXT' as ProjectField['kind'], required: false, options: '' })
const addingField = ref(false)
let ownerSequence = 0
async function loadOwners(query = '') {
  if (!draft.organizationId) return
  const sequence = ++ownerSequence; ownerLoading.value = true
  try {
    const rows = await projectActions.owners(draft.organizationId, query)
    if (sequence === ownerSequence) owners.value = rows
  } catch (failure) { error.value = errorMessage(failure) }
  finally { if (sequence === ownerSequence) ownerLoading.value = false }
}
watch(() => draft.organizationId, () => { void loadOwners() })
onMounted(() => {
  void loadOwners()
})
function begin() {
  if (!template.value) return
  if (draft.templateId && draft.templateId !== template.value.id) {
    const codes = new Set([...template.value.fields, ...draft.customFields].map(field => field.code))
    draft.values = Object.fromEntries(Object.entries(draft.values).filter(([code]) => codes.has(code)))
    draft.required = Object.fromEntries(Object.entries(draft.required).filter(([code]) => codes.has(code)))
  }
  draft.templateId = template.value.id; draft.templateVersion = template.value.version
  section.value = "项目归属"
  editing.value = true
}
async function showMissing() {
  const identity = missingIdentity.value[0]
  if (identity) {
    section.value = '项目归属'
    await nextTick()
    fieldsPanel.value?.querySelector<HTMLElement>('[aria-label="'+identity+'"]')?.focus()
    return
  }
  const field = missing.value[0]
  if (!field) return
  section.value = field.group
  await nextTick()
  const item = Array.from(fieldsPanel.value?.querySelectorAll<HTMLElement>('[data-field]') ?? [])
    .find(node => node.dataset.field === field.code)
  item?.scrollIntoView({block:'nearest'})
  item?.querySelector<HTMLElement>('textarea, input:not([type=checkbox]), [role=combobox]')?.focus({preventScroll:true})
}
function addField() {
  if (!newField.label.trim() || newField.kind === 'SELECT' && !newField.options.trim()) return
  draft.customFields.push({ code: 'custom_' + crypto.randomUUID().replaceAll('-', ''), label: newField.label.trim(), group: '补充资料',
    kind: newField.kind, required: newField.required, guidance: null,
    options: newField.kind === 'SELECT' ? [...new Set(newField.options.split('\n').map(s => s.trim()).filter(Boolean))] : [] })
  section.value = '补充资料'; addingField.value = false; newField.label = ''; newField.options = ''; newField.required = false
}
async function save(active: boolean) {
  if (busy.value) return
  error.value = ''
  if (!draft.name.trim() || !draft.organizationId || !draft.ownerId) { section.value = '项目归属'; error.value = '请填写项目名称、归属部门和负责人'; return }
  if (active && missing.value.length) { error.value = '请补齐必填项：' + missing.value.map(f => f.label).join('、'); return }
  busy.value = true
  try {
    const input: ProjectInput = JSON.parse(JSON.stringify(draft))
    input.values = Object.fromEntries(Object.entries(input.values).filter(([, value]) => typeof value === 'string'))
    input.version = props.existing?.version ?? 0
    input.status = active ? 'ACTIVE' : draft.status
    const result = await projectActions.save(id, input)
    original.value = JSON.stringify(draft)
    emit('saved', result)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
defineExpose({ hasChanges: computed(() => JSON.stringify(draft) !== original.value), busy })
</script>

<template>
  <section class="project-editor" aria-label="项目建档">
    <template v-if="!editing">
      <h2 class="admin-section-heading">选择项目模板</h2>
      <div class="project-template-grid" role="radiogroup" aria-label="项目模板">
        <label v-for="item in templates" :key="item.id" class="project-template" :class="{ selected: chosen === item.id }">
          <input v-model="chosen" type="radio" :value="item.id" name="project-template" />
          <span><strong>{{ item.name }}</strong><small>{{ item.description }}</small></span>
        </label>
      </div>
      <div class="admin-form-actions"><ElButton @click="emit('cancel')">取消</ElButton><ElButton type="primary" :disabled="!chosen" @click="begin">使用此模板</ElButton></div>
    </template>
    <ElForm v-else class="admin-form" label-position="top" :disabled="busy" @submit.prevent="save(false)">
      <div class="project-template-summary"><div><strong>{{ template?.name }}</strong><span>{{ template?.description }}</span></div>
        <div class="project-template-actions">
          <ElButton v-if="section !== '项目归属'" text :aria-pressed="configuringRequired" @click="configuringRequired = !configuringRequired">{{ configuringRequired ? '完成必填设置' : '设置必填项' }}</ElButton>
          <ElButton text :disabled="draft.customFields.length >= 50" @click="addingField = true">添加自定义字段</ElButton>
          <ElButton v-if="!existing" text @click="editing = false">重选模板</ElButton>
        </div>
      </div>
      <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <FormSections v-model="section" label="项目建档栏目" :sections="['项目归属', ...groups]" />
      <div ref="fieldsPanel" class="project-fields-scroll" :key="section" role="region" :aria-label="section">
      <div v-if="section === '项目归属'" class="admin-form-grid">
        <ElFormItem class="project-field-wide" label="项目名称" required><ElInput v-model="draft.name" aria-label="项目名称" :maxlength="200" /></ElFormItem>
        <ElFormItem label="归属部门" required><ElSelect v-model="draft.organizationId" aria-label="项目归属部门" :disabled="!!existing" popper-class="admin-theme admin-select-menu">
          <ElOption v-for="org in departments" :key="org.id" :value="org.id" :label="org.name" /></ElSelect></ElFormItem>
        <ElFormItem label="项目负责人" required><ElSelect v-model="draft.ownerId" aria-label="项目负责人" filterable remote :remote-method="loadOwners" :loading="ownerLoading" popper-class="admin-theme admin-select-menu">
          <ElOption v-for="person in owners" :key="person.id" :value="person.id" :label="person.name" /></ElSelect></ElFormItem>
        <ElFormItem class="project-field-wide" label="所属客户或签约单位"><ResourceLookup v-model="draft.customerId" kind="CUSTOMER" required-tag="COMPANY" label="项目所属客户" /><small>可选；用于查找同一客户的候选合同。</small></ElFormItem>
      </div>
      <section v-else class="project-field-group" :aria-label="section">
        <div class="admin-form-grid">
          <ElFormItem v-for="field in fields.filter(f => f.group === section)" :key="field.code" :data-field="field.code" :required="draft.required[field.code] ?? field.required" :class="{ 'project-field-wide': field.kind === 'TEXTAREA' }">
            <template #label><span>{{ field.label }}</span>
              <ElCheckbox v-if="configuringRequired" :model-value="draft.required[field.code] ?? field.required" :aria-label="field.label + '设为必填'" @update:model-value="draft.required[field.code] = !!$event">必填</ElCheckbox>
            </template>
            <ElDatePicker v-if="field.kind === 'DATE'" v-model="draft.values[field.code]" value-format="YYYY-MM-DD" :aria-label="field.label" :placeholder="field.guidance || '选择日期'" @clear="delete draft.values[field.code]" />
            <ElSelect v-else-if="field.kind === 'SELECT'" v-model="draft.values[field.code]" clearable :aria-label="field.label" popper-class="admin-theme admin-select-menu">
              <ElOption v-for="option in field.options" :key="option" :value="option" :label="option" /></ElSelect>
            <ElInput v-else v-model="draft.values[field.code]" :aria-label="field.label" :type="field.kind === 'TEXTAREA' ? 'textarea' : 'text'"
              :rows="2" :maxlength="field.kind === 'TEXTAREA' ? 12000 : 1000" :inputmode="field.kind === 'DECIMAL' ? 'decimal' : undefined" />
            <small v-if="field.guidance" class="admin-field-hint">{{ field.guidance }}</small>
          </ElFormItem>
        </div>
      </section>
      </div>
      <footer class="admin-form-actions">
        <button v-if="missingCount" type="button" class="project-save-hint missing-fields" @click="showMissing">查看待补必填项（{{ missingCount }}）</button>
        <span v-else class="project-save-hint">必填项已填写</span>
        <ElButton @click="emit('cancel')">取消</ElButton>
        <ElButton type="primary" native-type="submit" :loading="busy">{{ existing ? '保存修改' : '建立项目' }}</ElButton>
        <ElButton v-if="draft.status === 'DRAFT'" :disabled="!!missingCount || busy" @click="save(true)">保存并启用</ElButton>
      </footer>
    </ElForm>
    <AdminDialog v-model="addingField" title="添加自定义字段" width="460px" :close-on-click-modal="false">
      <ElForm class="admin-form" label-position="top" @submit.prevent="addField">
        <ElFormItem label="字段名称" required><ElInput v-model="newField.label" aria-label="自定义字段名称" :maxlength="120" /></ElFormItem>
        <ElFormItem label="填写方式"><ElSelect v-model="newField.kind" aria-label="字段填写方式" popper-class="admin-theme admin-select-menu">
          <ElOption v-for="(label, value) in { TEXT: '短文本', TEXTAREA: '长文本', DATE: '日期', DECIMAL: '数值', SELECT: '单选' }" :key="value" :value="value" :label="label" /></ElSelect></ElFormItem>
        <ElFormItem v-if="newField.kind === 'SELECT'" label="选项，每行一项" required><ElInput v-model="newField.options" type="textarea" :rows="3" /></ElFormItem>
        <ElCheckbox v-model="newField.required">设为必填</ElCheckbox>
        <div class="admin-form-actions"><ElButton @click="addingField = false">取消</ElButton><ElButton type="primary" native-type="submit" :disabled="!newField.label.trim()">添加字段</ElButton></div>
      </ElForm>
    </AdminDialog>
  </section>
</template>

<style scoped>
.missing-fields{padding:3px 0;border:0;background:transparent;color:var(--brand);font:inherit;font-size:13px;cursor:pointer}
.missing-fields:hover{text-decoration:underline}.project-template-actions{row-gap:2px}
</style>
