<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { Building2, CircleDot, FolderKanban, PanelsTopLeft, Search, UserRound } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInput, ElOption, ElSelect, ElTable, ElTableColumn, ElTabPane, ElTabs, ElTag } from 'element-plus'
import type { KnowledgeSpace, ProjectContext, ProjectField, ProjectSummary, ProjectTemplate, ProjectView } from '../../api/projects'
import { canManageProjects, loadProjects, projectActions, projectStatusLabels } from '../../application/projects'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import { confirmAction } from '../primitives/confirm-action'
import ProjectIntake from './ProjectIntake.vue'
import ProjectEditor from './ProjectEditor.vue'
import ProjectContracts from './ProjectContracts.vue'
import ProjectContractSummary from './ProjectContractSummary.vue'
import ProjectExecution from './ProjectExecution.vue'
import ProjectDesignWork from './ProjectDesignWork.vue'
import ProjectMaterials from './ProjectMaterials.vue'
import ProjectRetrospective from './ProjectRetrospective.vue'
import ProjectDiscussion from './ProjectDiscussion.vue'
import './project.css'
import '../primitives/business-records.css'
import InvoiceLinksPanel from '../invoices/InvoiceLinksPanel.vue'

const route = useRoute(), router = useRouter()
const context = shallowRef<ProjectContext>(), templates = shallowRef<ProjectTemplate[]>([]), projects = shallowRef<ProjectSummary[]>([])
const view = shallowRef<ProjectView>(), error = ref(''), loading = ref(false), editing = ref(false)
const query = ref(''), status = ref(''), knowledge = shallowRef<KnowledgeSpace>(), knowledgeError = ref('')
const showUnfilled = ref(false)
const intake = ref<InstanceType<typeof ProjectIntake>>()
const manual = ref(false), receipt = ref(''), receiptProject = ref('')
const intakeAvailable = computed(()=>context.value?.organizations.some(o=>o.canManage && o.canArchiveIntake))
async function switchEntry(value:boolean) {
  if (await mayLeave()) manual.value=value
}
const editor = ref<InstanceType<typeof ProjectEditor>>()
const executionPanel = ref<InstanceType<typeof ProjectExecution>>()
const designPanel = ref<InstanceType<typeof ProjectDesignWork>>()
const designMode = computed(() => route.query.rdRole === 'developer' ? 'developer' : 'architect')
const targetTask = computed(() => typeof route.query.task === 'string' ? route.query.task : undefined)
function projectQuery() {
  const { rdRole, designTool } = route.query
  return rdRole === 'architect' || rdRole === 'developer' ? { rdRole, designTool, step:'design' } : {}
}
const id = computed(() => typeof route.params.id === 'string' ? route.params.id : '')
const archiveContract = computed(() => typeof route.query.archiveContract === 'string' ? route.query.archiveContract : undefined)
const initialSection = computed(() => typeof route.query.section === 'string' ? route.query.section : undefined)
const initialStage = computed(() => typeof route.query.stage === 'string' ? route.query.stage : undefined)
const sections = ['execution', 'design', 'information', 'contracts', 'invoices', 'knowledge', 'retrospective', 'discussion']
const tab = computed({
  get() {
    const step = route.query.step
    if (step === 'invoices' && !viewer.value?.permissions.includes('invoices.read')) return 'execution'
    return typeof step === 'string' && sections.includes(step) ? step : 'execution'
  },
  set(step: string) {
    if (id.value && step !== tab.value) void router.push({
      name: 'project-detail', params: { id: id.value }, query: { ...route.query, step },
    })
  },
})
const isNew = computed(() => route.name === 'project-new')
const title = computed(() => isNew.value ? '新建项目' : view.value?.project.information.name || '项目管理')
const manageable = computed(() => !!viewer.value && canManageProjects(viewer.value) && (isNew.value
  || !!context.value?.organizations.some(o => o.canManage && o.id === view.value?.project.information.organizationId)))
const filtered = computed(() => projects.value.filter(p => p.name.toLowerCase().includes(query.value.toLowerCase()) && (!status.value || p.status === status.value)))
const listDate = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: '2-digit', day: '2-digit' })
function updatedOn(value?: string) {
  const stamp = value ? Date.parse(value) : NaN
  return Number.isFinite(stamp) ? listDate.format(stamp) : ''
}
const fieldGroups = computed(() => {
  const groups = new Map<string, ProjectField[]>()
  const project = view.value?.project
  if (project) {
    for (const field of [...project.template.fields, ...project.information.customFields]) {
      const name = field.group || '项目信息'
      if (!groups.has(name)) groups.set(name, [])
      groups.get(name)!.push(field)
    }
  }
  return [...groups].map(([name, fields]) => ({ name, fields: fields.filter(field => showUnfilled.value
    || project?.information.values[field.code] || view.value?.missingRequired.includes(field.code)) }))
    .filter(group => group.fields.length)
})
const unfilled = computed(() => {
  const project = view.value?.project
  return project ? [...project.template.fields, ...project.information.customFields].filter(field =>
    !project.information.values[field.code] && !view.value?.missingRequired.includes(field.code)).length : 0
})
let sequence = 0
const organizationName = (org: string) => context.value?.organizations.find(o => o.id === org)?.name || org
async function load() {
  const current = ++sequence
  loading.value = true; error.value = ''; view.value = undefined; editing.value = false; knowledge.value = undefined; knowledgeError.value = ''
  showUnfilled.value = false
  try {
    const [ctx, catalog] = await Promise.all([projectActions.context(), projectActions.templates()])
    if (current !== sequence) return
    context.value = ctx; templates.value = catalog
    if (id.value) {
      const result = await projectActions.get(id.value)
      if (current === sequence) {
        view.value = result
        if (tab.value === 'knowledge') await loadKnowledge()
      }
    } else if (!isNew.value) {
      const result = await loadProjects()
      if (current === sequence) projects.value = result
    }
  } catch (failure) { if (current === sequence) error.value = errorMessage(failure) }
  finally { if (current === sequence) loading.value = false }
}
async function saved(result: ProjectView, message = '') {
  receipt.value = message; receiptProject.value = result.project.id
  view.value = result; editing.value = false
  if (isNew.value) await router.replace({ name: 'project-detail', params: { id: result.project.id }, query: {step:message?'information':'execution',...projectQuery()} })
}
async function mayLeave() {
  if (!viewer.value) return true
  if (tab.value === 'design' && designPanel.value && !await designPanel.value.leave()) return false
  if (intake.value && !await intake.value.leave()) return false
  if (editor.value?.busy) return false
  if (!editor.value?.hasChanges) return true
  try { await confirmAction('离开后，本次未保存的项目修改将丢失。', '放弃项目修改', { type: 'warning' }); return true } catch { return false }
}
async function cancel() {
  if (isNew.value) { await router.push({ name: 'projects' }); return }
  if (!await mayLeave()) return
  editing.value = false
}
async function editProject() {
  if (designPanel.value && !await designPanel.value.leave()) return
  if (executionPanel.value && !await executionPanel.value.leave()) return
  editing.value = true
}
async function refreshPage() {
  if (designPanel.value && !await designPanel.value.leave()) return
  if (executionPanel.value && !await executionPanel.value.leave()) return
  await load()
}
async function loadKnowledge() {
  if (!id.value) return
  const current = sequence
  const source = archiveContract.value
  knowledgeError.value = ''
  try {
    const result = await projectActions.knowledge(id.value, source)
    if (source && result.sourceContract?.id !== source) throw new Error('无法核对归档来源，请返回合同重新选择项目')
    if (current === sequence) knowledge.value = result
  } catch (failure) {
    if (current === sequence) { knowledge.value = undefined; knowledgeError.value = errorMessage(failure) }
  }
}
watch([() => route.name, id, archiveContract, initialSection, () => viewer.value?.employeeId,
  () => viewer.value?.permissions.join('|'), () => viewer.value?.globalPermissions.join('|')], load)
watch(tab, value => { if (value === 'knowledge' && view.value) void loadKnowledge() })
function finishArchive(section: string) {
  return router.replace({ name: 'project-detail', params: { id: id.value }, query: { step: 'knowledge', section: section || undefined } })
}
onMounted(load)
onBeforeRouteLeave(mayLeave)
onBeforeRouteUpdate(mayLeave)
</script>

<template>
  <section class="project-page admin-theme" aria-label="项目管理">
    <AdminPageToolbar :title="title" title-id="project-title" :icon="FolderKanban" :count="context && !loading && !id && !isNew ? projects.length : undefined">
      <template #actions>
        <ElButton v-if="id || isNew" @click="router.push({ name: 'projects', query:projectQuery() })">返回项目列表</ElButton>
        <ElButton v-if="id && view && !editing" title="进入项目对话" @click="router.push({name:'general-chat',query:{project:id,fromTab:tab,fromStage:initialStage}})">讨论项目</ElButton>
        <ElButton v-if="!id && !isNew && context?.organizations.some(o => o.canManage)" type="primary" @click="router.push({ name: 'project-new', query:projectQuery() })">新建项目</ElButton>
        <ElButton v-if="id && manageable && !editing" type="primary" @click="editProject">编辑项目</ElButton>
        <ElButton v-if="!isNew && !editing" :loading="loading" @click="refreshPage">刷新</ElButton>
      </template>
    </AdminPageToolbar>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <p v-if="loading" role="status">正在读取项目…</p>
    <template v-else-if="context && !error">
      <div v-if="isNew && intakeAvailable" class="entry-methods" aria-label="项目建档方式">
        <ElButton :type="manual ? 'default':'primary'" :aria-pressed="!manual" @click="switchEntry(false)">资料建档</ElButton>
        <ElButton :type="manual ? 'primary':'default'" :aria-pressed="manual" @click="switchEntry(true)">手工填表</ElButton>
      </div>
      <ProjectIntake v-if="isNew && intakeAvailable && !manual" ref="intake" :templates="templates" :context="context" @saved="saved"/>
      <ProjectEditor v-else-if="isNew || editing" ref="editor" :key="id || 'new'" :templates="templates" :context="context" :existing="view?.project" @saved="saved" @cancel="cancel" />
      <template v-else-if="view">
        <ElAlert v-if="receipt && receiptProject===id" type="success" :title="receipt" @close="receipt = ''"/>
        <dl class="project-overview">
          <div><dt><PanelsTopLeft aria-hidden="true" />项目模板</dt><dd>{{ view.project.template.name }}</dd></div>
          <div><dt><Building2 aria-hidden="true" />归属部门</dt><dd>{{ organizationName(view.project.information.organizationId) }}</dd></div>
          <div><dt><UserRound aria-hidden="true" />项目负责人</dt><dd>{{ view.ownerName || (view.project.information.ownerId === viewer?.employeeId ? viewer.displayName : view.project.information.ownerId) }}</dd></div>
          <div><dt><CircleDot aria-hidden="true" />项目状态</dt><dd><ElTag :type="view.project.information.status === 'ACTIVE' ? 'success' : 'info'" effect="light" size="small">{{ projectStatusLabels[view.project.information.status] }}</ElTag></dd></div>
        </dl>
        <ElTabs v-model="tab" aria-label="项目栏目">
          <ElTabPane label="执行引导" name="execution" lazy>
            <ProjectExecution ref="executionPanel" :key="view.project.id" :project-id="view.project.id" :organization-id="view.project.information.organizationId" :active="tab === 'execution'" :initial-stage="initialStage">
              <template v-if="view.contractSummaries?.length" #contracts>
                <ProjectContractSummary class="project-execution-contract" compact :view="view" :active="tab === 'execution'" @updated="view = $event">
                  <template #heading-actions><ElButton link type="primary" aria-label="查看全部关联合同" @click="tab = 'contracts'">查看全部</ElButton></template>
                </ProjectContractSummary>
              </template>
            </ProjectExecution>
          </ElTabPane>
          <ElTabPane label="设计与任务" name="design" lazy>
            <ProjectDesignWork ref="designPanel" :key="view.project.id" :project-id="view.project.id" :active="tab === 'design'" :initial-mode="designMode" :show-tools="!!route.query.designTool" :initial-task="targetTask" />
          </ElTabPane>
          <ElTabPane label="项目信息" name="information">
            <ElAlert v-if="view.missingRequired.length" type="info" :closable="false" :title="'尚待补充 ' + view.missingRequired.length + ' 个必填项，可继续编辑草稿'" />
            <div class="project-information" :class="{ 'with-contract': view.contractSummaries?.length }">
              <div class="project-information-facts"><header><h2>项目档案</h2>
                <ElButton v-if="unfilled" link :aria-expanded="showUnfilled" @click="showUnfilled = !showUnfilled">{{ showUnfilled ? '收起未填写项' : '查看未填写项（' + unfilled + '）' }}</ElButton>
              </header>
              <section v-for="group in fieldGroups" :key="group.name" class="project-detail-group">
                <h3>{{ group.name }}</h3>
                <dl class="project-facts"><div v-for="field in group.fields" :key="field.code">
                  <dt>{{ field.label }}</dt>
                  <dd :class="{ 'project-unfilled': !view.project.information.values[field.code] }">{{ view.project.information.values[field.code] || (view.missingRequired.includes(field.code) ? '必填 · 待补充' : '未填写') }}</dd>
                </div></dl>
              </section>
              <p v-if="!fieldGroups.length" class="project-candidate-reasons">暂无已填写的项目字段</p>
              </div>
              <ProjectContractSummary v-if="view.contractSummaries?.length" :view="view" :active="tab === 'information'" @updated="view = $event" />
            </div>
          </ElTabPane>
          <ElTabPane label="关联合同" name="contracts" lazy><ProjectContracts :view="view" :active="tab === 'contracts'" :can-manage="manageable" @updated="view = $event" /></ElTabPane>
          <ElTabPane v-if="viewer?.permissions.includes('invoices.read')" label="发票与财务" name="invoices" lazy><InvoiceLinksPanel :project-id="view.project.id" /></ElTabPane>
          <ElTabPane label="项目知识库" name="knowledge">
            <ElButton link type="primary" @click="tab='design'">查看项目技术文档</ElButton>
            <ElAlert v-if="knowledgeError" :title="knowledgeError" type="error" :closable="false" />
            <ProjectMaterials v-if="knowledge" :key="view.project.id" :project-id="view.project.id" :space="knowledge" :can-manage="knowledge.canUpload"
              :initial-section="initialSection" :project-name="view.project.information.name" @archive-ended="finishArchive" />
            <p v-else-if="!knowledgeError" role="status">正在读取项目知识目录…</p>
          </ElTabPane>
          <ElTabPane label="项目复盘" name="retrospective" lazy><ProjectRetrospective :key="view.project.id" :project-id="view.project.id" :can-manage="manageable && !!viewer?.permissions.includes('knowledge.manage')" /></ElTabPane>
          <ElTabPane label="共享讨论" name="discussion" lazy><ProjectDiscussion :key="view.project.id" :project-id="view.project.id" /></ElTabPane>
        </ElTabs>
      </template>
      <template v-else>
        <div class="project-list-panel business-record-viewport"><div class="project-filters"><ElInput v-model="query" placeholder="搜索项目名称" aria-label="搜索项目" :prefix-icon="Search" clearable />
          <ElSelect v-model="status" clearable placeholder="全部状态" aria-label="项目状态" popper-class="admin-theme admin-select-menu">
            <ElOption v-for="(label, value) in projectStatusLabels" :key="value" :value="value" :label="label" /></ElSelect></div>
        <ElTable class="admin-table business-record-table" :data="filtered" row-key="id" :empty-text="query || status ? '没有符合筛选条件的项目' : '暂无可访问的项目'">
          <ElTableColumn label="项目名称" class-name="record-title" min-width="200"><template #default="{ row }"><div class="project-list-name">
            <span class="project-list-icon"><FolderKanban :size="18" aria-hidden="true" /></span><div>
              <ElButton link type="primary" @click="router.push({ name: 'project-detail', params: { id: row.id }, query:projectQuery() })">{{ row.name }}</ElButton>
              <small v-if="updatedOn(row.updatedAt)">更新于 {{ updatedOn(row.updatedAt) }}</small>
            </div></div></template></ElTableColumn>
          <ElTableColumn label="模板" class-name="record-field project-template-cell" min-width="160"><template #default="{ row }">{{ templates.find(t => t.id === row.templateId)?.name || row.templateId }}</template></ElTableColumn>
          <ElTableColumn label="归属部门" class-name="record-field project-org-cell" min-width="140"><template #default="{ row }">{{ organizationName(row.organizationId) }}</template></ElTableColumn>
          <ElTableColumn label="状态" class-name="project-status-cell" width="95"><template #default="{ row }"><ElTag :type="row.status === 'ACTIVE' ? 'success' : 'info'" size="small" effect="light">{{ projectStatusLabels[row.status as keyof typeof projectStatusLabels] }}</ElTag></template></ElTableColumn>
        </ElTable></div>
      </template>
    </template>
  </section>
</template>
