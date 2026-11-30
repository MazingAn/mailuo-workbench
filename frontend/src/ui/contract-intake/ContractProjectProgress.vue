<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { isNavigationFailure, NavigationFailureType, useRouter } from 'vue-router'
import { ArrowUpRight } from 'lucide-vue-next'
import type { LinkedProjectProgress } from '../../api/projects'
import { errorMessage } from '../../api/workstation'
import { canReadProjects, projectActions, projectStatusLabels } from '../../application/projects'
import { viewer } from '../../application/session'

const props = defineProps<{ contractId: string }>()
const emit = defineEmits<{ opened: [] }>()
const router = useRouter()
const account = computed(() => viewer.value && canReadProjects(viewer.value) ? viewer.value.employeeId : null)
const projects = shallowRef<LinkedProjectProgress[]>([])
const loading = ref(false), error = ref('')
const stateLabels = { NOT_STARTED: '尚未开始', IN_PROGRESS: '执行中', BLOCKED: '存在阻塞', COMPLETED: '执行完成' }
let revision = 0

async function load() {
  const request = ++revision
  projects.value = []
  error.value = ''
  loading.value = !!account.value
  if (!account.value) return
  try {
    const result = await projectActions.contractProgress(props.contractId)
    if (request === revision) projects.value = result
  } catch (failure) {
    if (request === revision) error.value = errorMessage(failure)
  } finally {
    if (request === revision) loading.value = false
  }
}
watch([() => props.contractId, account], load, { immediate: true })
onBeforeUnmount(() => { ++revision })

async function open(project: LinkedProjectProgress) {
  const failure = await router.push({ name: 'project-detail', params: { id: project.projectId }, query: { step: 'execution' } })
  if (!failure || isNavigationFailure(failure, NavigationFailureType.duplicated)) emit('opened')
}
</script>

<template>
  <section v-if="account" class="linked-projects" aria-label="关联项目进度">
    <h3>关联项目进度</h3>
    <p v-if="loading" role="status">正在读取项目进度…</p>
    <p v-else-if="error" role="alert">项目进度读取失败 · {{ error }} <button type="button" @click="load">重新读取</button></p>
    <p v-else-if="!projects.length">暂无可见的关联项目</p>
    <ul v-else>
      <li v-for="project in projects" :key="project.projectId">
        <div class="linked-stage">
          <button type="button" :aria-label="'查看项目执行进度：' + project.name" @click="open(project)">
            {{ project.name }} <ArrowUpRight :size="14" aria-hidden="true" />
          </button>
          <span v-if="project.projectStatus !== 'ACTIVE'" class="linked-file-status">{{ projectStatusLabels[project.projectStatus] }}</span>
          <small>{{ project.currentStage ? '当前阶段 · ' + project.currentStage : '全部阶段已结束' }}</small>
        </div>
        <div class="linked-state" :data-state="project.state">
          <span>{{ stateLabels[project.state] }}</span><strong>{{ project.progress }}%</strong>
          <progress :value="project.progress" max="100" :aria-label="project.name + '执行进度'" />
        </div>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.linked-projects { border-block-end: 1px solid var(--line); padding-block-end: 10px; }
.linked-projects h3 { margin: 0 0 5px; font-size: 15px; font-weight: 600; }
.linked-projects p, .linked-stage small { margin: 0; font-size: 13px; color: var(--muted); }
.linked-projects ul { list-style: none; margin: 0; padding: 0; }
.linked-projects li { display: flex; align-items: center; justify-content: space-between; gap: 8px 16px; }
.linked-projects li + li { border-top: 1px solid var(--line); margin-top: 7px; padding-top: 7px; }
.linked-stage { flex: 1; min-width: 0; }
.linked-projects button { color: var(--brand); cursor: pointer; background: none; border: 0; padding: 0; font: inherit; text-align: start; overflow-wrap: anywhere; }
.linked-stage button { font-size: 14px; font-weight: 600; }
.linked-projects button:hover { text-decoration: underline; }
.linked-stage button svg { vertical-align: -2px; }
.linked-file-status { color: var(--muted); margin-inline-start: 6px; font-size: 12px; }
.linked-stage small { display: block; }
.linked-state { width: 108px; flex: none; display: grid; grid-template-columns: 1fr auto; align-items: baseline; font-size: 12px; }
.linked-state strong { font-variant-numeric: tabular-nums; font-weight: 600; }
.linked-state progress { width: 100%; height: 4px; grid-column: 1 / -1; appearance: none; border: 0; margin-top: 4px; }
.linked-state progress::-webkit-progress-bar { background: var(--line); border-radius: 2px; }
.linked-state progress::-webkit-progress-value { background: var(--brand); border-radius: 2px; }
.linked-state[data-state="BLOCKED"] progress::-webkit-progress-value { background: var(--el-color-warning); }
</style>
