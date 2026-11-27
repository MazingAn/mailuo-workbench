<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, onMounted, ref, shallowRef } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElCollapse, ElCollapseItem, ElForm, ElFormItem, ElInput, ElOption, ElSelect, vLoading } from 'element-plus'
import type { Employee, Organization, OrganizationInput, OrganizationTemplate } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { draftFromTemplate, importDepartments, loadOrganizationTemplates, prepareTemplateImport } from '../../application/organizations'
import type { DraftDepartment } from '../../application/organizations'
import ManagerSelect from './ManagerSelect.vue'

const props = defineProps<{ initialParent: string | null; parents: Organization[]; allowRoot: boolean; managers: Employee[]; organizations: Organization[] }>()
const emit = defineEmits<{ close: [createdId?: string]; saved: [id: string] }>()
const templates = shallowRef<OrganizationTemplate[]>([])
const templateId = ref('')
const selected = computed(() => templates.value.find(template => template.id === templateId.value))
const parentId = ref<string | null>(props.initialParent)
const parentName = computed(() => props.parents.find(parent => parent.id === parentId.value)?.displayName ?? '顶级部门')
const drafts = ref<DraftDepartment[]>([])
const namesBySource = computed(() => new Map(drafts.value.map(draft => [draft.sourceId, draft.displayName])))
const expanded = ref<string[]>([])
const plan = shallowRef<OrganizationInput[]>([])
const completed = ref(0)
const loading = ref(false)
const loadError = ref('')
const saving = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    templates.value = await loadOrganizationTemplates()
    if (templates.value.length === 1) selectTemplate(templates.value[0].id)
  } catch (failure) { loadError.value = errorMessage(failure) }
  finally { loading.value = false }
}

function selectTemplate(id: string) {
  templateId.value = id
  drafts.value = selected.value ? draftFromTemplate(selected.value) : []
  expanded.value = []
  error.value = ''
}

async function submit() {
  if (saving.value || !selected.value) return
  error.value = ''
  saving.value = true
  try {
    if (!plan.value.length) plan.value = prepareTemplateImport(drafts.value, parentId.value)
    await importDepartments(plan.value, completed.value, count => { completed.value = count })
    emit('saved', plan.value[0].id)
  } catch (failure) {
    const failed = plan.value[completed.value]
    error.value = failed ? `「${failed.displayName}」未确认创建。${errorMessage(failure)}` : errorMessage(failure)
  } finally { saving.value = false }
}

function close() {
  emit('close', plan.value[0]?.id)
}

onMounted(load)
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" title="导入组织架构模板" width="min(740px, calc(100% - 32px))" align-center append-to-body
    :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving" destroy-on-close @close="close">
    <div v-loading="loading" class="template-content">
      <ElAlert v-if="loadError" type="error" :title="loadError" :closable="false" show-icon>
        <ElButton class="admin-row-action" link type="primary" @click="load">重新读取</ElButton>
      </ElAlert>
      <ElAlert v-else-if="!loading && !templates.length" type="info" title="工作站暂无已发布的组织架构模板" :closable="false" />
      <ElForm class="admin-form" v-else label-position="top" @submit.prevent="submit">
        <div class="admin-form-grid">
          <ElFormItem label="组织架构模板" for="org-template" required>
            <ElSelect popper-class="admin-theme admin-select-menu" id="org-template" :model-value="templateId" :disabled="!!plan.length" placeholder="选择模板"
              @update:model-value="selectTemplate">
              <ElOption v-for="template in templates" :key="template.id" :label="template.name" :value="template.id" />
            </ElSelect>
          </ElFormItem>
          <ElFormItem label="导入到" for="template-parent">
            <ElSelect popper-class="admin-theme admin-select-menu" id="template-parent" :model-value="parentId ?? ''" :empty-values="[null, undefined]" :disabled="!!plan.length" filterable
              @update:model-value="parentId = $event || null">
              <ElOption v-if="allowRoot" label="顶级部门" value="" />
              <ElOption v-for="parent in parents" :key="parent.id" :label="parent.displayName" :value="parent.id" />
            </ElSelect>
          </ElFormItem>
        </div>
        <template v-if="selected">
          <p class="org-field-hint template-description">{{ selected.description }}</p>
          <h3 class="template-heading">部门预览 <span>{{ drafts.length }} 个部门 · 版本 {{ selected.version }}</span></h3>
          <ElCollapse v-model="expanded" class="template-departments">
            <ElCollapseItem v-for="(draft, index) in drafts" :key="draft.id" :name="draft.id">
              <template #title>
                <span class="template-department-name" :style="{ paddingInlineStart: `${Math.min(draft.level, 5) * 12}px` }">
                  {{ draft.displayName || '未命名部门' }}
                </span>
                <span v-if="index < completed" class="template-saved">已创建</span>
              </template>
              <div class="template-editor">
                <p class="org-field-hint">上级部门 {{ draft.parentSourceId ? namesBySource.get(draft.parentSourceId) : parentName }}</p>
                <div class="admin-form-grid">
                  <ElFormItem label="部门名称" :for="`name-${draft.id}`" required>
                    <ElInput :id="`name-${draft.id}`" v-model="draft.displayName" :disabled="!!plan.length" />
                  </ElFormItem>
                  <ElFormItem label="负责人" :for="`manager-${draft.id}`">
                    <ManagerSelect :id="`manager-${draft.id}`" v-model="draft.managerPersonId" :candidates="managers"
                      :organizations="organizations" :disabled="!!plan.length" />
                  </ElFormItem>
                </div>
                <ElFormItem label="部门职责" :for="`responsibilities-${draft.id}`">
                  <ElInput :id="`responsibilities-${draft.id}`" v-model="draft.responsibilities" type="textarea" :rows="4"
                    maxlength="2000" show-word-limit :disabled="!!plan.length" />
                </ElFormItem>
              </div>
            </ElCollapseItem>
          </ElCollapse>
        </template>
        <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
        <div class="admin-form-actions">
          <span v-if="plan.length" class="org-import-count" aria-live="polite">已创建 {{ completed }} / {{ plan.length }}</span>
          <ElButton class="admin-action" plain :disabled="saving" @click="close">{{ completed ? '返回组织架构' : '取消' }}</ElButton>
          <ElButton class="admin-action" :icon="Check" type="primary" native-type="submit" :loading="saving" :disabled="!drafts.length">
            {{ plan.length ? '重试剩余部门' : '确认导入' }}
          </ElButton>
        </div>
      </ElForm>
    </div>
  </AdminDialog>
</template>
