import { Calendar, ChatDotRound, Connection, Cpu, Document, List, Lock, OfficeBuilding, Postcard, User, UserFilled } from '@element-plus/icons-vue'
import type { Component } from 'vue'
import { createRouter, createWebHashHistory, RouterView } from 'vue-router'
import type { Viewer } from './api/contracts'
import { canManageAccess } from './application/access'
import { hasContractLedgerActions } from './application/contract-intake'
import { crmContext, refreshCrmContext } from './application/crm'
import { canBrowsePeople, canManageDirectory } from './application/directory'
import { canManageModels } from './application/models'
import { canBrowseOrganizations } from './application/organizations'
import { viewer } from './application/session'
import { canReadProjects, canManageProjects } from './application/projects'
import {canReadInvoices,canManageInvoices} from './application/invoices'
import { canReconcile } from './application/finance'

declare module 'vue-router' {
  interface RouteMeta {
    label?: string
    icon?: Component
    breadcrumbLink?: string
    access?: 'directory' | 'manage' | 'organization' | 'permissions' | 'contract-intake' | 'models' | 'projects' | 'invoices' | 'finance'
  }
}

export const businessHome = { name: 'position-workbench' }

export async function landingRoute(account: Viewer, returnTo?: unknown) {
  if (typeof returnTo === 'string' && /^\/(?!\/)/.test(returnTo) && !returnTo.includes('\\')) {
    const target = router.resolve(returnTo)
    if (target.name && target.name !== 'login') return target.fullPath
  }
  if (canBrowsePeople(account) || hasContractLedgerActions(account) || canManageAccess(account)
      || canManageModels(account) || canReconcile(account) || canReadInvoices(account) || canReadProjects(account))
    return businessHome
  const context = crmContext.value ?? await refreshCrmContext().catch(() => undefined)
  return context?.readableOrganizations.length || context?.canManageUnitNatures ? businessHome : {name:'general-chat'}
}

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', redirect: businessHome },
    { path: '/login', name: 'login', component: () => import('./ui/LoginPage.vue') },
    { path: '/restricted', name: 'restricted', meta: { label: '访问受限', icon: Lock }, component: () => import('./ui/RestrictedPage.vue') },
    { path: '/chat/:id?', name: 'general-chat', meta: { label: '普通对话', icon: ChatDotRound }, component: () => import('./ui/GeneralChatPage.vue') },
    { path: '/chat/projects/:id/stages/:stageId', name: 'project-stage-chat', meta: { label: '阶段办理对话', icon: ChatDotRound, access: 'projects' }, component: () => import('./ui/projects/ProjectStageChat.vue') },
    { path: '/chat/projects/:id/design', name: 'project-design-chat', meta: { label: '方案设计对话', icon: ChatDotRound, access: 'projects' }, component: () => import('./ui/projects/ProjectDesignChat.vue') },
    { path: '/chat/contracts/:draftId?', name: 'contract-conversation', meta: { label: '合同对话', icon: ChatDotRound, access: 'contract-intake' }, component: () => import('./ui/contract-intake/ContractIntakePage.vue') },
    { path: '/chat/contracts/:contractId/follow-up', name: 'contract-follow-up-chat', meta: { label: '合同对话', icon: ChatDotRound, access: 'contract-intake' }, component: () => import('./ui/contract-intake/ContractFollowUpPage.vue') },
    { path: '/history', name: 'conversation-history', redirect: { name: 'general-chat', query: { manage: '1' } } },
    { path: '/projects', name: 'projects', meta: { label: '项目管理', access: 'projects' }, component: () => import('./ui/projects/ProjectPage.vue') },
    { path: '/projects/new', name: 'project-new', meta: { label: '新建项目', access: 'projects' }, component: () => import('./ui/projects/ProjectPage.vue') },
    { path: '/projects/:id', name: 'project-detail', meta: { label: '项目详情', access: 'projects' }, component: () => import('./ui/projects/ProjectPage.vue') },
    {path:'/invoices',name:'invoices',meta:{label:'发票台账',access:'invoices'},component:()=>import('./ui/invoices/InvoicePage.vue')},
    {path:'/invoices/:id',name:'invoice-detail',meta:{label:'发票详情',access:'invoices'},component:()=>import('./ui/invoices/InvoicePage.vue')},
    {path:'/finance/funds',name:'finance-funds',meta:{label:'资金流水与核销',access:'finance'},component:()=>import('./ui/finance/FinancePage.vue')},
    {path:'/finance/funds/:id',name:'finance-flow',meta:{label:'流水详情',access:'finance'},component:()=>import('./ui/finance/FinancePage.vue')},
    { path: '/meetings', name: 'meetings', meta: { label: '智能会议', icon: Calendar }, component: () => import('./ui/meetings/MeetingList.vue') },
    { path: '/meetings/:id', name: 'meeting-detail', props: true, meta: { label: '会议详情', icon: Calendar }, component: () => import('./ui/meetings/MeetingDetail.vue') },
    { path: '/tasks/mine', name: 'my-tasks', meta: { label: '我的待办', icon: List }, component: () => import('./ui/MyTaskPage.vue') },
    { path: '/me/approvals', name: 'my-approvals', meta: { label: '办公与审批', icon: Document }, component: () => import('./ui/office/ApprovalPage.vue') },
    { path: '/me/projects', name: 'my-projects', meta: { label: '我的项目' }, component: () => import('./ui/projects/MyProjects.vue') },
    { path: '/me/work-records', name: 'my-work-records', meta: { label: '我的工作记录' }, component: () => import('./ui/MyWorkRecords.vue') },
    { path: '/me/model-usage', name: 'my-model-usage', meta: { label: '我的模型用量' }, component: () => import('./ui/MyModelUsage.vue') },
    { path: '/my-workbench', name: 'position-workbench', meta: { label: '我的岗位工作台', icon: Postcard }, component: () => import('./ui/positions/MyPositionWorkbench.vue') },
    { path: '/market/follow-ups', name: 'market-follow-ups', meta: { label: '客户跟进', icon: List }, component: () => import('./ui/crm/MyMarketFollowUps.vue') },
    { path: '/workplace-directory', name: 'workplace-directory', meta: { label: '工作通讯录', icon: Postcard },
      component: () => import('./ui/WorkplaceDirectoryPage.vue') },
    { path: '/tasks/mine/:taskId', name: 'my-task-detail', props: true, meta: { label: '待办详情', icon: List }, component: () => import('./ui/MyTaskPage.vue') },
    { path: '/access', name: 'access', meta: { label: '权限配置', icon: Lock, access: 'permissions' },
      component: () => import('./ui/access/AccessPage.vue') },
    { path: '/contracts/intake', name: 'contract-intake', meta: { label: '合同管理', icon: Document, access: 'contract-intake' },
      component: () => import('./ui/contract-intake/ContractIntakePage.vue') },
    { path: '/management', component: RouterView, meta: { label: '企业管理', access: 'models' }, children: [
      { path: 'usage', name: 'company-model-usage', meta: { label: '用量与费用', icon: Cpu },
        component: () => import('./ui/CompanyModelUsagePage.vue') },
      { path: '', redirect: { name: 'company-model-usage' } },
    ] },
    { path: '/infrastructure', component: RouterView, meta: { label: '系统配置', icon: Cpu, access: 'models' },
      children: [
        { path: '', redirect: { name: 'model-configuration' } },
        { path: 'models', name: 'model-configuration', meta: { label: '大模型配置', icon: Cpu },
          component: () => import('./ui/ModelConfigurationPage.vue') },
        { path: 'company-usage', redirect: { name: 'company-model-usage' } },
        { path: 'meeting-budget', name: 'meeting-budget-settings', meta: { label: '会议额度', icon: Cpu },
          component: () => import('./ui/meetings/MeetingBudgetPage.vue') },
        { path: 'speech', name: 'speech-configuration', meta: { label: '语音配置', icon: Cpu },
          component: () => import('./ui/SpeechConfigurationPage.vue') },
      ] },
    {
      path: '/crm/customers', component: RouterView,
      meta: { label: '客户管理', icon: UserFilled, breadcrumbLink: '/crm/customers' },
      children: [
        { path: '', name: 'crm-customers', component: () => import('./ui/crm/CustomerPage.vue') },
        { path: 'interviews', name: 'crm-interviews', meta: { label: '客户访谈', icon: Document },
          component: () => import('./ui/crm/InterviewWorkbench.vue') },
        { path: 'people/new', name: 'crm-person-new', meta: { label: '自然人建档', icon: User },
          component: () => import('./ui/crm/CustomerPersonPage.vue') },
        { path: 'people/:personId', name: 'crm-person', props: true, meta: { label: '自然人客户', icon: User },
          component: () => import('./ui/crm/CustomerPersonPage.vue') },
        { path: ':personId/interviews/:interviewId', name: 'crm-interview-detail', props: true, meta: { label: '访谈记录', icon: Document },
          component: () => import('./ui/crm/CustomerInterviewPage.vue') },
        { path: ':personId/feedback/:entryId?', redirect: to => ({
          name: 'crm-person', params: { personId: to.params.personId }, query: { section: 'attributes' },
        }) },
      ],
    },
    {
      path: '/organization', component: RouterView,
      meta: { label: '组织与人员', icon: Connection, breadcrumbLink: '/organization', access: 'directory' },
      children: [
        { path: '', redirect: { name: 'people' } },
        {
          path: 'structure', name: 'organization-structure', meta: { label: '组织架构', icon: OfficeBuilding, access: 'organization' },
          component: () => import('./ui/organizations/OrganizationPage.vue'),
        },
        {
          path: 'people', component: RouterView, meta: { label: '员工管理', icon: User, breadcrumbLink: '/organization/people' },
          children: [
            { path: '', name: 'people', component: () => import('./ui/EmployeeList.vue') },
            { path: 'appointments/new', name: 'appointment-new', meta: { label: '新增任职', icon: Calendar, access: 'manage' },
              component: () => import('./ui/NewAppointment.vue') },
          ],
        },
        {
          path: 'positions', name: 'positions', meta: { label: '岗位管理', icon: Postcard, access: 'organization' },
          component: () => import('./ui/positions/PositionPage.vue'),
        },
        {
          path: 'appointments', name: 'appointment-records', meta: { label: '任职记录', icon: Calendar, access: 'organization' },
          component: () => import('./ui/appointments/AppointmentRecords.vue'),
        },
      ],
    },
    { path: '/:pathMatch(.*)*', redirect: businessHome },
  ],
})

router.beforeEach(to => {
  const account = viewer.value
  if (to.name === 'login') return account ? landingRoute(account,to.query.returnTo) : true
  if (!account) return { name:'login', query:to.redirectedFrom ? {} : {returnTo:to.fullPath} }
  if (to.name === 'crm-customers' && to.query.activity === 'interviews') return {name:'crm-interviews'}
  if (to.name === 'contract-intake' && to.query.view === 'agent') return {
    name: 'contract-conversation', params: { draftId: String(to.query.draft ?? to.query.contract ?? '') },
    query: { ...to.query, view: undefined, draft: undefined, scope: undefined, detail: undefined },
  }
  if (to.name === 'project-detail' && to.query.step === 'design') {
    const {step, ...query} = to.query
    return {name:'project-design-chat', params:{id:to.params.id}, query}
  }
  if (to.meta.access === 'projects' && !canReadProjects(account)) return { name: 'general-chat' }
  if(to.meta.access==='invoices'&&!canReadInvoices(account))return {name:'general-chat'}
  if(to.meta.access==='finance'&&!canReconcile(account))return {name:'general-chat'}
  if(to.name==='invoice-detail'&&to.params.id==='new'&&!canManageInvoices(account))return {name:'invoices'}
  if (to.name === 'project-new' && !canManageProjects(account)) return { name: 'projects' }
  if (to.meta.access === 'directory' && !canBrowsePeople(account)) return landingRoute(account)
  if (to.meta.access === 'manage' && !canManageDirectory(account)) return { name: 'people' }
  if (to.meta.access === 'organization' && !canBrowseOrganizations(account)) return { name: 'people' }
  if (to.meta.access === 'permissions' && !canManageAccess(account)) return landingRoute(account)
  if (to.meta.access === 'contract-intake' && !hasContractLedgerActions(account)) return landingRoute(account)
  if (to.meta.access === 'models' && !canManageModels(account)) return landingRoute(account)
  return true
})
