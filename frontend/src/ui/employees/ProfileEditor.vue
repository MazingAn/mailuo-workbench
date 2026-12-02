<script setup lang="ts">
import FormSections from '../primitives/FormSections.vue'
import AdminDialog from '../primitives/AdminDialog.vue'
import { reactive, ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { Employee, Organization } from '../../api/contracts'
import { errorMessage } from '../../api/workstation'
import { employmentLabels, emptyProfile, genderLabels, saveEmployeeProfile } from '../../application/employees'

const section = ref('工作身份')

const props = defineProps<{ employee?: Employee; departments: Organization[]; allowUnassigned: boolean }>()
const emit = defineEmits<{ close: []; saved: [id: string] }>()
const original = props.employee?.profile ?? emptyProfile()
const id = ref(props.employee?.id ?? '')
const name = ref(props.employee?.displayName ?? '')
const profile = reactive({ ...original, specialties: [...original.specialties], tags: [...original.tags] })
const busy = ref(false)
const error = ref('')

async function submit() {
  if (busy.value || !id.value.trim() || !name.value.trim()) return
  if (!profile.homeOrganizationId && !props.allowUnassigned) {
    section.value = '工作身份'
    error.value = '请选择归属部门'
    return
  }
  busy.value = true
  error.value = ''
  try {
    await saveEmployeeProfile(id.value.trim(), name.value, profile, !!props.employee)
    emit('saved', id.value.trim())
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
</script>

<template>
  <AdminDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" :model-value="true" :title="employee ? '编辑员工档案' : '新建员工档案'" width="min(660px, calc(100% - 32px))"
    align-center append-to-body :show-close="!busy" :close-on-click-modal="false" :close-on-press-escape="!busy" @close="emit('close')">
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />
    <ElForm class="admin-form" label-position="top" :disabled="busy" @submit.prevent="submit">
      <FormSections v-model="section" label="员工档案栏目" :sections="['工作身份', '任职与联系', '专长与备注']" />
      <div class="admin-form-grid employee-profile-fields">
        <template v-if="section === '工作身份'">
        <ElFormItem label="姓名" for="employee-name" required>
          <ElInput id="employee-name" v-model="name" />
        </ElFormItem>
        <ElFormItem label="员工编号" for="employee-id" required>
          <ElInput id="employee-id" v-model="id" :disabled="!!employee" placeholder="填写企业内部使用的工号" />
        </ElFormItem>
        <ElFormItem label="归属部门" for="employee-home" :required="!allowUnassigned">
          <ElSelect popper-class="admin-theme admin-select-menu" id="employee-home" :model-value="profile.homeOrganizationId ?? ''" :empty-values="[null, undefined]" filterable
            @update:model-value="profile.homeOrganizationId = $event || null">
            <ElOption v-if="allowUnassigned" label="未分配部门" value="" />
            <ElOption v-if="original.homeOrganizationId && !departments.some(org => org.id === original.homeOrganizationId)"
              label="保留当前部门" :value="original.homeOrganizationId" />
            <ElOption v-for="org in departments" :key="org.id" :label="org.displayName" :value="org.id" />
          </ElSelect>
        </ElFormItem>
        </template>
        <template v-else-if="section === '任职与联系'">
        <ElFormItem label="入职日期" for="employee-hire-date">
          <ElInput id="employee-hire-date" v-model="profile.hireDate" placeholder="例如 2026、2026.3 或 2026-03-15" />
        </ElFormItem>
        <ElFormItem label="人员状态" for="employee-status">
          <ElSelect popper-class="admin-theme admin-select-menu" id="employee-status" v-model="profile.employmentStatus">
            <template v-for="(label, value) in employmentLabels" :key="value">
              <ElOption v-if="value !== 'LEFT' || original.employmentStatus === 'LEFT'" :label="label" :value="value" />
            </template>
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="性别" for="employee-gender">
          <ElSelect popper-class="admin-theme admin-select-menu" id="employee-gender" v-model="profile.gender">
            <ElOption v-for="(label, value) in genderLabels" :key="value" :label="label" :value="value" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="工作电话" for="employee-phone">
          <ElInput id="employee-phone" v-model="profile.workPhone" maxlength="64" />
        </ElFormItem>
        <ElFormItem label="工作邮箱" for="employee-email">
          <ElInput id="employee-email" v-model="profile.workEmail" maxlength="254" />
        </ElFormItem>
        </template>
        <template v-else>
        <ElFormItem label="专业特长" for="employee-specialties">
          <ElSelect popper-class="admin-theme admin-select-menu" id="employee-specialties" v-model="profile.specialties" multiple filterable allow-create default-first-option
            :reserve-keyword="false" :multiple-limit="32" placeholder="输入后按回车">
            <ElOption v-for="item in original.specialties" :key="item" :label="item" :value="item" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="标签" for="employee-tags">
          <ElSelect popper-class="admin-theme admin-select-menu" id="employee-tags" v-model="profile.tags" multiple filterable allow-create default-first-option
            :reserve-keyword="false" :multiple-limit="32" placeholder="输入后按回车">
            <ElOption v-for="item in original.tags" :key="item" :label="item" :value="item" />
          </ElSelect>
        </ElFormItem>
        <ElFormItem class="span-full" label="备注" for="employee-notes">
          <ElInput id="employee-notes" v-model="profile.notes" type="textarea" :rows="3" maxlength="2000" show-word-limit />
        </ElFormItem>
      </template>
      </div>
      <div class="admin-form-actions">
        <ElButton class="admin-action" plain @click="emit('close')">取消</ElButton>
        <ElButton class="admin-action" :icon="Check" native-type="submit" type="primary" :loading="busy" :disabled="!id.trim() || !name.trim()">保存档案</ElButton>
      </div>
    </ElForm>
  </AdminDialog>
</template>
