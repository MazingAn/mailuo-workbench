<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElOption, ElSelect } from 'element-plus'
import type { ConversationKind } from '../../api/conversation-organization'
import type { ProjectSummary } from '../../api/projects'
import { canReadProjects, loadProjects } from '../../application/projects'
import { readConversationOrganization, saveConversationOrganization } from '../../application/conversation-organization'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = withDefaults(defineProps<{ kind: ConversationKind; subjectId: string; title: string; categories?: string[]; heading?: string }>(), { heading: '整理对话' })
const emit = defineEmits<{ close: []; saved: [] }>()
const category = ref(''), projectId = ref(''), version = ref(0), state = ref<'ACTIVE' | 'ARCHIVED' | 'DELETED'>('ACTIVE')
const projects = ref<ProjectSummary[]>([]), busy = ref(false), loading = ref(true), error = ref('')
const loaded = ref(false)
let loadedProject: string | null = null
async function load() {
  loading.value = true; loaded.value = false; error.value = ''
  try {
    const [entry, choices] = await Promise.all([readConversationOrganization(props.kind, props.subjectId),
      viewer.value && canReadProjects(viewer.value) ? loadProjects() : Promise.resolve([])])
    category.value = entry.category ?? ''; projectId.value = entry.projectId ?? ''; loadedProject = entry.projectId
    version.value = entry.version; state.value = entry.state; projects.value = choices
    loaded.value = true
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}
async function save() {
  if (busy.value) return
  busy.value = true; error.value = ''
  try {
    await saveConversationOrganization(props.kind, props.subjectId, {
      version: version.value, category: category.value.trim() || null, projectId: projectId.value || null, state: state.value,
    })
    emit('saved')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <AdminDialog :model-value="true" :title="heading" width="480px" :close-on-click-modal="false" :show-close="!busy" @update:model-value="!busy && !$event && emit('close')">
    <p class="history-subject-title">{{ title }}</p>
    <p v-if="loading" role="status">正在读取分类与项目…</p>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ElButton v-if="error && !loading" :disabled="busy" @click="load">重新读取</ElButton>
    <ElForm v-if="!loading && loaded" class="admin-form" label-position="top" :disabled="busy" @submit.prevent="save">
      <ElFormItem label="分类"><ElInput v-model="category" aria-label="对话分类" placeholder="自行填写，例如方案讨论、合同待核对" :maxlength="80" :list="'conversation-categories'" />
        <datalist id="conversation-categories"><option v-for="item in categories" :key="item" :value="item" /></datalist>
      </ElFormItem>
      <ElFormItem label="归属项目"><ElSelect v-model="projectId" filterable clearable :value-on-clear="''" aria-label="对话归属项目" placeholder="暂不归属项目" popper-class="admin-theme admin-select-menu">
        <ElOption v-if="loadedProject && !projects.some(p => p.id === loadedProject)" :value="loadedProject" label="原项目暂不可访问" disabled />
        <ElOption v-for="project in projects" :key="project.id" :value="project.id" :label="project.name" /></ElSelect></ElFormItem>
      <div class="admin-form-actions"><ElButton @click="emit('close')">取消</ElButton><ElButton type="primary" native-type="submit" :loading="busy">保存整理</ElButton></div>
    </ElForm>
  </AdminDialog>
</template>

<style scoped>
.history-subject-title { margin: 0 0 var(--space-4); font-weight: 550; overflow-wrap: anywhere; }
</style>
