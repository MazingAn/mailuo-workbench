<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { FolderKanban } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTable, ElTableColumn, ElTabPane, ElTabs, ElTag } from 'element-plus'
import type { KnowledgeSpace, ProjectContext, ProjectSummary, ProjectTemplate, ProjectView } from '../../api/projects'
import { canManageProjects, loadProjects, projectActions, projectStatusLabels } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { confirmAction } from '../primitives/confirm-action'
import ProjectEditor from './ProjectEditor.vue'
import ProjectContracts from './ProjectContracts.vue'
import ProjectExecution from './ProjectExecution.vue'
import ProjectMaterials from './ProjectMaterials.vue'
import ProjectRetrospective from './ProjectRetrospective.vue'
import ProjectDiscussion from './ProjectDiscussion.vue'
import './project.css'
import InvoiceLinksPanel from '../invoices/InvoiceLinksPanel.vue'

const route = useRoute(), router = useRouter()
const context = shallowRef<ProjectContext>(), templates = shallowRef<ProjectTemplate[]>([]), projects = shallowRef<ProjectSummary[]>([])
const view = shallowRef<ProjectView>(), error = ref(''), loading = ref(false), editing = ref(false)
const query = ref(''), status = ref(''), tab = ref('information'), knowledge = shallowRef<KnowledgeSpace>(), knowledgeError = ref('')
const editor = ref<InstanceType<typeof ProjectEditor>>()
const id = computed(() => typeof route.params.id === 'string' ? route.params.id : '')
const isNew = computed(() => route.name === 'project-new')
const title = computed(() => isNew.value ? '新建项目' : view.value?.project.information.name || '项目管理')
const manageable = computed(() => !!viewer.value && canManageProjects(viewer.value) && (isNew.value
  || !!context.value?.organizations.some(o => o.canManage && o.id === view.value?.project.information.organizationId)))
const filtered = computed(() => projects.value.filter(p => p.name.toLowerCase().includes(query.value.toLowerCase()) && (!status.value || p.status === status.value)))
let sequence = 0
const organizationName = (org: string) => context.value?.organizations.find(o => o.id === org)?.name || org
async function load() {
  const current = ++sequence
  loading.value = true; error.value = ''; view.value = undefined; editing.value = false; knowledge.value = undefined; knowledgeError.value = ''
  tab.value = route.query.step === 'execution' ? 'execution' : 'information'
  try {
    const [ctx, catalog] = await Promise.all([projectActions.context(), projectActions.templates()])
    if (current !== sequence) return
    context.value = ctx; templates.value = catalog
    if (id.value) {
      const result = await projectActions.get(id.value)
      if (current === sequence) view.value = result
    } else if (!isNew.value) {
      const result = await loadProjects()
      if (current === sequence) projects.value = result
    }
  } catch (failure) { if (current === sequence) error.value = errorMessage(failure) }
  finally { if (current === sequence) loading.value = false }
}
async function saved(result: ProjectView) {
  view.value = result; editing.value = false
  if (isNew.value) await router.replace({ name: 'project-detail', params: { id: result.project.id }, query: {step:'execution'} })
}
async function mayLeave() {
  if (!viewer.value) return true
  if (editor.value?.busy) return false
  if (!editor.value?.hasChanges) return true
  try { await confirmAction('离开后，本次未保存的项目修改将丢失。', '放弃项目修改', { type: 'warning' }); return true } catch { return false }
}
async function cancel() {
  if (isNew.value) { await router.push({ name: 'projects' }); return }
  if (!await mayLeave()) return
  editing.value = false
}
async function loadKnowledge() {
  if (!id.value) return
  knowledgeError.value = ''
  try { knowledge.value = await projectActions.knowledge(id.value) } catch (failure) { knowledgeError.value = errorMessage(failure) }
}
watch(() => route.fullPath, load)
watch(tab, value => { if (value === 'knowledge') void loadKnowledge() })
onMounted(load)
onBeforeRouteLeave(mayLeave)
onBeforeRouteUpdate(mayLeave)
</script>

<template>
  <section class="project-page admin-theme" aria-label="项目管理">
    <AdminPageToolbar :title="title" title-id="project-title" :icon="FolderKanban">
      <template #actions>
        <ElButton v-if="id || isNew" @click="router.push({ name: 'projects' })">返回项目列表</ElButton>
        <ElButton v-if="id && view && !editing" @click="router.push({name:'general-chat',query:{project:id}})">进入项目对话</ElButton>
        <ElButton v-if="!id && !isNew && context?.organizations.some(o => o.canManage)" type="primary" @click="router.push({ name: 'project-new' })">新建项目</ElButton>
        <ElButton v-if="id && manageable && !editing" type="primary" @click="editing = true">编辑项目</ElButton>
        <ElButton v-if="!isNew && !editing" :loading="loading" @click="load">刷新</ElButton>
      </template>
    </AdminPageToolbar>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取项目…</p>
    <template v-else-if="context && !error">
      <ProjectEditor v-if="isNew || editing" ref="editor" :key="id || 'new'" :templates="templates" :context="context" :existing="view?.project" @saved="saved" @cancel="cancel" />
      <template v-else-if="view">
        <dl class="project-overview">
          <div><dt>项目模板</dt><dd>{{ view.project.template.name }}</dd></div>
          <div><dt>归属部门</dt><dd>{{ organizationName(view.project.information.organizationId) }}</dd></div>
          <div><dt>项目负责人</dt><dd>{{ view.project.information.ownerId === viewer?.employeeId ? viewer.displayName : view.project.information.ownerId }}</dd></div>
          <div><dt>项目状态</dt><dd><ElTag effect="plain">{{ projectStatusLabels[view.project.information.status] }}</ElTag></dd></div>
        </dl>
        <ElTabs v-model="tab" aria-label="项目栏目">
          <ElTabPane label="执行引导" name="execution" lazy><ProjectExecution :key="view.project.id" :project-id="view.project.id" :organization-id="view.project.information.organizationId" /></ElTabPane>
          <ElTabPane label="项目信息" name="information">
            <ElAlert v-if="view.missingRequired.length" type="info" :closable="false" :title="'尚待补充 ' + view.missingRequired.length + ' 个必填项，可继续编辑草稿'" />
            <dl class="project-facts"><div v-for="field in [...view.project.template.fields, ...view.project.information.customFields]" :key="field.code">
              <dt>{{ field.label }}<span v-if="view.project.information.required[field.code] ?? field.required"> · 必填</span></dt><dd>{{ view.project.information.values[field.code] || '未填写' }}</dd>
            </div></dl>
          </ElTabPane>
          <ElTabPane label="关联合同" name="contracts" lazy><ProjectContracts :project="view.project" :can-manage="manageable" @updated="view = $event" /></ElTabPane>
          <ElTabPane v-if="viewer?.permissions.includes('invoices.read')" label="发票与财务" name="invoices" lazy><InvoiceLinksPanel :project-id="view.project.id" /></ElTabPane>
          <ElTabPane label="项目知识库" name="knowledge">
            <ElAlert v-if="knowledgeError" :title="knowledgeError" type="error" :closable="false" />
            <ul v-if="knowledge" class="project-knowledge"><li v-for="section in knowledge.sections" :key="section.code"><strong>{{ section.name }}</strong><p>{{ section.guidance }}</p></li></ul>
            <ProjectMaterials v-if="knowledge" :key="view.project.id" :project-id="view.project.id" :space="knowledge" :can-manage="manageable && !!viewer?.permissions.includes('knowledge.manage')" />
            <p v-else-if="!knowledgeError" role="status">正在读取项目知识目录…</p>
          </ElTabPane>
          <ElTabPane label="项目复盘" name="retrospective" lazy><ProjectRetrospective :key="view.project.id" :project-id="view.project.id" :can-manage="manageable && !!viewer?.permissions.includes('knowledge.manage')" /></ElTabPane>
          <ElTabPane label="共享讨论" name="discussion" lazy><ProjectDiscussion :key="view.project.id" :project-id="view.project.id" /></ElTabPane>
        </ElTabs>
      </template>
      <template v-else>
        <div class="admin-filters"><ElInput v-model="query" placeholder="搜索项目名称" aria-label="搜索项目" clearable />
          <ElSelect v-model="status" clearable placeholder="全部状态" aria-label="项目状态" popper-class="admin-theme admin-select-menu">
            <ElOption v-for="(label, value) in projectStatusLabels" :key="value" :value="value" :label="label" /></ElSelect></div>
        <ElTable class="admin-table" :data="filtered" row-key="id" empty-text="暂无可访问的项目">
          <ElTableColumn label="项目名称" min-width="240"><template #default="{ row }"><ElButton link type="primary" @click="router.push({ name: 'project-detail', params: { id: row.id } })">{{ row.name }}</ElButton></template></ElTableColumn>
          <ElTableColumn label="模板" min-width="160"><template #default="{ row }">{{ templates.find(t => t.id === row.templateId)?.name || row.templateId }}</template></ElTableColumn>
          <ElTableColumn label="归属部门" min-width="140"><template #default="{ row }">{{ organizationName(row.organizationId) }}</template></ElTableColumn>
          <ElTableColumn label="状态" width="110"><template #default="{ row }">{{ projectStatusLabels[row.status as keyof typeof projectStatusLabels] }}</template></ElTableColumn>
        </ElTable>
      </template>
    </template>
  </section>
</template>
