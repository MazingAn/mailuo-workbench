<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElTag } from 'element-plus'
import { ChevronRight, FolderKanban, RefreshCw } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import type { MyProjectItem } from '../../api/my-projects'
import { errorMessage } from '../../api/workstation'
import { loadMyProjects, myProjectRoleLabels, myStageStateLabels, teamTaskStateLabels } from '../../application/my-projects'
import { canReadProjects, projectActions, projectStatusLabels } from '../../application/projects'
import { viewer } from '../../application/session'
import { governanceTaskLocation, governanceStatus } from '../../application/project-governance'
import AdminPageToolbar from '../AdminPageToolbar.vue'

const items = shallowRef<MyProjectItem[]>([])
const nextAfter = ref<string | null>(null)
const error = ref('')
const router = useRouter()
const opening = ref(''), openError = ref<{id:string;message:string}>()
const loading = ref(false)
let revision = 0
async function openProject(id: string) {
  if (!viewer.value || opening.value) return
  const employee = viewer.value.employeeId
  opening.value = id
  openError.value = undefined
  try {
    await projectActions.get(id)
    if (viewer.value?.employeeId === employee) await router.push({name:'project-detail',params:{id}})
  } catch (failure) {
    if (viewer.value?.employeeId === employee) openError.value = {id,message:errorMessage(failure)}
  } finally { opening.value = '' }
}

async function load(append = false) {
  const request = ++revision
  error.value = ''
  loading.value = true
  if (!append) {
    items.value = []
    nextAfter.value = null
  }
  try {
    if (!viewer.value) return
    const page = await loadMyProjects(append ? nextAfter.value : null)
    if (request !== revision) return
    items.value = append ? [...items.value, ...page.items] : page.items
    nextAfter.value = page.nextAfter
  } catch (failure) {
    if (request === revision) error.value = errorMessage(failure)
  } finally {
    if (request === revision) loading.value = false
  }
}
watch(viewer, () => void load(), { immediate: true })
onBeforeUnmount(() => { ++revision })
</script>

<template>
  <section class="my-projects" aria-labelledby="my-projects-title">
    <AdminPageToolbar title="我的项目" title-id="my-projects-title" :icon="FolderKanban">
      <template #actions><ElButton :icon="RefreshCw" :disabled="loading" @click="load()">刷新</ElButton></template>
    </AdminPageToolbar>
    <div class="project-scroll" :aria-busy="loading">
      <ElAlert v-if="error" type="error" :closable="false" :title="error" />
      <p v-if="!items.length && loading" role="status">正在读取我的项目…</p>
      <p v-else-if="!items.length && !error && !nextAfter">暂无由你负责或分派给你的项目。</p>
      <article v-for="item in items" :key="item.id" class="member-project">
        <header><FolderKanban class="member-icon" aria-hidden="true" /><div class="member-title"><h2>{{ item.name }}</h2><div class="member-roles">{{ item.roles.map(role => myProjectRoleLabels[role]).join(' · ') }}</div></div><ElTag size="small" :type="item.status === 'ACTIVE' ? 'success' : 'info'" effect="light">{{ projectStatusLabels[item.status] }}</ElTag></header>
        <div class="stage-summary">
          <span v-if="item.currentStage">待跟进阶段 <strong>{{ item.currentStage }}</strong></span>
          <span>阶段完成率 <strong>{{ item.stagePercent === null ? '尚无执行记录' : item.stagePercent + '%' }}</strong></span>
          <progress v-if="item.stagePercent !== null" :value="item.stagePercent" max="100" aria-label="阶段完成率" />
        </div>
        <details v-if="item.myStages.length" class="my-stages"><summary>我负责的阶段（{{ item.myStages.length }}）</summary>
          <ul><li v-for="(stage,index) in item.myStages" :key="index">{{ stage.title }}<span>{{ myStageStateLabels[stage.state] }}</span></li></ul>
        </details>
        <details v-if="item.teamTasks.length">
          <summary>团队任务（{{ item.teamTasks.length }}）</summary>
          <ul>
            <li v-for="(task, index) in item.teamTasks" :key="index">
              <strong>{{ task.title }}</strong>
              <span>{{ task.ownerName }}{{ task.mine ? '（我）' : '' }}</span>
              <span>{{ teamTaskStateLabels[task.state] }}</span>
            </li>
          </ul>
        </details>
        <p v-else-if="!item.governanceTasks?.length" class="no-tasks">尚无已分派的团队任务</p>
        <details v-if="item.governanceTasks?.length" open>
          <summary>我的项目任务（{{item.governanceTasks.length}}）</summary>
          <ul><li v-for="task in item.governanceTasks" :key="task.itemId">
            <RouterLink :to="governanceTaskLocation(item.id,task.itemId)">{{task.title}}</RouterLink>
            <span>{{task.dueOn || '未设期限'}}</span><span>{{governanceStatus(task.status)}}</span>
          </li></ul>
        </details>
        <ElButton v-if="viewer && canReadProjects(viewer)" class="member-open" link type="primary" :loading="opening===item.id" :disabled="!!opening" @click="openProject(item.id)">查看项目详情<ChevronRight aria-hidden="true" /></ElButton>
        <p v-if="openError?.id===item.id" role="alert">{{openError.message}}</p>
      </article>
      <ElButton v-if="nextAfter" :disabled="loading" @click="load(true)">加载更多项目</ElButton>
    </div>
  </section>
</template>

<style scoped>
.my-projects { height: 100%; min-height: 0; display: flex; flex-direction: column; }
.project-scroll { overflow: auto; min-height: 0; padding: var(--space-4) var(--page-gutter); display: grid; align-content: start; gap: var(--space-3); }
.project-scroll > .el-button { justify-self: start; }
.member-project { padding: var(--space-4); border: 1px solid var(--line); border-radius: var(--shell-radius); background: var(--surface); overflow-wrap: anywhere; }
.member-project header, .stage-summary { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
h2 { margin: 0; font-size: 16px; }
.member-title {flex:1;min-width:0;}
.member-icon {box-sizing:content-box;padding:9px;border-radius:8px;background:var(--brand-soft);color:var(--brand);width:19px;height:19px}
.member-project header .el-tag {border-radius:999px}
.member-open{margin-top:8px}.member-open svg{height:14px;width:14px}
.member-roles, .stage-summary, .no-tasks { font-size: 13px; color: var(--muted); }
.member-roles { margin-top: var(--space-1); }
.stage-summary { margin: var(--space-3) 0; }
.stage-summary strong { color: var(--text); }
.my-stages { margin: 0 0 var(--space-2); font-size: 13px; }
.my-stages li { display:flex; gap:var(--space-3); padding:2px 0; }
progress { min-width: 0; max-width: 100%; width: 6rem; height: 8px; accent-color: var(--brand); }
details, .no-tasks { border-top: 1px solid var(--line); padding-top: var(--space-2); margin: 0; }
summary { width: fit-content; cursor: pointer; font-weight: 600; font-size: 13px; }
ul { padding: 0; margin: var(--space-2) 0 0; list-style: none; }
li { display: grid; grid-template-columns: minmax(0,1fr) minmax(5rem, auto) 4rem; gap: var(--space-2); align-items: baseline; padding: var(--space-2) 0; font-size: 13px; }
li span { color: var(--muted); }
@media (max-width: 660px) {
  .project-scroll { padding: var(--space-3); }
  li { grid-template-columns: 1fr auto; }
  li strong { grid-column: 1 / -1; }
}
</style>
