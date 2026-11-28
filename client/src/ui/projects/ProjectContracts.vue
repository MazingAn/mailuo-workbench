<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElCheckbox, ElForm, ElFormItem, ElInput, ElTable, ElTableColumn } from 'element-plus'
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
const loading = ref(false), busy = ref(false), error = ref(''), more = ref(false), nextOffset = ref(0)
const role = ref('主合同'), note = ref(''), confirmed = ref(false)
function recheck(item: ProjectContractSummary) {
  choose({contractId:item.id,title:item.title,number:item.number,revision:item.revision,customerId:'',score:0,reasons:['已关联合同发生更新，请重新核对对应关系']})
}
async function load(append = false) {
  loading.value = true; error.value = ''
  try {
    const page = await projectActions.candidates(project.value.id, append ? nextOffset.value : 0)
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
onMounted(() => load())
</script>

<template>
  <section aria-label="项目关联合同">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ProjectContractSummaryCard :view="view" :active="active" @updated="emit('updated', $event)">
      <template #management="{link, contract}">
        <footer class="project-contract-controls"><span>{{ new Date(link.confirmedAt).toLocaleDateString('zh-CN') }} 确认 · 已核对版本 {{ link.revision }}</span>
          <ElButton v-if="canManage && contract.revision !== link.revision" link type="primary" :disabled="busy" @click="recheck(contract)">重新核对</ElButton>
          <ElButton v-if="canManage" link :disabled="busy" @click="unlink(link.contractId)">解除关联</ElButton>
        </footer>
      </template>
    </ProjectContractSummaryCard>
    <div class="admin-section-toolbar project-section"><h2 class="admin-section-heading">候选合同</h2><ElButton :loading="loading" @click="load()">重新查找</ElButton></div>
    <ElTable class="admin-table" :data="unlinked" row-key="contractId" empty-text="当前页没有待核对的匹配合同">
      <ElTableColumn label="合同名称与匹配理由" min-width="280"><template #default="{ row }"><strong>{{ row.title }}</strong><p class="project-candidate-reasons">{{ row.reasons.join(' · ') }}</p></template></ElTableColumn>
      <ElTableColumn prop="number" label="合同编号" min-width="160" />
      <ElTableColumn v-if="canManage" label="操作" width="100"><template #default="{ row }">
        <ElButton link type="primary" :disabled="busy" @click="choose(row as ContractCandidate)">核对关联</ElButton></template></ElTableColumn>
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
