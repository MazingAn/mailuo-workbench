<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, reactive, ref, toRaw } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElRadioButton, ElRadioGroup } from 'element-plus'
import type { CustomerAppointment } from '../../api/customer-career'
import { errorMessage } from '../../api/workstation'
import { saveCustomerAppointment } from '../../application/customer-career'

const props = defineProps<{
  personId: string
  affiliationName?: string
  appointment: CustomerAppointment
}>()
const emit = defineEmits<{ close: []; saved: [] }>()
const draft = reactive(structuredClone(toRaw(props.appointment)))
const saving = ref(false)
const error = ref('')
const title = computed(() => (draft.version ? '编辑' : '新增') + '任职经历')
const canSave = computed(() => Boolean(draft.title.trim() && draft.unitName.trim()))

async function submit() {
  if (saving.value || !canSave.value) return
  saving.value = true
  error.value = ''
  try {
    await saveCustomerAppointment(props.personId, draft)
    emit('saved')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>

<template>
  <AdminDialog :model-value="true" :title="title" width="min(650px, 94vw)" class="admin-theme admin-dialog career-editor"
    append-to-body align-center modal-class="admin-dialog-overlay" :show-close="!saving"
    :close-on-click-modal="!saving" :close-on-press-escape="!saving" @update:model-value="!$event && emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm label-position="top" class="admin-form" :disabled="saving" @submit.prevent="submit">
      <ElFormItem label="任职单位" required>
        <div class="career-unit-field">
          <ElInput v-model="draft.unitName" :maxlength="200" placeholder="填写该段任职时的单位名称" />
          <ElButton v-if="affiliationName" plain @click="draft.unitName = affiliationName">带入归口单位</ElButton>
        </div>
      </ElFormItem>
      <div class="admin-form-grid">
        <ElFormItem label="部门"><ElInput v-model="draft.department" :maxlength="160" /></ElFormItem>
        <ElFormItem label="职务" required><ElInput v-model="draft.title" :maxlength="160" /></ElFormItem>
        <ElFormItem label="任职状态">
          <ElRadioGroup v-model="draft.current" aria-label="任职状态">
            <ElRadioButton :value="true">现任</ElRadioButton>
            <ElRadioButton :value="false">曾任</ElRadioButton>
          </ElRadioGroup>
        </ElFormItem>
        <ElFormItem label="开始时间">
          <ElInput v-model="draft.startedOn" placeholder="例如 2020 或 2020.6" :maxlength="32" />
        </ElFormItem>
        <ElFormItem v-if="!draft.current" label="结束时间">
          <ElInput v-model="draft.endedOn" placeholder="可留空，支持年或年月" :maxlength="32" />
        </ElFormItem>
      </div>
      <details class="supplemental-fields"><summary>补充任职职责与业务归口</summary>
      <ElFormItem label="主管范围">
        <ElInput v-model="draft.managedScope" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" :maxlength="2000"
          placeholder="主管哪些团队、事项、产品线或区域" />
      </ElFormItem>
      <ElFormItem label="主要工作职责">
        <ElInput v-model="draft.responsibilities" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" :maxlength="3000"
          placeholder="记录日常承担的工作和负责的事项" />
      </ElFormItem>
      <ElFormItem label="主要业务归口">
        <ElInput v-model="draft.businessScope" type="textarea" :autosize="{ minRows: 2, maxRows: 5 }" :maxlength="2000"
          placeholder="例如采购对接、技术论证或项目验收" />
      </ElFormItem>
      </details>
      <div class="admin-form-actions">
        <ElButton @click="emit('close')">取消</ElButton>
        <ElButton :icon="Check" type="primary" native-type="submit" :loading="saving" :disabled="!canSave">保存</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>

<style scoped>
:global(.career-editor.el-dialog) { display: flex; flex-direction: column; max-height: calc(100dvh - 28px); }
:global(.career-editor .el-dialog__body) { min-height: 0; overflow-y: auto; }
.career-unit-field { display: flex; width: 100%; gap: var(--space-2); align-items: center; }
.career-unit-field .el-input { min-width: 0; }
</style>
