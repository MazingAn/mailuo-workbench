<script setup lang="ts">
import { onMounted, ref, shallowRef, watch } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElForm, ElFormItem, ElInput, ElTable, ElTableColumn } from 'element-plus'
import type { ContractCandidate, ProjectRecord, ProjectView } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { errorMessage } from '../../api/workstation'
import { confirmAction } from '../primitives/confirm-action'
import AdminDialog from '../primitives/AdminDialog.vue'
import { resourceActions } from '../../application/resources'
import type { ResourceLabel } from '../../api/resources'

const props = defineProps<{ project: ProjectRecord; canManage: boolean }>()
const emit = defineEmits<{ updated: [view: ProjectView] }>()
const candidates = ref<ContractCandidate[]>([]), target = ref<ContractCandidate>()
const loading = ref(false), busy = ref(false), error = ref(''), more = ref(false), nextOffset = ref(0)
const role = ref('主合同'), note = ref(''), confirmed = ref(false)
const linkedLabels=shallowRef<ResourceLabel[]>([]),linkedLoading=ref(false)
let labelSequence=0
const linkedLabel=(id:string)=>linkedLabels.value.find(label=>label.reference.id===id)
watch(()=>props.project.contracts,async links=>{
  const sequence=++labelSequence;linkedLoading.value=true
  try{const labels:ResourceLabel[]=[];for(let offset=0;offset<links.length;offset+=50)labels.push(...await resourceActions.labels(links.slice(offset,offset+50).map(link=>({kind:'CONTRACT',id:link.contractId}))));if(sequence===labelSequence)linkedLabels.value=labels}
  catch(failure){if(sequence===labelSequence)error.value=errorMessage(failure)}
  finally{if(sequence===labelSequence)linkedLoading.value=false}
},{immediate:true})
function recheck(id:string){const label=linkedLabel(id);if(label)choose({contractId:id,title:label.title,number:label.detail||'无编号合同',revision:label.version,customerId:'',score:0,reasons:['已关联合同发生更新，请重新核对对应关系']})}
async function load(append = false) {
  loading.value = true; error.value = ''
  try {
    const page = await projectActions.candidates(props.project.id, append ? nextOffset.value : 0)
    candidates.value = append ? [...candidates.value, ...page.items] : page.items
    more.value = page.hasMore; nextOffset.value = page.nextOffset
  } catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}
function choose(item: ContractCandidate) { target.value = item; confirmed.value = false; role.value = '主合同'; note.value = ''; error.value = '' }
async function save() {
  if (!target.value || busy.value || !confirmed.value) return
  busy.value = true; error.value = ''
  try {
    emit('updated', await projectActions.confirm(props.project.id, target.value.contractId, {
      version: props.project.version, contractRevision: target.value.revision, role: role.value,
      note: note.value.trim() || null, confirmed: confirmed.value,
    }))
    target.value = undefined
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
async function unlink(id: string) {
  try {
    await confirmAction('解除这份合同与当前项目的关联。', '解除合同关联', { type: 'warning' })
    busy.value = true
    emit('updated', await projectActions.unlink(props.project.id, id, props.project.version))
  } catch (failure) { if (failure !== 'cancel' && failure !== 'close') error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(() => load())
</script>

<template>
  <section aria-label="项目关联合同">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <div class="admin-section-toolbar"><h2 class="admin-section-heading">已确认的合同</h2></div>
    <ElTable class="admin-table" :data="project.contracts" row-key="contractId" empty-text="尚未确认关联合同">
      <ElTableColumn label="合同" min-width="240"><template #default="{ row }">{{ linkedLabel(row.contractId)?.title || candidates.find(c => c.contractId === row.contractId)?.title || (linkedLoading?'正在读取合同…':'合同当前不可访问') }}<small class="project-candidate-reasons">已核对版本 {{row.revision}}<span v-if="linkedLabel(row.contractId) && linkedLabel(row.contractId)!.version !== row.revision"> · 合同已更新，请重新核对</span></small></template></ElTableColumn>
      <ElTableColumn prop="role" label="关系" width="120" />
      <ElTableColumn label="确认时间" min-width="150"><template #default="{ row }">{{ new Date(row.confirmedAt).toLocaleString('zh-CN') }}</template></ElTableColumn>
      <ElTableColumn v-if="canManage" label="操作" width="190"><template #default="{ row }"><ElButton v-if="linkedLabel(row.contractId) && linkedLabel(row.contractId)!.version !== row.revision" link type="primary" :disabled="busy" @click="recheck(row.contractId)">重新核对</ElButton><ElButton link :disabled="busy" @click="unlink(row.contractId)">解除关联</ElButton></template></ElTableColumn>
    </ElTable>
    <div class="admin-section-toolbar project-section"><h2 class="admin-section-heading">候选合同</h2><ElButton :loading="loading" @click="load()">重新查找</ElButton></div>
    <ElTable class="admin-table" :data="candidates" row-key="contractId" empty-text="当前页没有匹配合同，可在项目信息中补充已知合同编号后再查找">
      <ElTableColumn label="合同名称与匹配理由" min-width="280"><template #default="{ row }"><strong>{{ row.title }}</strong><p class="project-candidate-reasons">{{ row.reasons.join(' · ') }}</p></template></ElTableColumn>
      <ElTableColumn prop="number" label="合同编号" min-width="160" />
      <ElTableColumn v-if="canManage" label="操作" width="100"><template #default="{ row }">
        <ElButton link type="primary" :disabled="busy || project.contracts.some(c => c.contractId === row.contractId)" @click="choose(row as ContractCandidate)">
          {{ project.contracts.some(c => c.contractId === row.contractId) ? '已关联' : '核对关联' }}
        </ElButton></template></ElTableColumn>
    </ElTable>
    <ElButton v-if="more" :loading="loading" class="project-section" @click="load(true)">继续查找更多合同</ElButton>
    <AdminDialog :model-value="!!target" title="确认合同关联" width="520px" :close-on-click-modal="false" :show-close="!busy" @update:model-value="!busy && ! $event && (target = undefined)">
      <ElForm v-if="target" class="admin-form" label-position="top" :disabled="busy" @submit.prevent="save">
        <strong>{{ target.title }}</strong><span>{{ target.number }}</span><p class="project-candidate-reasons">{{ target.reasons.join(' · ') }}</p>
        <ElFormItem label="合同关系" required><ElInput v-model="role" aria-label="合同关系" :maxlength="80" placeholder="例如主合同、补充协议、采购合同" /></ElFormItem>
        <ElFormItem label="核对说明"><ElInput v-model="note" aria-label="合同核对说明" type="textarea" :rows="2" :maxlength="1000" /></ElFormItem>
        <ElCheckbox v-model="confirmed" aria-label="已核对合同对应关系">已核对，这份合同对应当前项目</ElCheckbox>
        <ElAlert v-if="error" :title="error" type="error" :closable="false" />
        <div class="admin-form-actions"><ElButton @click="target = undefined">取消</ElButton><ElButton type="primary" native-type="submit" :disabled="!confirmed || !role.trim()" :loading="busy">确认关联</ElButton></div>
      </ElForm>
    </AdminDialog>
  </section>
</template>
