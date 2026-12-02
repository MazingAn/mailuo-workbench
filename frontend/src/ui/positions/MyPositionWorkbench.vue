<script setup lang="ts">
import { computed, ref, shallowRef, watch, onBeforeUnmount } from 'vue'
import { ArrowRight, ChevronDown, Inbox, Network, RefreshCw } from 'lucide-vue-next'
import { ElAlert, ElButton } from 'element-plus'
import type { PositionBoard } from '../../api/position-workbench'
import { errorMessage } from '../../api/workstation'
import { positionWorkbench } from '../../application/position-workbench'
import { viewer } from '../../application/session'
import EmployeeMeetingNotices from './EmployeeMeetingNotices.vue'
import { componentAction, componentIcon, orderedSections } from './workbench-presentation'

const boards = shallowRef<PositionBoard[]>([]), id = ref(''), loading = ref(true), error = ref('')
const current = computed(() => boards.value.find(b => (b.positionId ?? '') === id.value))
const groups = computed(() => orderedSections(current.value?.components ?? []))
const primary = computed(() => groups.value.find(group=>!group.tools)?.cards[0]?.id)
const toolsControl = computed(() => groups.value.filter(group=>group.tools).map(group=>'board-tools-'+group.cards[0].id).join(' '))
const toolsOpen = ref(true)
watch(id, () => { toolsOpen.value = true })
let loadId = 0
async function load() {
  const ticket = ++loadId
  loading.value = true; error.value = ''
  try {
    const result = await positionWorkbench.mine()
    if (ticket !== loadId) return
    boards.value = result
    if (!current.value) id.value = result[0]?.positionId ?? ''
  } catch (failure) {
    if (ticket === loadId) { boards.value = []; error.value = errorMessage(failure) }
  } finally { if (ticket === loadId) loading.value = false }
}
watch(() => viewer.value?.employeeId, employee => {
  ++loadId
  boards.value = []; id.value = ''; error.value = ''
  if (employee) void load()
}, {immediate:true})
onBeforeUnmount(() => { ++loadId })
</script>

<template>
  <section class="position-board admin-theme" aria-labelledby="my-position-heading">
    <header class="board-heading">
      <h1 id="my-position-heading" aria-label="我的岗位工作台">岗位工作台</h1>
      <div v-if="current" class="board-identity" :title="(current.configured ? '已配置模板 · ' : '默认模板 · ')+current.templateName">
        <Network aria-hidden="true" />
        <select v-if="boards.length>1" v-model="id" aria-label="当前岗位">
          <option v-for="b in boards" :key="b.positionId || ''" :value="b.positionId || ''">{{[b.departmentName,b.positionName].filter(Boolean).join(' · ')}}</option>
        </select>
        <strong v-else>{{[current.departmentName,current.positionName].filter(Boolean).join(' · ')}}</strong>
        <ChevronDown v-if="boards.length>1" aria-hidden="true" />
      </div>
      <ElButton class="board-refresh" :loading="loading" aria-label="刷新工作台" title="刷新工作台" @click="load">
        <RefreshCw v-if="!loading" aria-hidden="true" :size="16" />
      </ElButton>
    </header>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <p v-else-if="loading" class="board-state" role="status">正在核对当前任职和业务权限…</p>
    <template v-else-if="current">
      <p v-if="!current.positionId" class="board-state">当前没有有效岗位任职，可使用以下基础入口。</p>
      <nav v-if="current.employeeTools?.length" class="personal-links" aria-label="员工日常办公">
        <RouterLink v-for="tool in current.employeeTools" :key="tool.id" :to="{name:tool.route}" :title="tool.description">
          <component :is="componentIcon(tool.id)" aria-hidden="true" />{{ tool.label }}
        </RouterLink>
      </nav>
      <EmployeeMeetingNotices />
      <nav v-if="groups.length" class="board-cards" aria-label="岗位业务组件">
        <section v-for="group in groups" :key="group.cards[0].id" :class="['board-group',group.tools?'board-tools':'board-business']" :aria-label="group.tools?'常用工具':'业务组件'">
          <h2 v-if="group.tools && group===groups.find(section=>section.tools)"><button type="button" :aria-controls="toolsControl" :aria-expanded="toolsOpen" @click="toolsOpen=!toolsOpen">
            <ChevronDown :class="{collapsed:!toolsOpen}" aria-hidden="true" />常用工具
          </button></h2>
          <div v-show="!group.tools || toolsOpen" :id="group.tools?'board-tools-'+group.cards[0].id:undefined" class="board-list">
            <RouterLink v-for="c in group.cards" :key="c.id" :to="{name:c.route,query:c.query}" :aria-label="c.label"
              :class="{'primary-action':c.id===primary}">
              <span class="board-icon"><component :is="componentIcon(c.id)" aria-hidden="true" /></span>
              <strong>{{componentAction(c)}}</strong><span class="board-note">{{c.description}}</span>
              <ArrowRight class="board-arrow" aria-hidden="true" />
            </RouterLink>
          </div>
        </section>
      </nav>
      <div v-else class="board-empty"><Inbox aria-hidden="true" /><strong>当前岗位没有可用组件</strong><p>可联系管理员核对岗位配置和业务权限。</p></div>
    </template>
  </section>
</template>

<style scoped>
.personal-links {display:flex;flex-wrap:wrap;gap:6px 16px;margin:0 0 20px;padding:0 0 14px;border-bottom:1px solid var(--mw-line)}
.personal-links a {display:inline-flex;align-items:center;gap:7px;min-height:34px;padding:2px 5px;color:var(--mw-ink);text-decoration:none;border-radius:5px;font-size:14px}
.personal-links a:hover,.personal-links a:focus-visible {color:var(--board-blue);background:var(--board-tint)}
.personal-links svg {width:17px;height:17px}
.position-board {--board-blue:var(--action-accent,light-dark(#2459ea,#91b1ff));--board-tint:light-dark(#eef3ff,#243149);--board-hover:light-dark(#f0f3f8,#29303b);container:board / inline-size;box-sizing:border-box;max-width:1480px;margin:auto;padding:clamp(22px,2.3vw,36px) 0 30px;color:var(--mw-ink)}
.board-heading,.board-identity,.board-icon,.board-tools h2 button,.board-empty {display:flex;align-items:center}
.board-heading {flex-wrap:wrap;gap:12px clamp(18px,2.6vw,46px);margin-bottom:clamp(26px,3vw,49px)}
.board-heading h1 {margin:0;font-size:clamp(25px,2.25vw,37px);line-height:1.2;letter-spacing:-.025em}
.board-identity {position:relative;max-width:100%;min-width:0;gap:10px;padding:8px 12px;border:1px solid var(--mw-line);background:var(--mw-surface);border-radius:6px;font-size:clamp(14px,1.15vw,20px)}
.board-identity strong {font-weight:550;overflow-wrap:anywhere}.board-identity svg {flex:none;width:18px;height:18px}
.board-identity:has(select) {padding-block:0}.board-identity select {appearance:none;max-width:100%;min-width:0;color:inherit;background:transparent;border:0;cursor:pointer;padding:8px 23px 8px 0;font:inherit;font-weight:550}
.board-identity select+svg {pointer-events:none;position:absolute;right:11px;width:14px}
.board-identity:focus-within {outline:2px solid var(--board-blue);outline-offset:2px}.board-identity select:focus-visible {outline:0}
.board-heading .board-refresh {margin-inline-start:auto;width:32px;height:32px;padding:0}
.board-state {margin:12px 0;color:var(--mw-secondary)}.board-empty {flex-direction:column;gap:9px;padding:34px 18px;background:var(--board-hover);border-radius:8px;text-align:center}.board-empty p {margin:0;color:var(--mw-secondary)}
.board-group+.board-group {margin-top:clamp(19px,2.7vw,43px)}
.board-group h2 {margin:0;font-size:clamp(17px,1.45vw,24px)}
.board-tools h2 button {font:inherit;font-weight:600;gap:10px;padding:0 3px 13px;background:transparent;border:0;color:inherit;cursor:pointer}
.board-tools h2 svg {width:18px;height:18px}.board-tools h2 .collapsed {transform:rotate(-90deg)}
.board-list {display:grid;gap:0;border-block-end:1px solid var(--mw-line)}
.board-list a {box-sizing:border-box;min-width:0;display:grid;grid-template-columns:auto minmax(123px,.48fr) minmax(0,1.8fr) auto;align-items:center;gap:clamp(13px,1.7vw,28px);min-height:clamp(77px,6.5vw,109px);padding:clamp(10px,1vw,15px) clamp(13px,1.7vw,28px);color:inherit;text-decoration:none;border:1px solid transparent;border-top-color:var(--mw-line)}
.board-list a.primary-action {border:2px solid var(--board-blue);border-radius:8px;background:var(--board-tint);margin-bottom:clamp(10px,1.4vw,23px)}
.board-list a:hover {background:var(--board-hover);border-color:transparent;border-radius:7px}.board-list a.primary-action:hover {border-color:var(--board-blue);background:var(--board-tint)}
.board-list a:focus-visible,.board-tools h2 button:focus-visible {outline:2px solid var(--board-blue);outline-offset:-2px;border-radius:6px}
.board-icon {width:clamp(39px,4.2vw,68px);aspect-ratio:1;justify-content:center;background:var(--board-hover);border-radius:12px}
.primary-action .board-icon {color:var(--board-blue);background:light-dark(#e3ebff,#2c3c5a)}
.board-icon svg {width:53%;height:53%;stroke-width:1.65}.board-list strong {font-size:clamp(16px,1.48vw,24px);line-height:1.35}
.board-note {border-inline-start:1px solid var(--mw-line);padding-inline-start:clamp(16px,1.8vw,30px);font-size:clamp(13px,1.2vw,20px);line-height:1.55;color:var(--mw-secondary)}
.board-arrow {width:clamp(18px,1.65vw,26px);height:auto}.board-tools .board-icon {width:clamp(35px,3.7vw,60px)}.board-tools .board-list a {min-height:clamp(60px,5.1vw,83px)}
@container board (max-width:670px) {.board-list a{grid-template-columns:38px 1fr auto;gap:3px 12px;padding:12px}.board-icon{grid-row:span 2;width:36px}.board-list strong{grid-column:2}.board-note{grid-column:2;padding:0;border:0}.board-arrow{grid-row:1/3;grid-column:3}.board-heading{gap:10px}.board-heading h1{font-size:24px}.board-identity{font-size:13px}}
@media(min-width:1200px) {
  .position-board {padding-block-start:clamp(43px,3.2vw,54px);padding-inline-start:14px}
  .board-heading {margin-block-end:clamp(38px,3.3vw,54px)}.board-identity {padding-inline:16px;min-height:44px}
  .board-list a {grid-template-columns:auto minmax(145px,.40fr) minmax(0,1.8fr) auto}
  .board-arrow {stroke-width:2.1;width:28px;height:28px}
}
</style>
