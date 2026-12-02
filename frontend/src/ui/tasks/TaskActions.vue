<script setup lang="ts">
import { computed } from 'vue'
import { ElButton,ElDropdown,ElDropdownItem,ElDropdownMenu } from 'element-plus'
import { Archive,ArchiveRestore,Check,Clock,Ellipsis,FileCheck2,RotateCcw,Trash2 } from 'lucide-vue-next'
import type { TaskOperation,WorkTask } from '../../api/work-tasks'
import { isReminder } from '../../application/work-tasks'
import { governanceTaskLocation } from '../../application/project-governance'

const props=defineProps<{task:WorkTask;busy:boolean;canOpenContract:boolean}>()
const emit=defineEmits<{change:[operation:TaskOperation];inspect:[]}>()
const available=computed(()=>{
  if(props.task.filing==='DELETED')return ['restore'] as const
  if(props.task.filing==='ARCHIVED')return ['restore','delete'] as const
  if(props.task.status!=='IN_PROGRESS')return props.task.canReopen?['archive','reopen','delete'] as const:['archive','delete'] as const
  return props.canOpenContract?['inspect','complete','expire','archive','delete'] as const:['complete','expire','archive','delete'] as const
})
const labels=computed(()=>({inspect:'核对节点',complete:isReminder(props.task)?'办结提醒':'办结',expire:'标为过期',archive:'归档',delete:'删除',restore:'恢复',reopen:'重新办理'}))
const icons={inspect:FileCheck2,complete:Check,expire:Clock,archive:Archive,delete:Trash2,restore:ArchiveRestore,reopen:RotateCcw}
type Action=TaskOperation|'inspect'
function activate(action:Action){if(action==='inspect')emit('inspect');else emit('change',action)}
</script>
<template>
  <div class="task-actions">
    <RouterLink v-if="task.governance" class="design-task-link" :to="governanceTaskLocation(task.governance.projectId,task.governance.itemId)">{{task.governance.projectArchived || task.governance.status==='DONE'?'查看项目任务':'办理项目任务'}}</RouterLink>
    <RouterLink v-else-if="task.projectId" class="design-task-link" :to="{name:'project-detail',params:{id:task.projectId},query:{step:'design',task:task.id,rdRole:'developer'}}">办理研发任务</RouterLink>
    <ElButton v-else size="small" :disabled="busy" class="task-primary-action" @click="activate(available[0])">
      <component :is="icons[available[0]]" :size="14" aria-hidden="true" />{{labels[available[0]]}}
    </ElButton>
    <ElDropdown v-if="!task.projectId && available.length>1" trigger="click" :disabled="busy" @command="activate">
      <button class="task-more" type="button" :aria-label="'更多操作 · '+task.title" :disabled="busy"><Ellipsis :size="18"/></button>
      <template #dropdown><ElDropdownMenu><ElDropdownItem v-for="op in available.slice(1)" :key="op" :command="op" :divided="op==='delete'">
        <component :is="icons[op]" :size="14" aria-hidden="true" />{{labels[op]}}
      </ElDropdownItem></ElDropdownMenu></template>
    </ElDropdown>
  </div>
</template>
<style scoped>
.task-actions{display:inline-flex;align-items:center;gap:5px;white-space:nowrap}
.design-task-link{font-size:13px;color:var(--mw-accent,#265c45);text-underline-offset:3px}
.task-primary-action{min-height:29px;border-radius:6px;--el-button-border-color:var(--mw-line);font-size:12px}
.task-primary-action :deep(span){gap:4px}
.task-actions .task-more{display:grid;width:30px;height:30px;place-items:center;border-radius:6px;color:var(--mw-secondary)}
.task-actions .task-more:hover,.task-actions .task-more:focus-visible{background:var(--mw-hover);color:var(--mw-ink)}
</style>
