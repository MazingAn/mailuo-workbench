<script setup lang="ts">
import { computed } from 'vue'
import { ElButton } from 'element-plus'
import { BookOpen, ClipboardList, FileText } from 'lucide-vue-next'
import type { ProjectView } from '../../api/projects'
import type { GovernanceView } from '../../api/project-governance'
import { governanceKinds, governanceStatus } from '../../application/project-governance'
import { viewer } from '../../application/session'
const props=defineProps<{section:string;project:ProjectView;governance?:GovernanceView;error:string}>()
const emit=defineEmits<{open:[id:string];navigate:[tab:string];refresh:[]}>()
const notifications=computed(()=>(props.governance?.items || []).filter(row=>row.ownerId===viewer.value?.employeeId)
  .flatMap(row=>row.history.map(event=>({row,event}))).sort((a,b)=>b.event.at.localeCompare(a.event.at)))
const links=computed(()=>[
  {label:'合同台账',icon:FileText,detail:props.project.contractSummaries?.length ? props.project.contractSummaries.map(c=>c.title).join('、') : '查看本项目已确认的合同或查找候选合同',tab:'contracts'},
  {label:'项目知识库',icon:BookOpen,detail:'查看本项目的归档分区和资料原件',tab:'knowledge'},
  {label:'设计与任务',icon:ClipboardList,detail:'查看方案、设计拆解任务和项目工作任务',tab:'work'},
  ...(viewer.value?.permissions.includes('invoices.read') ? [{label:'发票与财务',icon:FileText,detail:'查询当前财务权限内的关联发票',tab:'invoices'}] : [])
])
</script>
<template>
  <section class="project-related">
    <h2>{{section==='connections'?'本项目的业务连接':'与我有关的项目动态'}}</h2>
    <template v-if="section==='connections'">
      <button v-for="link in links" :key="link.tab" class="related-row" @click="emit('navigate',link.tab)"><component :is="link.icon"/><strong>{{link.label}}</strong><span>{{link.detail}}</span></button>
    </template>
    <template v-else>
      <p v-if="error" role="alert">{{error}} <ElButton link @click="emit('refresh')">重试</ElButton></p>
      <p v-else-if="!governance" role="status">正在读取项目动态…</p>
      <p v-else-if="!notifications.length">你负责的项目事项尚无更新。</p>
      <button v-for="{row,event} in notifications" :key="row.id+'/'+event.version" class="related-row" @click="emit('open',row.id)">
        <span>{{governanceKinds[row.kind]}}</span><strong>{{event.title}}</strong><span>{{governanceStatus(event.status)}} · {{new Date(event.at).toLocaleString('zh-CN')}}</span>
      </button>
    </template>
  </section>
</template>
<style scoped>
.project-related{max-width:980px;padding:16px 0}.project-related h2{margin:0 0 14px;font-size:18px}
.project-related .related-row{display:flex;justify-content:flex-start;gap:14px;align-items:center;flex-wrap:wrap;width:100%;padding:14px 8px;border-bottom:1px solid var(--line);background:transparent;text-align:left;font:inherit;color:var(--text)}
.related-row span{color:var(--muted);font-size:13px}.related-row span:last-child{margin-inline-start:auto}
</style>