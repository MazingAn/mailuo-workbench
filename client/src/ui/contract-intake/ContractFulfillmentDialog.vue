<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import { computed, onMounted, ref, shallowRef } from 'vue'
import { Check, EditPen, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElDatePicker, ElForm, ElFormItem, ElInput, ElMessage, ElOption, ElSelect, ElTag } from 'element-plus'
import type { FulfillmentView, IntakeRecord, RecordedFulfillmentStatus } from '../../api/contract-intake'
import { errorMessage } from '../../api/workstation'
import { displayContractNumber, fulfillmentLabels, fulfillmentTag, isClosingContract, loadContractFulfillment, updateContractFulfillment } from '../../application/contract-intake'

const props = defineProps<{ contract: Pick<IntakeRecord, 'id' | 'number' | 'title'> }>()
const emit = defineEmits<{ close: []; saved: [id: string] }>()
const view = shallowRef<FulfillmentView>()
const editing = ref(false)
const status = ref<RecordedFulfillmentStatus | ''>('')
const effectiveOn = ref<string | null>(null)
const note = ref('')
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const history = computed(() => [...(view.value?.state.history ?? [])].reverse())
const canSave = computed(() => !!status.value && (!isClosingContract(status.value) || !!note.value.trim()))
const recordedAt = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'short' })

function apply(result: FulfillmentView) {
  view.value = result
  status.value = ''
  effectiveOn.value = null
  note.value = ''
}

async function load() {
  loading.value = true
  error.value = ''
  try { apply(await loadContractFulfillment(props.contract.id)) }
  catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}
onMounted(load)

async function submit() {
  if (!view.value || !status.value || !canSave.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    apply(await updateContractFulfillment(props.contract.id, {
      version: view.value.state.version, status: status.value, effectiveOn: effectiveOn.value, note: note.value.trim() || null,
    }))
    ElMessage.success('履约状态已更新')
    editing.value = false
    emit('saved', props.contract.id)
  } catch (failure) { error.value = errorMessage(failure) }
  finally { saving.value = false }
}
</script>

<template>
  <AdminDialog :model-value="true" title="履约状态" class="admin-theme admin-dialog" width="min(650px, 94vw)"
    append-to-body align-center modal-class="admin-dialog-overlay" :show-close="!saving"
    :close-on-click-modal="!saving" :close-on-press-escape="!saving" @update:model-value="!$event && emit('close')">
    <header class="status-contract">
      <p>合同编号　{{ displayContractNumber(contract.number) || '未登记' }}</p>
      <h2>{{ contract.title || '未登记合同标题' }}</h2>
    </header>
    <p v-if="loading" role="status">正在读取履约状态…</p>
    <ElAlert v-if="error" class="admin-form-error" type="error" :title="error" :closable="false" show-icon />

    <template v-if="view && !loading">
      <section class="status-overview" aria-label="当前履约状态">
        <div class="status-current">
          <div class="status-label">当前状态</div>
          <ElTag size="large" effect="light" :type="fulfillmentTag(view.state.status)">{{ fulfillmentLabels[view.state.status] }}</ElTag>
        </div>
        <dl class="status-dates">
          <div><dt>状态生效日期</dt><dd>{{ view.state.effectiveOn || '未登记' }}</dd></div>
          <div><dt>合同签署日期</dt><dd>{{ view.state.signedOn || '未登记' }}</dd></div>
        </dl>
      </section>
      <div v-if="view.nextStatuses.length" class="status-actions">
        <ElButton v-if="!editing" type="primary" :icon="EditPen" @click="editing = true">变更履约状态</ElButton>
        <h3 v-else>变更履约状态</h3>
      </div>
      <ElForm v-if="editing && view.nextStatuses.length" class="admin-form status-form" label-position="top" :disabled="saving" @submit.prevent="submit">
        <div class="admin-form-grid">
          <ElFormItem label="变更为" required>
            <ElSelect v-model="status" aria-label="变更为" placeholder="选择下一状态" popper-class="admin-theme admin-select-menu">
              <ElOption v-for="option in view.nextStatuses" :key="option" :value="option" :label="fulfillmentLabels[option]" />
            </ElSelect>
          </ElFormItem>
          <ElFormItem label="状态生效日期">
            <ElDatePicker v-model="effectiveOn" value-format="YYYY-MM-DD" placeholder="已知时填写" />
          </ElFormItem>
        </div>
        <ElFormItem :label="isClosingContract(status) ? '完结或终止依据' : '变更说明'" :required="isClosingContract(status)">
          <ElInput v-model="note" type="textarea" :rows="2" :maxlength="500" :placeholder="isClosingContract(status) ? '填写验收单号、终止协议编号等依据' : '填写本次状态变更的依据（选填）'" />
        </ElFormItem>
        <div class="admin-form-actions">
          <ElButton v-if="error" class="admin-action" :icon="RefreshRight" plain @click="load">读取最新状态</ElButton>
          <ElButton class="admin-action" @click="editing = false; apply(view); error = ''">取消</ElButton>
          <ElButton class="admin-action" :icon="Check" type="primary" native-type="submit" :loading="saving" :disabled="!canSave">
            保存状态
          </ElButton>
        </div>
      </ElForm>
      <section class="status-history" aria-label="履约变更记录">
        <h3>变更记录<span v-if="history.length">{{ history.length }} 条</span></h3>
        <p v-if="!history.length" class="status-label">暂无变更记录</p>
        <ol v-else>
          <li v-for="(event, index) in history" :key="event.recordedAt + '-' + index">
            <div class="status-event-heading">
              <strong><span v-if="event.from">{{ fulfillmentLabels[event.from] }} → </span>{{ fulfillmentLabels[event.status] }}</strong>
              <small v-if="event.effectiveOn">{{ event.effectiveOn }} 生效</small>
            </div>
            <p v-if="event.note" class="status-note">{{ event.note }}</p>
            <small>登记于 {{ recordedAt.format(new Date(event.recordedAt)) }}</small>
          </li>
        </ol>
      </section>
    </template>
    <div v-else-if="error && !loading" class="admin-form-actions">
      <ElButton class="admin-action" :icon="RefreshRight" plain @click="load">重新读取</ElButton>
    </div>
  </AdminDialog>
</template>

<style scoped>
.status-contract { margin-bottom: var(--space-4); overflow-wrap: anywhere; }
.status-contract p, .status-overview dt, .status-label, .status-history small, .status-history h3 span { color: var(--muted); font-size: 12px; }
.status-contract p, .status-overview :is(dl, dd), .status-history ol { margin: 0; }
.status-contract h2 { color: var(--text); margin: 4px 0 0; font-size: 21px; font-weight: 650; line-height: 1.4; }
.status-overview { display: grid; grid-template-columns: minmax(90px, .75fr) minmax(0, 2fr); align-items: center; gap: var(--space-4); padding: var(--space-4) var(--space-5); border-radius: 8px; background: var(--brand-soft); }
.status-current .el-tag { margin-top: 5px; font-size: 15px; font-weight: 600; }
.status-dates { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-4); }
.status-dates dd { margin-top: 5px; font-size: 15px; font-variant-numeric: tabular-nums; color: var(--text); font-weight: 550; }
.status-actions { margin-top: var(--space-4); }
.status-actions h3, .status-history h3 { margin: 0; color: var(--text); font-size: 15px; font-weight: 600; }
.status-form { margin-top: var(--space-3); }
.status-form :deep(.el-date-editor.el-input) { width: 100%; }
.status-form .admin-form-actions { padding-block-start: 0; border: 0; }
.status-history { margin-top: var(--space-5); padding-top: var(--space-4); border-top: 1px solid var(--line); }
.status-history h3 span { margin-inline-start: 8px; font-weight: 400; }
.status-history ol { list-style: none; padding: 0; margin-top: var(--space-4); }
.status-history li { position: relative; padding: 0 0 var(--space-4) 19px; margin-left: 4px; overflow-wrap: anywhere; }
.status-history li:not(:last-child) { border-left: 1px solid var(--line); }
.status-history li:last-child { padding-bottom: 0; }
.status-history li::before { content: ''; position: absolute; left: -4px; top: 5px; width: 7px; height: 7px; border-radius: 50%; background: var(--el-border-color-hover); }
.status-history li:first-child::before { background: var(--brand); }
.status-event-heading { display: flex; flex-wrap: wrap; gap: 2px var(--space-3); align-items: baseline; }
.status-event-heading strong { font-weight: 600; color: var(--text); }
.status-event-heading strong span { color: var(--muted); font-weight: 400; }
.status-note { white-space: pre-wrap; margin: 5px 0; line-height: 1.5; }
@media (max-width: 550px) {
  .status-overview { grid-template-columns: minmax(0, 1fr); gap: var(--space-3); }
  .status-form .admin-form-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
