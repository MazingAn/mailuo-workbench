<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElButton } from 'element-plus'
import { Archive } from 'lucide-vue-next'
import type { ArchiveTarget } from '../../api/projects'
import { errorMessage } from '../../api/workstation'
import { projectActions } from '../../application/projects'
import { viewer } from '../../application/session'
import AdminDialog from '../primitives/AdminDialog.vue'

const props = defineProps<{ contractId: string }>()
const router = useRouter()
const targets = shallowRef<ArchiveTarget[]>([])
const duplicateNames = computed(() => {
  const seen = new Set<string>(), duplicates = new Set<string>()
  for (const project of targets.value) {
    if (seen.has(project.name)) duplicates.add(project.name)
    seen.add(project.name)
  }
  return duplicates
})
const choosing = ref(false), loading = ref(false), message = ref('')
let sequence = 0
function reset() {
  ++sequence
  targets.value = []; choosing.value = false; loading.value = false; message.value = ''
}
watch([() => props.contractId, () => viewer.value?.employeeId], reset)
onBeforeUnmount(reset)

async function choose(project: ArchiveTarget) {
  choosing.value = false
  await router.push({ name: 'project-detail', params: { id: project.id },
    query: { step: 'knowledge', archiveContract: props.contractId } })
}
async function start() {
  if (loading.value || !props.contractId) return
  const request = ++sequence
  message.value = ''; loading.value = true
  try {
    const projects = await projectActions.archiveTargets(props.contractId)
    if (request !== sequence) return
    if (projects.length === 1) await choose(projects[0]!)
    else if (projects.length > 1) { targets.value = projects; choosing.value = true }
    else message.value = '暂无可归档的关联项目。请核对项目是否已确认关联此合同，以及你是否有该项目的知识库上传权限。'
  } catch (failure) { if (request === sequence) message.value = errorMessage(failure) }
  finally { if (request === sequence) loading.value = false }
}
</script>

<template>
  <span class="acceptance-archive">
    <ElButton :loading="loading" :disabled="!contractId" @click="start"><Archive aria-hidden="true" :size="15" />归档验收材料</ElButton>
    <small v-if="message" role="status">{{ message }}</small>
  </span>
  <AdminDialog v-model="choosing" title="选择验收材料归档项目" width="min(460px, 94vw)">
    <div class="archive-projects">
      <ElButton v-for="target in targets" :key="target.id" @click="choose(target)">{{ target.name }}
        <small v-if="duplicateNames.has(target.name)">（项目编号 {{ target.id }}）</small>
      </ElButton>
    </div>
  </AdminDialog>
</template>

<style scoped>
.acceptance-archive { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.acceptance-archive svg { margin-right: 5px; }
.acceptance-archive small { flex-basis: 100%; line-height: 1.5; }
.archive-projects { display: grid; gap: 8px; }
.archive-projects button { justify-content: flex-start; margin-left: 0; white-space: normal; height: auto; min-height: 36px; }
</style>
