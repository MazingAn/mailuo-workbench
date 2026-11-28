<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { RouterLink } from 'vue-router'
import { ElButton, ElInput } from 'element-plus'
import type { ContractProjectConfirmation, ContractProjectDraft, ContractProjectReceipt, ContractProjectReview } from '../api/chat-actions'
import { errorMessage } from '../api/workstation'
import { confirmContractProject, reviewContractProject } from '../application/chat-actions'

const props = defineProps<{ draft: ContractProjectDraft; conversationId: string; turnId: string }>()
const emit = defineEmits<{ loaded: [] }>()
const root = ref<HTMLElement>()
const data = shallowRef<ContractProjectReview>(), receipt = shallowRef<ContractProjectReceipt>()
const busy = ref(false), error = ref(''), hint = ref('')
const mode = computed(() => data.value?.candidates.length ? 'LINK' : 'CREATE')
const projectId = ref(''), projectName = ref(''), organizationId = ref('')
const target = computed(() => data.value?.candidates.find(item => item.projectId === projectId.value))
const canConfirm = computed(() => !busy.value && !error.value && !receipt.value && data.value &&
  (mode.value === 'LINK' ? !!target.value?.canManage : !!projectName.value.trim() && !!organizationId.value))

async function load() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const item = await reviewContractProject(props.conversationId, props.turnId, props.draft.fields.contractId)
    const previous = data.value
    data.value = item
    receipt.value = item.receipt ?? undefined
    if (receipt.value) return
    const manageable = item.candidates.filter(candidate => candidate.canManage)
    if (!manageable.some(candidate => candidate.projectId === projectId.value))
      projectId.value = manageable.length === 1 ? manageable[0].projectId : ''
    if (!previous || projectName.value === previous.suggestedName) projectName.value = item.suggestedName
    if (!item.organizations.some(org => org.id === organizationId.value))
      organizationId.value = item.organizations.length === 1 ? item.organizations[0].id : ''
  } catch (failure) {
    // A permission failure on refresh must also clear the previously returned business details.
    data.value = undefined
    receipt.value = undefined
    projectId.value = ''; projectName.value = ''; organizationId.value = ''
    error.value = errorMessage(failure)
  } finally {
    busy.value = false
    emit('loaded')
  }
}

async function submit() {
  const item = data.value
  if (!item || !canConfirm.value) return
  let input: ContractProjectConfirmation
  if (mode.value === 'LINK') {
    const project = target.value
    if (!project) return
    input = {mode:'LINK', projectId:project.projectId, projectVersion:project.projectVersion, contractRevision:item.contractRevision, confirmed:true}
  } else {
    input = {mode:'CREATE', projectName:projectName.value.trim(), organizationId:organizationId.value, contractRevision:item.contractRevision, confirmed:true}
  }
  busy.value = true
  error.value = ''; hint.value = ''
  try {
    receipt.value = await confirmContractProject(props.conversationId, props.turnId, item.contractId, input)
  } catch (failure) {
    error.value = errorMessage(failure)
  } finally {
    busy.value = false
  }
}
function review() {
  root.value?.scrollIntoView({block:'nearest'})
  root.value?.focus({preventScroll:true})
  hint.value = receipt.value ? '本轮已办理，可打开项目核对。' : '请在卡内核对项目，再点击确认按钮。'
}
defineExpose({review})
onMounted(() => void load())
</script>

<template>
  <section ref="root" class="contract-project-card" tabindex="-1" aria-label="合同关联项目" :aria-busy="busy">
    <header><strong>合同关联项目</strong><span role="status">{{ receipt ? '已办理' : busy ? '正在核对' : error ? '需重新核对' : '待确认' }}</span></header>
    <p class="contract-heading">{{ data?.contractTitle || draft.fields.contractTitle }} <small v-if="data?.contractNumber">{{ data.contractNumber }}</small></p>
    <template v-if="receipt">
      <p>{{ receipt.mode === 'CREATE' ? '已新建项目草稿并关联合同' : '已确认合同关联' }} · <strong>{{ receipt.projectName }}</strong></p>
      <RouterLink :to="{name:'project-detail',params:{id:receipt.projectId},query:{step:'contracts'}}">查看关联项目</RouterLink>
    </template>
    <template v-else-if="data">
      <fieldset :disabled="busy || !!error">
        <legend>{{ data.candidates.length ? '选择要关联的项目' : '当前没有匹配的可办理项目' }}</legend>
        <label v-for="candidate in data.candidates" :key="candidate.projectId" class="choice">
          <input v-model="projectId" type="radio" :disabled="!candidate.canManage" :name="'contract-project-'+turnId" :value="candidate.projectId" />
          <span><strong>{{ candidate.projectName }}</strong><small>{{ [candidate.organizationName,candidate.ownerName,candidate.alreadyLinked ? '已关联' : '',candidate.canManage ? '' : '只读'].filter(Boolean).join(' · ') }}</small>
            <small>{{ candidate.reasons.join(' · ') }}</small><small>项目编号 {{ candidate.projectId }}</small></span>
        </label>
        <template v-if="mode==='CREATE' && data.organizations.length">
          <div class="create-fields">
            <label>项目名称<ElInput v-model="projectName" aria-label="项目名称" :maxlength="200" :disabled="busy || !!error" /></label>
            <label>归属部门<select v-model="organizationId" aria-label="归属部门"><option disabled value="">请选择归属部门</option>
              <option v-for="org in data.organizations" :key="org.id" :value="org.id">{{ org.name }}</option></select></label>
          </div>
          <dl><dt>负责人</dt><dd>{{ data.ownerName }}</dd><dt>客户</dt><dd>{{ data.customerName || '合同未指定客户' }}</dd>
            <dt>建档模板</dt><dd>{{ data.templateName }} · 草稿</dd></dl>
        </template>
        <p v-if="!data.organizations.length && !data.candidates.length">当前账号没有可用于新建项目的部门。</p>
        <p v-if="data.candidates.length && !data.candidates.some(item => item.canManage)">请由有权维护候选项目的员工确认关联。</p>
      </fieldset>
      <ElButton v-if="!error && (data.candidates.length || data.organizations.length)" type="primary" :loading="busy" :disabled="!canConfirm" @click="submit">
        {{ mode==='CREATE' ? '确认新建并关联' : '确认关联' }}
      </ElButton>
    </template>
    <p v-if="error" role="alert">{{ error }} <ElButton link :disabled="busy" @click="load">重新核对</ElButton></p>
    <p v-if="hint" role="status">{{ hint }}</p>
  </section>
</template>

<style scoped>
.contract-project-card { width: 100%; max-width: 640px; box-sizing: border-box; display: grid; gap: 10px; padding: 14px 16px; background: var(--panel,#fff); border: 1px solid var(--line); border-radius: 10px; overflow-wrap: anywhere; }
header { display: flex; justify-content: space-between; align-items: baseline; gap: 10px; }
header span, small, dt { color: var(--muted); font-size: 12px; }
p, dl, dd { margin: 0; }
.contract-heading { font-weight: 600; }
.contract-heading small { font-weight: 400; }
fieldset { display: grid; gap: 6px; border: 0; padding: 0; margin: 0; min-width: 0; }
legend { padding: 0; margin-bottom: 6px; color: var(--muted); font-size: 13px; }
.choice { display: flex; gap: 8px; align-items: flex-start; padding: 8px; border: 1px solid var(--line); border-radius: 6px; cursor: pointer; }
.choice:has(:checked) { border-color: var(--brand); background: var(--brand-soft); }
.choice small { display: block; }
.choice input { accent-color: var(--brand); }
.create-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(170px,100%), 1fr)); gap: 8px; }
.create-fields label { display: grid; gap: 4px; font-size: 13px; }
select { min-width: 0; width: 100%; min-height: 32px; padding: 4px 8px; border: 1px solid var(--line); color: inherit; border-radius: 4px; font: inherit; background: var(--panel,#fff); }
dl { display: grid; grid-template-columns: auto 1fr; gap: 3px 10px; font-size: 13px; align-items: baseline; }
.el-button, a { justify-self: start; } a { color: var(--brand); text-underline-offset: 3px; }
[role=alert] { color: var(--el-color-danger); }
</style>
