<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElForm, ElFormItem, ElInput } from 'element-plus'
import type { ContractCandidate, ProjectContractSummary, ProjectView } from '../../api/projects'
import { projectActions } from '../../application/projects'
import { errorMessage } from '../../api/workstation'
import { confirmAction } from '../primitives/confirm-action'
import AdminDialog from '../primitives/AdminDialog.vue'
import ProjectContractSummaryCard from './ProjectContractSummary.vue'

const props = defineProps<{ view: ProjectView; active: boolean; canManage: boolean }>()
const project = computed(() => props.view.project)
const emit = defineEmits<{ updated: [view: ProjectView] }>()
const candidates = ref<ContractCandidate[]>([]), target = ref<ContractCandidate>()
const unlinked = computed(() => candidates.value.filter(candidate => !project.value.contracts.some(link => link.contractId === candidate.contractId)))
const browsing = ref(false), searched = ref(false), candidateHeading = ref<HTMLElement>()
const loading = ref(false), busy = ref(false), error = ref(''), more = ref(false), nextOffset = ref(0)
const role = ref('主合同'), note = ref(''), confirmed = ref(false)
function recheck(item: ProjectContractSummary) {
  choose({contractId:item.id,title:item.title,number:item.number,revision:item.revision,customerId:'',score:0,reasons:['已关联合同发生更新，请重新核对对应关系']})
}
async function load(append = false) {
  loading.value = true; error.value = ''
  try {
    const page = await projectActions.candidates(project.value.id, append ? nextOffset.value : 0)
    searched.value = true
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
    emit('updated', await projectActions.confirm(project.value.id, target.value.contractId, {
      version: project.value.version, contractRevision: target.value.revision, role: role.value,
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
    emit('updated', await projectActions.unlink(project.value.id, id, project.value.version))
  } catch (failure) { if (failure !== 'cancel' && failure !== 'close') error.value = errorMessage(failure) }
  finally { busy.value = false }
}
async function showCandidates() {
  browsing.value = !browsing.value
  if (!browsing.value) return
  await nextTick()
  candidateHeading.value?.focus()
  if (!searched.value && !loading.value) await load()
}
</script>

<template>
  <section class="linked-contracts" aria-label="项目关联合同">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ProjectContractSummaryCard :view="view" :active="active" @updated="emit('updated', $event)">
            <template #heading-actions><ElButton :type="browsing ? 'default' : 'primary'" :aria-expanded="browsing" @click="showCandidates">{{ browsing ? '收起候选合同' : '查找关联合同' }}</ElButton></template>
      <template #management="{link, contract}">
        <footer class="project-contract-controls"><span>{{ new Date(link.confirmedAt).toLocaleDateString('zh-CN') }} 确认 · 已核对版本 {{ link.revision }}</span>
          <ElButton v-if="canManage && contract.revision !== link.revision" link type="primary" :disabled="busy" @click="recheck(contract)">重新核对</ElButton>
          <ElButton v-if="canManage" link :disabled="busy" @click="unlink(link.contractId)">解除关联</ElButton>
        </footer>
      </template>
    </ProjectContractSummaryCard>
    <section v-if="browsing" class="candidates" aria-label="候选合同">
      <header><h3 ref="candidateHeading" tabindex="-1">候选合同</h3></header>
      <p v-if="loading && !unlinked.length" role="status">正在查找匹配合同…</p>
      <table v-else-if="unlinked.length" class="candidate-table">
        <thead><tr><th scope="col">合同名称与匹配理由</th><th scope="col">合同编号</th><th v-if="canManage" scope="col">操作</th></tr></thead>
        <tbody><tr v-for="row in unlinked" :key="row.contractId">
          <td><strong>{{row.title}}</strong><small>{{row.reasons.join(' · ')}}</small></td><td>{{row.number}}</td>
          <td v-if="canManage"><ElButton link type="primary" :disabled="busy" @click="choose(row)">核对关联</ElButton></td>
        </tr></tbody>
      </table>
      <p v-else-if="!error">当前页没有待核对的匹配合同。</p>
      <ElButton v-if="error && !target" link :loading="loading" @click="load()">重试查找</ElButton>
      <ElButton v-if="more" link :loading="loading" @click="load(true)">继续查找更多合同</ElButton>
    </section>
    <AdminDialog :model-value="!!target" title="确认合同关联" width="520px" :close-on-click-modal="false" :show-close="!busy" @update:model-value="!busy && ! $event && (target = undefined)">
      <ElForm v-if="target" id="project-contract-link-form" class="admin-form" label-position="top" :disabled="busy" @submit.prevent="save">
        <div class="candidate-identity"><strong>{{ target.title }}</strong><small>{{ target.number }}</small><p>{{ target.reasons.join(' · ') }}</p></div>
        <ElFormItem label="合同关系" required><ElInput v-model="role" aria-label="合同关系" :maxlength="80" placeholder="例如主合同、补充协议、采购合同" /></ElFormItem>
        <ElFormItem label="核对说明"><ElInput v-model="note" aria-label="合同核对说明" type="textarea" :rows="2" :maxlength="1000" /></ElFormItem>
        <ElCheckbox v-model="confirmed" aria-label="已核对合同对应关系">已核对，这份合同对应当前项目</ElCheckbox>
        <ElAlert v-if="error" :title="error" type="error" :closable="false" />
      </ElForm>
      <template #footer><ElButton :disabled="busy" @click="target=undefined">取消</ElButton><ElButton type="primary" native-type="submit" form="project-contract-link-form" :disabled="!confirmed || !role.trim()" :loading="busy">确认关联</ElButton></template>
    </AdminDialog>
  </section>
</template>
<style scoped>
.linked-contracts { display:grid; gap:14px; min-width:0; padding:12px 0; }
.candidates { min-width:0; }
.candidates h3 { margin:0 0 8px; font-size:15px; }
.candidates p,.candidate-identity small,.candidate-identity p,.candidate-table small { color:var(--muted); font-size:12px; }
.candidate-table { width:100%; border-spacing:0; table-layout:fixed; font-size:13px; }
.candidate-table th,.candidate-table td { padding:10px; text-align:start; border-bottom:1px solid var(--line); overflow-wrap:anywhere; }
.candidate-table th { background:var(--surface-quiet); font-weight:500; font-size:12px; }
.candidate-table th:nth-child(2) { width:25%; }
.candidate-table th:nth-child(3) { width:90px; }
.candidate-table small,.candidate-identity small { display:block; margin-top:3px; }
.candidate-identity p { margin:4px 0 10px; }
.candidate-identity { overflow-wrap:anywhere; }
@container project-workspace (max-width:610px) {
 .candidate-table thead { position:absolute; width:1px; height:1px; clip-path:inset(50%); overflow:hidden; }
 .candidate-table,.candidate-table tbody { display:block; }
 .candidate-table tr { display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:center; padding:10px 4px; gap:3px 8px; border-bottom:1px solid var(--line); }
 .candidate-table td { padding:0; border:0; }
 .candidate-table td:nth-child(2) { grid-column:1; color:var(--muted); font-size:12px; }
 .candidate-table td:nth-child(3) { grid-column:2; grid-row:1 / 3; }
}
</style>
