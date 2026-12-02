<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElButton, ElOption, ElSelect } from 'element-plus'
import { FileText } from 'lucide-vue-next'
import { designWork } from '../../application/project-design'
import { openBusinessConversation } from '../../application/business-conversation'
import type { DesignView } from '../../api/project-design'
import { errorMessage } from '../../api/workstation'

const props = defineProps<{projectId:string}>()
const router = useRouter()
const design = ref<DesignView>(), error = ref(''), task = ref(''), attempt = ref(0)
const labels = {IN_PROGRESS:'办理中',IN_REVIEW:'待检查',RETURNED:'待补充',PASSED:'检查通过'}
watch([() => props.projectId, attempt], async ([id], _, onCleanup) => {
  let active = true
  onCleanup(() => { active = false })
  design.value = undefined
  error.value = ''; task.value = ''
  try {
    const result = await designWork.open(id)
    if (active) { design.value = result; task.value = result.tasks[0]?.id || '' }
  } catch (cause) { if (active) error.value = errorMessage(cause) }
}, {immediate:true})
function open(taskId?:string) {
  return openBusinessConversation(router, {kind:'project-design',projectId:props.projectId,mode:taskId ? 'developer':'architect',task:taskId})
}
</script>
<template>
  <section class="project-work-summary" aria-label="方案设计与研发任务">
    <p v-if="error" role="alert">{{ error }} <ElButton link @click="attempt++">重试</ElButton></p>
    <p v-else-if="!design" role="status">正在读取方案与研发任务…</p>
    <template v-else>
      <div class="project-design-entry"><FileText :size="19" aria-hidden="true"/><strong>{{design.document?.title || '项目设计方案'}}</strong>
        <span>{{design.document ? '版本 ' + design.document.version : '尚未起草'}}</span>
        <ElButton link type="primary" @click="open()">进入方案设计对话</ElButton></div>
      <div v-if="design.tasks.length" class="project-design-entry"><label for="project-design-task">设计拆解任务</label>
        <ElSelect id="project-design-task" v-model="task" aria-label="选择研发任务" filterable>
          <ElOption v-for="row in design.tasks" :key="row.id" :value="row.id" :label="row.title + ' · ' + labels[row.status]" />
        </ElSelect><ElButton link type="primary" @click="open(task)">打开研发任务</ElButton></div>
    </template>
  </section>
</template>
