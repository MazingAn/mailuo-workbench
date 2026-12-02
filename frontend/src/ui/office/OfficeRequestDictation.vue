<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElButton, ElInput } from 'element-plus'
import type { OfficeDetails, OfficeKind } from '../../api/office-requests'
import { errorMessage } from '../../api/workstation'
import { draftOfficeRequest } from '../../application/office-requests'
import ProjectDictation from '../projects/ProjectDictation.vue'

type Suggestion = Partial<OfficeDetails> & { kind: OfficeKind }
const props = defineProps<{ active: boolean; disabled: boolean }>()
const emit = defineEmits<{ apply: [fields: Suggestion] }>()
const opened = ref(false)
const source = ref('')
const pending = ref(false)
const recording = ref(false)
const suggestion = ref<Suggestion>()
const error = ref('')
const labels: Record<keyof OfficeDetails,string> = { kind:'申请类型', reason:'事由', amount:'报销金额（元）', voucher:'凭据',
  startAt:'开始时间', endAt:'结束时间', leaveType:'假别', overtimeBasis:'调休依据' }
const kinds: Record<OfficeKind,string> = { REIMBURSEMENT:'报销', LEAVE:'请假', COMP_TIME:'调休' }
const entries = computed(() => {
  const fields = suggestion.value
  return fields ? Object.entries(labels).flatMap(([name,label]) => {
    const value = name === 'kind' ? kinds[fields.kind] : fields[name as keyof OfficeDetails]
    return value ? [{label,value}] : []
  }) : []
})
let revision = 0
function invalidate() {
  revision++
  pending.value = false
  suggestion.value = undefined
  error.value = ''
}
watch(source, invalidate, { flush: 'sync' })
watch(() => props.disabled, disabled => { if (disabled) invalidate() })
watch(() => props.active, active => { if (!active) { invalidate(); recording.value = false } })
onBeforeUnmount(invalidate)
async function prepare() {
  const text = source.value.trim()
  if (!text || pending.value || props.disabled) return
  invalidate()
  const version = revision
  pending.value = true
  try {
    const fields = await draftOfficeRequest(text)
    if (version === revision) suggestion.value = fields
  } catch (failure) {
    if (version === revision) error.value = errorMessage(failure) + '。可继续手填申请。'
  } finally { if (version === revision) pending.value = false }
}
function accept() {
  if (!suggestion.value || props.disabled) return
  emit('apply', suggestion.value)
  suggestion.value = undefined
  opened.value = false
}
function toggle() {
  opened.value = !opened.value
  if (!opened.value) { invalidate(); recording.value = false }
}
</script>
<template>
  <div class="office-dictation">
    <ElButton link type="primary" :aria-expanded="opened" @click="toggle">{{ opened ? '收起原话' : '从原话起草' }}</ElButton>
    <div v-if="opened && active" class="office-source">
      <ElInput v-model="source" type="textarea" :rows="2" maxlength="2000" aria-label="申请原话" placeholder="说说想申请什么，或把原话粘贴在这里" />
      <div class="office-source-actions">
        <ProjectDictation label="说一句" context-key="office-request" :disabled="disabled || pending"
          @text="source = [source, $event].filter(Boolean).join(' ').slice(0,2000)" @busy="recording = $event" />
        <ElButton size="small" :loading="pending" :disabled="!source.trim() || disabled || recording" @click="prepare">整理字段</ElButton>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
      <template v-if="suggestion">
        <dl><template v-for="field in entries" :key="field.label"><dt>{{ field.label }}</dt><dd>{{ field.value }}</dd></template></dl>
        <ElButton size="small" type="primary" plain @click="accept">采用草稿并补全空项</ElButton>
      </template>
    </div>
  </div>
</template>
<style scoped>
.office-dictation { margin-bottom: 12px; }
.office-source { display: grid; gap: 8px; margin-top: 8px; }
.office-source-actions { display: flex; flex-wrap: wrap; align-items: start; gap: 8px; }
.office-source dl { display: grid; grid-template-columns: auto 1fr; gap: 6px 12px; margin: 0; font-size: 13px; }
.office-source dd { margin: 0; overflow-wrap: anywhere; white-space: pre-wrap; }
.office-source dt { color: var(--el-text-color-secondary); }
.office-source p { margin: 0; color: var(--el-color-danger); }
.office-source > .el-button { justify-self: start; }
</style>
