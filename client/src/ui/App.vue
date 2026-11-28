<script setup lang="ts">
import AdminDialog from './primitives/AdminDialog.vue'
import { computed, nextTick, onMounted, onBeforeUnmount, provide, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { ArrowUpRight, ChevronRight, ChevronsUpDown, ContactRound, Files, ListTodo, LogOut,
  MessagesSquare, Network, Orbit, PanelLeft, PanelsTopLeft, ShieldCheck, SlidersHorizontal, UserRound, UsersRound, FolderKanban, History, X } from 'lucide-vue-next'
import { ElButton, ElConfigProvider, ElDropdown, ElDropdownItem, ElDropdownMenu } from 'element-plus'
import { interfaceLocale } from './locale'
import { canManageAccess } from '../application/access'
import { contractLocation } from '../application/contract-workspace'
import { hasContractLedgerActions } from '../application/contract-intake'
import { crmContext, refreshCrmContext } from '../application/crm'
import { canBrowsePeople } from '../application/directory'
import { canManageModels } from '../application/models'
import { canBrowseOrganizations } from '../application/organizations'
import { signOut, viewer, refreshSession } from '../application/session'
import {warmSpeechLexicon} from '../application/speech-lexicon'
import { canReadProjects } from '../application/projects'
import {canReadInvoices} from '../application/invoices'
import Breadcrumbs from './Breadcrumbs.vue'
import { workspaceSlotsKey } from './workspace-slots'
import RecentConversations from './RecentConversations.vue'
import { useSidebarWidth } from './use-sidebar-width'
import './workspace-reference.css'

const route = useRoute()
const router = useRouter()
const actions = ref<HTMLElement>()
const originalVisible = ref(false)
const originalOverlay = ref(false)
const desktopCollapsed = ref(false), mobileNavigation = ref(false)
const navToggle = ref<HTMLButtonElement>(), navClose = ref<HTMLButtonElement>()
const newConversation = ref(0)
const sidebarSize = useSidebarWidth()
const smallWindow = computed(() => sidebarSize.viewport.value <= 650)
const sidebarVisible = computed(() => smallWindow.value ? mobileNavigation.value : !desktopCollapsed.value)
async function toggleNavigation() {
  if (!smallWindow.value) { desktopCollapsed.value = !desktopCollapsed.value; return }
  mobileNavigation.value = !mobileNavigation.value
  await nextTick()
  if (mobileNavigation.value) navClose.value?.focus()
  else navToggle.value?.focus()
}
watch(smallWindow, () => { mobileNavigation.value = false })
const accountInfo = ref(false)
const refreshPermissions = () => { void refreshSession().catch(() => {}) }
onMounted(() => window.addEventListener('focus',refreshPermissions))
onBeforeUnmount(() => window.removeEventListener('focus',refreshPermissions))
provide(workspaceSlotsKey, { actions, originalVisible, originalOverlay, newConversation })
const canAccessContracts = computed(() => !!viewer.value && hasContractLedgerActions(viewer.value))
const inOrganization = computed(() => route.path.startsWith('/organization/'))
const conversationMode = computed(() => ['general-chat', 'contract-conversation', 'contract-follow-up-chat', 'conversation-history'].includes(String(route.name)))
const crmVisible = computed(() => Boolean(crmContext.value?.readableOrganizations.length
  || crmContext.value?.canConfigure || crmContext.value?.canManageUnitNatures))
const directoryVisible = computed(() => !!viewer.value && canBrowsePeople(viewer.value))
const businessHome = computed(() => ({ name: directoryVisible.value ? 'people' : crmVisible.value ? 'crm-customers' : 'my-tasks' }))
const lastChat = ref(''), lastBusiness = ref('')
watch(() => viewer.value?.employeeId, () => {lastChat.value='';lastBusiness.value=''}, {flush:'sync'})
watch(() => route.fullPath, path => {
  if(!viewer.value || !route.name || ['login','restricted'].includes(String(route.name)))return
  if(conversationMode.value)lastChat.value=path
  else if(!String(route.name).endsWith('-new'))lastBusiness.value=path
}, {immediate:true})
const chatModeTarget = computed(() => conversationMode.value ? route.fullPath : lastChat.value || {name:'general-chat'})
const businessModeTarget = computed(() => route.name === 'contract-conversation'
  ? contractLocation('ledger', { ...route.query, draft: String(route.params.draftId ?? '') })
  : lastBusiness.value || businessHome.value)
const contractListTarget = computed(() => ({ name: 'contract-intake', query: { view: 'ledger', scope: 'list' } }))
const mode = computed(() => conversationMode.value && originalVisible.value ? 'review' : 'focus')
const navigation = computed(() => {
  const account = viewer.value
  if (!account) return []
  return [
    { label: '日常业务', items: [
      { name: 'projects', label: '项目管理', icon: FolderKanban, visible: canReadProjects(account), path: '/projects' },
      { name: 'my-tasks', label: '我的待办', icon: ListTodo, visible: true, path: '/tasks/' },
      { name: 'workplace-directory', label: '工作通讯录', icon: ContactRound, visible: true, path: '/workplace-directory' },
      { name: 'crm-customers', label: '客户管理', icon: UsersRound, visible: crmVisible.value, path: '/crm/' },
      { name: 'contract-intake', label: '合同台账', icon: Files, visible: canAccessContracts.value, path: '/contracts/', query: { view: 'ledger' } },
      {name:'invoices',label:'发票与财务资料',icon:Files,visible:canReadInvoices(account),path:'/invoices'},
    ] },
    { label: '企业管理', items: [
      { name: 'people', label: '组织与人员', icon: Network, visible: directoryVisible.value, path: '/organization/' },
      { name: 'access', label: '权限配置', icon: ShieldCheck, visible: canManageAccess(account), path: '/access' },
      { name: 'model-configuration', label: '系统配置', icon: SlidersHorizontal, visible: canManageModels(account), path: '/infrastructure/' },
    ] },
  ].map(group => ({ ...group, items: group.items.filter(item => item.visible) })).filter(group => group.items.length)
})

watch(viewer, account => { if (!account) void router.replace({ name: 'login' }) })
watch(()=>viewer.value?.employeeId,id=>{if(id)void warmSpeechLexicon().catch(()=>{})},{immediate:true})
watch(viewer, account => { if (account) void refreshCrmContext().catch(() => undefined) }, { immediate: true })
watch(() => route.fullPath, () => { mobileNavigation.value = false })
async function createConversation() {
  mobileNavigation.value = false
  if (route.name === 'general-chat') { newConversation.value++; return }
  await router.push({ name: 'general-chat' })
}
async function logout() {
  try { await signOut() } catch { /* Session state is cleared by signOut. */ }
}
function accountCommand(command: string) {
  if (command === 'info') accountInfo.value = true
  if (command === 'logout') void logout()
}
</script>

<template>
  <ElConfigProvider :locale="interfaceLocale">
  <RouterView v-if="!viewer || route.name === 'login'" />
  <div v-else class="workspace mw-shell" :data-layout="mode"
    :style="{ '--mw-sidebar-width': sidebarSize.width.value + 'px' }"
    :class="{ 'nav-collapsed': smallWindow ? mobileNavigation : desktopCollapsed, 'has-original': originalVisible && conversationMode, 'is-resizing-sidebar': sidebarSize.dragging.value }">
    <button v-if="mobileNavigation" class="mw-nav-backdrop" type="button" tabindex="-1" aria-label="收起导航" @click="toggleNavigation" />
    <aside id="workspace-navigation" class="mw-sidebar" aria-label="一级导航" :inert="originalOverlay"
      @keydown.esc="mobileNavigation && toggleNavigation()">
      <button v-if="mobileNavigation" ref="navClose" type="button" class="mw-close-navigation" aria-label="关闭侧栏" @click="toggleNavigation"><X aria-hidden="true" /></button>
      <RouterLink :to="businessHome" class="mw-brand" aria-label="脉络工作台">
        <span class="mw-emblem"><Orbit aria-hidden="true" /></span><strong>脉络</strong><span class="mw-edition">工作空间</span>
      </RouterLink>
      <div class="mw-mode" aria-label="工作区">
        <RouterLink :to="chatModeTarget"
          class="mw-mode-link" :aria-pressed="conversationMode"><MessagesSquare aria-hidden="true" /><span>对话</span></RouterLink>
        <RouterLink :to="businessModeTarget" class="mw-mode-link" :aria-pressed="!conversationMode">
          <PanelsTopLeft aria-hidden="true" /><span>业务</span>
        </RouterLink>
      </div>
      <div v-show="conversationMode" class="mw-chat-nav">
        <RecentConversations v-if="conversationMode" @create="createConversation">
        <div class="mw-side-links">
          <RouterLink :to="{ name: 'general-chat', query: { manage: '1' } }" :aria-current="route.query.manage === '1' ? 'page' : 'false'" @click="mobileNavigation = false"><History aria-hidden="true" />会话管理<ArrowUpRight aria-hidden="true" /></RouterLink>
        </div>
        </RecentConversations>
      </div>
      <div v-show="!conversationMode" class="mw-business-nav">
        <template v-for="group in navigation" :key="group.label">
          <div class="mw-nav-caption">{{ group.label }}</div>
          <RouterLink v-for="item in group.items" :key="item.label" :to="item.name === 'contract-intake' ? contractListTarget : { name: item.name, query: item.query }"
            :aria-label="item.label" :title="item.label" :class="{ 'is-current': route.path.startsWith(item.path) }"
            :aria-current="route.path.startsWith(item.path) ? 'page' : 'false'">
            <component :is="item.icon" aria-hidden="true" /><span>{{ item.label }}</span>
          </RouterLink>
        </template>
      </div>
      <div class="mw-sidebar-bottom">
        <ElDropdown trigger="click" placement="top-start" popper-class="admin-theme admin-account-menu" @command="accountCommand">
          <button class="mw-account" type="button" :aria-label="viewer.displayName + '，账号菜单'">
            <span class="mw-avatar">{{ Array.from(viewer.displayName)[0] }}</span>
            <span>{{ viewer.displayName }}<small>已登录</small></span><ChevronsUpDown aria-hidden="true" />
          </button>
          <template #dropdown><ElDropdownMenu>
            <ElDropdownItem command="info" class="account-menu-info" :icon="UserRound">账号信息</ElDropdownItem>
            <ElDropdownItem command="logout" class="account-menu-logout" :icon="LogOut">退出登录</ElDropdownItem>
          </ElDropdownMenu></template>
        </ElDropdown>
      </div>
      <div class="mw-sidebar-resizer" role="separator" tabindex="0" aria-label="调整侧栏宽度" aria-orientation="vertical"
        aria-controls="workspace-navigation" :aria-valuemin="sidebarSize.minimum" :aria-valuemax="sidebarSize.maxWidth.value" :aria-valuenow="sidebarSize.width.value"
        title="拖动调整侧栏宽度，双击恢复默认" @pointerdown="sidebarSize.down" @pointermove="sidebarSize.move"
        @pointerup="sidebarSize.finish" @pointercancel="sidebarSize.finish" @lostpointercapture="sidebarSize.finish"
        @keydown="sidebarSize.keyboard" @dblclick="sidebarSize.reset" />
    </aside>
    <div class="workspace-main mw-main" :inert="mobileNavigation">
      <header class="mw-location" :inert="originalOverlay">
        <button ref="navToggle" type="button" class="mw-icon-button" aria-label="展开或收起侧栏" aria-controls="workspace-navigation"
          :aria-expanded="sidebarVisible" @click="toggleNavigation"><PanelLeft aria-hidden="true" /></button>
        <div v-if="route.name === 'contract-intake'" class="mw-breadcrumb">
          <span>合同</span><ChevronRight aria-hidden="true" /><strong>{{ route.query.draft && route.query.scope !== 'list' ? '合同录入' : '合同台账' }}</strong>
        </div>
        <Breadcrumbs v-else />
        <div ref="actions" class="mw-top-actions" />
      </header>
      <nav v-if="inOrganization" class="mw-business-tabs" aria-label="组织管理栏目">
        <RouterLink v-if="canBrowseOrganizations(viewer)" :to="{ name: 'organization-structure' }" active-class="is-active">组织架构</RouterLink>
        <RouterLink :to="{ name: 'people' }" active-class="is-active" :class="{ 'is-active': route.name === 'appointment-new' }">员工管理</RouterLink>
        <RouterLink v-if="canBrowseOrganizations(viewer)" :to="{ name: 'positions' }" active-class="is-active">岗位管理</RouterLink>
        <RouterLink v-if="canBrowseOrganizations(viewer)" :to="{ name: 'appointment-records' }" active-class="is-active">任职记录</RouterLink>
      </nav>
      <main class="workspace-body"><RouterView /></main>
    </div>
  </div>
  <AdminDialog v-if="viewer" v-model="accountInfo" title="账号信息" width="min(370px, calc(100% - 32px))" class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" append-to-body align-center>
    <dl class="workspace-account-facts"><div><dt>姓名</dt><dd>{{ viewer.displayName }}</dd></div><div><dt>登录状态</dt><dd>已登录</dd></div><div><dt>当前权限</dt><dd>{{ viewer.permissions.length }} 项，由服务器按当前授权裁决</dd></div></dl>
    <template #footer><ElButton type="primary" @click="accountInfo = false">关闭</ElButton></template>
  </AdminDialog>
  </ElConfigProvider>
</template>
