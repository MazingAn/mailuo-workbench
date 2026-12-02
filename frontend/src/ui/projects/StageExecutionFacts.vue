<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { Check, ChevronDown, ChevronRight, CircleCheck, FileText, MoreHorizontal, Plus } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import { ElButton, ElDropdown, ElDropdownMenu, ElDropdownItem } from 'element-plus'
import type { GovernanceView } from '../../api/project-governance'
import type { ExecutionStep, ProjectContractSummary, ProjectMaterial } from '../../api/projects'
import { governanceStatus } from '../../application/project-governance'
import { projectActions } from '../../application/projects'
import { stageFacts } from '../../application/project-stage-facts'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'
import { displayContractNumber } from '../../application/contract-intake'
import { formatContractAmount } from '../contract-intake/contract-presentation'

const props = defineProps<{projectId:string; step:ExecutionStep; governance?: GovernanceView; governanceError?:string; contracts:ProjectContractSummary[]}>()
const emit = defineEmits<{open:[id:string,mode?:'upload']; create:[]; createRecord:[]; refresh:[]; contracts:[]}>()
const router=useRouter()
const facts = computed(() => stageFacts(props.governance?.items || [], props.step.id))
const savedRecord = computed(() => !!(props.step.note || props.step.evidence || props.step.completedOn))
const firstContract = computed(() => props.contracts[0])
const filter = ref('latest'), limit = ref(12), missingLimit = ref(2)
const documents = shallowRef<ProjectMaterial[]>([]), fileError = ref(''), downloadId = ref('')
const revision = ref(0)
const actor = (id:string) => props.governance?.members.find(member => member.id === id)?.name || id
const events = computed(() => {
  const timeline = facts.value.timeline
  if (filter.value === 'files') return timeline.filter(row => row.event.materialIds.length)
  if (filter.value === 'all') return timeline
  const seen = new Set<string>()
  return timeline.filter(row => {
    if (seen.has(row.itemId)) return false
    seen.add(row.itemId)
    return true
  })
})
function fileSize(bytes:number) {
  if (bytes < 1024) return bytes+' B'
  return bytes < 1048576 ? (bytes/1024).toFixed(1)+' KB' : (bytes/1048576).toFixed(1)+' MB'
}
function showMaterial(file:ProjectMaterial) {
  return router.push({name:'project-detail',params:{id:props.projectId},query:{step:'knowledge',section:file.section,material:file.id}})
}
const stamp = new Intl.DateTimeFormat('zh-CN',{year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hour12:false})
function when(value:string) { const ms = Date.parse(value); return Number.isFinite(ms) ? stamp.format(ms) : value }
const linkedFiles = computed(() => new Set(events.value.slice(0,limit.value).flatMap(row => row.event.materialIds)))
const canUpload = ref(false)
watch([()=>props.projectId, ()=>facts.value.missing.some(item=>props.governance?.canManage || item.canHandle),viewer], async ([id,needed],_,cleanup)=>{
  let live=true; cleanup(()=>{live=false}); canUpload.value=false
  if (!needed || !viewer.value?.permissions.includes('knowledge.manage')) return
  try { const space=await projectActions.knowledge(id); if(live) canUpload.value=space.canUpload }
  catch { /* Existing authorized material choices remain available in the item editor. */ }
},{immediate:true})
let fileRequest = 0
watch([() => props.projectId, () => props.step.id, viewer], () => { filter.value = 'latest'; limit.value = 12; missingLimit.value = 2 })
watch(filter, () => {limit.value = 12})
watch([() => props.projectId, linkedFiles, viewer, revision], async (_,__,cleanup) => {
  const request = ++fileRequest
  cleanup(() => { ++fileRequest })
  documents.value = []; fileError.value = ''; downloadId.value = ''
  if (!viewer.value || !linkedFiles.value.size) return
  try {
    const result = await projectActions.materials(props.projectId)
    if (request === fileRequest) documents.value = result.filter(row => linkedFiles.value.has(row.id))
  } catch (failure) { if (request === fileRequest) fileError.value = errorMessage(failure) }
}, {immediate:true})
async function original(file: ProjectMaterial) {
  if (downloadId.value) return
  const request = fileRequest
  downloadId.value = file.id; fileError.value = ''
  try {
    const bytes = await projectActions.downloadMaterial(props.projectId,file.id)
    if (request !== fileRequest) return
    const url = URL.createObjectURL(new Blob([bytes]))
    const link = document.createElement('a')
    link.href = url; link.download = file.filename; link.click()
    setTimeout(() => URL.revokeObjectURL(url),30000)
  } catch (failure) { if (request === fileRequest) fileError.value = errorMessage(failure) }
  finally { if (request === fileRequest) downloadId.value = '' }
}
</script>
<template>
  <div v-if="governanceError" class="fact-warning" role="alert">{{governanceError}} <ElButton link @click="emit('refresh')">重新读取</ElButton></div>
  <div class="fact-cards">
    <section class="fact-card" aria-label="需要补充的材料">
      <header><FileText/><h3>需要补充的材料<span v-if="governance">（{{facts.missing.length}}）</span></h3></header>
      <template v-if="governance">
        <ul v-if="facts.missing.length" class="material-gaps">
          <li v-for="item in facts.missing.slice(0,missingLimit)" :key="item.id"><FileText/><button class="gap-title" :title="'查看材料要求 '+item.title" @click="emit('open',item.id)">{{item.title}}</button><small>{{item.status==='RETURNED'?'待补正':'待补充'}}</small>
            <ElButton v-if="!item.materialIds.length && canUpload && (governance.canManage || item.canHandle)" size="small" @click="emit('open',item.id,'upload')">上传</ElButton>
            <ElButton v-else size="small" @click="emit('open',item.id)">{{governance.canManage || item.canHandle ? '补充' : '查看'}}</ElButton></li>
        </ul>
        <p v-else class="fact-empty">本阶段暂无待补原件。<ElButton v-if="governance.canManage" link @click="emit('create')">登记材料要求</ElButton></p>
        <ElButton v-if="facts.missing.length>missingLimit" class="more" link @click="missingLimit+=8">显示更多材料</ElButton>
      </template>
      <p v-else class="fact-empty" role="status">{{governanceError ? '材料要求未能读取。' : '正在读取材料要求…'}}</p>
    </section>
    <section class="fact-card" aria-label="关联合同">
      <header><FileText/><h3>关联合同（{{contracts.length}}）</h3><button class="text-link all-contracts" @click="emit('contracts')">查看全部<ChevronRight/></button></header>
      <div v-if="firstContract" class="contract">
        <CircleCheck aria-hidden="true"/>
        <button class="text-link contract-name" @click="emit('contracts')">{{firstContract.title}}</button>
        <strong class="amount">{{ firstContract.amount == null ? '金额待补充' : ((firstContract.currency === 'CNY' ? '¥' : firstContract.currency || '') + ' ' + formatContractAmount(firstContract.amount)) }}</strong>
        <div class="terms"><span>合同编号 {{displayContractNumber(firstContract.number) || '待补充'}}</span><span>签订日期 {{ firstContract.signedOn || '待补充' }}</span></div>
      </div>
      <p v-else class="fact-empty">暂无可查看的关联合同。</p>
    </section>
  </div>
  <slot/>
  <section class="handling" aria-label="办理记录">
    <header><h3>办理记录</h3><label><select aria-label="筛选办理记录" v-model="filter"><option value="latest">最近办理</option><option value="all">全部履历</option><option value="files">含原件的记录</option></select><ChevronDown/></label></header>
    <p v-if="!governance" class="timeline-empty">{{governanceError ? '办理记录未能读取。' : '正在读取办理记录…'}}</p>
    <p v-else-if="!events.length && (filter==='files' || !savedRecord)" class="timeline-empty">{{filter !== 'files' ? '本阶段尚无办理记录。' : '暂无附带原件的办理记录。'}}</p>
    <ol v-else class="timeline">
      <li v-for="{itemId,event} in events.slice(0,limit)" :key="itemId+'-'+event.version">
        <i :class="{finished:['ACCEPTED','RESOLVED','CLOSED','APPROVED','DONE','RECORDED','PASSED','IMPLEMENTED'].includes(event.status)}" aria-hidden="true"><Check/></i>
        <div class="event-body"><button @click="emit('open',itemId)">{{event.title}}<span> · {{governanceStatus(event.status)}}</span></button>
          <p v-if="event.note" class="event-note">{{event.note}}</p>
          <small>{{actor(event.actorId)}} · <time :datetime="event.at">{{when(event.at)}}</time></small>
        </div>
        <div class="timeline-tools"><div v-if="event.materialIds.length" class="attachments">
          <button v-for="file in documents.filter(f=>event.materialIds.includes(f.id))" :key="file.id" :title="'下载原件 '+file.filename" :disabled="!!downloadId" @click="original(file)"><FileText/>{{file.filename}}<small v-if="file.sizeBytes!=null">{{fileSize(file.sizeBytes)}}</small></button>
        </div><ElDropdown trigger="click">
          <button type="button" class="event-options" :aria-label="event.title+'的办理操作'"><MoreHorizontal/></button>
          <template #dropdown><ElDropdownMenu>
            <ElDropdownItem @click="emit('open',itemId)">查看办理履历</ElDropdownItem>
            <ElDropdownItem v-for="file in documents.filter(f=>event.materialIds.includes(f.id))" :key="file.id" @click="showMaterial(file)">查看归档资料 · {{file.filename}}</ElDropdownItem>
          </ElDropdownMenu></template>
        </ElDropdown></div>
      </li>
      <li v-if="filter!=='files' && savedRecord">
        <i :class="{finished:step.state==='DONE'}" aria-hidden="true"><Check/></i>
        <div class="event-body"><strong>已保存的阶段记录</strong><p v-if="step.evidence" class="event-note">{{step.evidence}}</p><p v-if="step.note" class="event-note">{{step.note}}</p>
          <small>{{step.completedOn ? '阶段完成日期 '+step.completedOn : '办理时间未登记'}}</small>
        </div>
      </li>
    </ol>
    <div v-if="fileError" class="fact-warning" role="alert">原件读取失败 · {{fileError}} <ElButton link @click="revision++">重试</ElButton></div>
    <ElButton v-if="events.length>limit" link @click="limit+=20">显示更多记录</ElButton>
    <ElButton v-if="governance?.canManage && !facts.timeline.length" link :icon="Plus" @click="$emit('createRecord')">登记办理记录</ElButton>
  </section>
</template>
<style scoped>
.fact-cards{display:grid;grid-template-columns:1.05fr 1fr;gap:clamp(10px,1.1vw,18px);margin-block:18px 0}
.fact-card{border:1px solid var(--line);border-radius:9px;min-width:0;overflow:hidden}
.fact-card header,.handling>header{display:flex;align-items:center;gap:10px}.fact-card header{min-height:44px;padding:6px 14px;box-sizing:border-box;border-bottom:1px solid var(--line);background:var(--surface-canvas)}
.fact-card header>svg{width:20px;height:20px;flex:none}.fact-card h3,.handling h3{margin:0;font-size:clamp(15px,1.13vw,19px);font-weight:650;line-height:1.35}
.text-link,.event-body button{border:0;padding:0;background:transparent;color:var(--brand);font:inherit;cursor:pointer;text-align:left}
.text-link:hover,.event-body button:hover{text-decoration:underline}
.all-contracts{display:inline-flex;align-items:center;gap:3px;margin-left:auto;white-space:nowrap;font-size:13px}.all-contracts svg{width:14px;height:14px}
.fact-empty,.timeline-empty,.fact-warning{font-size:13px;color:var(--muted);line-height:1.7}.fact-empty{margin:0;padding:14px}.fact-empty .el-button{margin-left:5px;color:var(--brand)}.fact-warning{color:var(--el-color-danger)}
.material-gaps,.timeline{list-style:none;margin:0;padding:0}.material-gaps li{display:grid;grid-template-columns:18px minmax(0,1fr) auto auto;align-items:center;gap:6px;min-height:47px;padding:6px 12px;box-sizing:border-box;font-size:14px}.material-gaps li+li{border-top:1px solid var(--line)}.gap-title{background:none;border:0;padding:0;font:inherit;color:var(--text);text-align:left;cursor:pointer;overflow-wrap:anywhere}.gap-title:hover{text-decoration:underline;color:var(--brand)}.material-gaps svg{width:16px;height:16px;color:var(--muted)}.material-gaps small{border-radius:4px;padding:2px 5px;background:var(--el-color-warning-light-9);color:var(--el-color-warning-dark-2);white-space:nowrap}.material-gaps .el-button{color:var(--brand);min-width:50px}.more{margin:0 12px 4px}
.contract{display:grid;grid-template-columns:20px minmax(0,1fr) auto;gap:8px;align-items:baseline;padding:15px 14px;font-size:14px}
.contract>svg{align-self:start;stroke:var(--surface);fill:var(--success);width:20px;height:20px}.contract-name{font-weight:600;overflow-wrap:anywhere}.amount{font-weight:600;text-align:right;overflow-wrap:anywhere}
.terms{grid-column:2/-1;display:flex;flex-wrap:wrap;gap:5px 12px;color:var(--muted);font-size:12px}.terms span+span{padding-left:12px;border-left:1px solid var(--line)}
.handling{border-top:1px solid var(--line);padding:16px 0 10px}.handling>header{justify-content:space-between;margin-bottom:10px}.handling label{display:flex;align-items:center;position:relative}.handling select{appearance:none;border:0;background:transparent;color:var(--muted);font:inherit;font-size:13px;cursor:pointer;padding:4px 19px 4px 5px}.handling label svg{pointer-events:none;position:absolute;right:2px;width:13px;height:13px}
.timeline{padding-left:6px}.timeline li{position:relative;display:grid;align-items:start;grid-template-columns:20px minmax(0,1fr) auto;gap:8px 16px;padding:11px 0;min-height:58px;box-sizing:border-box}.timeline li+li:after{content:'';position:absolute;top:0;right:0;left:36px;border-top:1px solid var(--line)}
.timeline li:not(:last-child):before{position:absolute;content:'';width:2px;top:24px;bottom:-20px;left:9px;background:var(--line)}.timeline i{z-index:1;display:grid;place-items:center;width:18px;height:18px;box-sizing:border-box;margin-top:2px;border-radius:50%;background:var(--brand);border:4px solid var(--brand-soft)}.timeline i svg{display:none}.timeline i.finished{border:0;background:var(--success)}.timeline i.finished svg{display:block;width:12px;height:12px;color:white}
.event-body button{color:var(--text);font-size:14px;font-weight:550;overflow-wrap:anywhere}.event-body button span{font-size:12px;font-weight:400;color:var(--muted)}.event-body small,.event-note{display:block;margin:3px 0 0;color:var(--muted);font-size:12px;overflow-wrap:anywhere}.event-note{white-space:pre-line;color:var(--text)}
.attachments{display:grid;gap:4px;max-width:220px}.attachments button{display:flex;align-items:center;gap:6px;overflow-wrap:anywhere;text-align:left;border:1px solid var(--line);border-radius:6px;padding:5px 8px;font:inherit;font-size:12px;color:var(--text);background:var(--surface);cursor:pointer}.attachments svg{width:16px;height:16px;flex:none;color:var(--brand)}
@container stage-pane (max-width:670px){.fact-cards{grid-template-columns:minmax(0,1fr);margin-block-start:12px}.timeline li{grid-template-columns:18px minmax(0,1fr);gap:5px 9px}.attachments{grid-column:2;max-width:100%;justify-content:start}.fact-card header{min-height:36px}.contract{padding:10px 12px}.material-gaps li{min-height:36px}.terms span+span{border:0;padding-left:0}}
@container stage-pane (max-width:365px){.contract{grid-template-columns:16px minmax(0,1fr)}.amount{grid-column:2;text-align:left}.material-gaps li{grid-template-columns:14px minmax(0,1fr) auto}.material-gaps small{display:none}}
</style>
