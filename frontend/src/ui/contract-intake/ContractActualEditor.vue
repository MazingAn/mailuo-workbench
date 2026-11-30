<script setup lang="ts">
import { nextTick, onMounted, ref, useId, watch } from 'vue'
import { ElAlert, ElButton, ElDatePicker, ElInput } from 'element-plus'

import type { ContractActualEditorProps } from './contract-actual-editor'

const props = defineProps<ContractActualEditorProps>()
const emit = defineEmits<{ close: []; save: [date: string, evidence: string]; clear: [] }>()
const root = ref<HTMLFormElement>()
onMounted(() => { if (props.inline) void nextTick(() => root.value?.querySelector('input')?.focus()) })
const date = ref(props.initialDate ?? null)
const evidence = ref(props.initialEvidence ?? '')
const projection = ref<{ label: string; before?: string | null; after?: string | null }[]>([])
const previewing = ref(false)
const previewFailed = ref(false)
const dateTouched = ref(false), evidenceTouched = ref(false)
const fieldId = useId()

watch(date, (value, _, cleanup) => {
  projection.value = []
  previewFailed.value = false
  previewing.value = false
  if (!value || !props.previewImpact) return
  const preview = props.previewImpact
  let cancelled = false
  previewing.value = true
  const timer = window.setTimeout(async () => {
    try {
      const result = await preview(value)
      if (!cancelled) projection.value = result
    } catch {
      if (!cancelled) previewFailed.value = true
    } finally { if (!cancelled) previewing.value = false }
  }, 180)
  cleanup(() => { cancelled = true; window.clearTimeout(timer) })
}, { immediate: true })

function save() {
  if (!props.busy && date.value && evidence.value.trim()) emit('save', date.value, evidence.value.trim())
}
</script>

<template>
  <form ref="root" class="contract-actual-editor" :class="{ 'is-inline': inline }" aria-label="补录实际记录" @submit.prevent="save" @keydown.esc.stop="!busy && emit('close')">
    <p class="contract-actual-caption">{{ label }} · {{ initialDate ? '修改实际记录' : '补充实际记录' }}</p>
    <div class="contract-actual-fields">
      <label :class="{ invalid: dateTouched && !date }"><span>实际日期 <b aria-hidden="true">*</b></span>
        <ElDatePicker v-model="date" value-format="YYYY-MM-DD" placeholder="选择实际日期" aria-label="实际日期" aria-required="true"
          :aria-invalid="dateTouched && !date" :aria-describedby="dateTouched && !date ? fieldId + '-date' : undefined" :disabled="busy" @blur="dateTouched = true" />
        <small v-if="dateTouched && !date" :id="fieldId + '-date'" role="status">请选择实际日期</small>
      </label>
      <label :class="{ invalid: evidenceTouched && !evidence.trim() }"><span>依据 <b aria-hidden="true">*</b></span>
        <ElInput v-model="evidence" :type="inline ? 'text' : 'textarea'" :rows="3" :maxlength="limit" :show-word-limit="!inline" aria-label="实际日期依据" aria-required="true"
          :aria-invalid="evidenceTouched && !evidence.trim()" :aria-describedby="evidenceTouched && !evidence.trim() ? fieldId + '-evidence' : undefined"
          placeholder="例如验收单、邮件或回单编号" :disabled="busy" @blur="evidenceTouched = true" />
        <small v-if="evidenceTouched && !evidence.trim()" :id="fieldId + '-evidence'" role="status">请填写可以核对实际日期的依据</small>
      </label>
    </div>
    <section v-if="affected?.length" class="contract-impact-preview" aria-label="受影响的日期">
      <small v-if="previewing" role="status">正在预览重算结果…</small>
      <small v-else-if="previewFailed">暂时无法预览，保存后会重算。</small>
      <dl v-if="projection.length"><div v-for="row in projection" :key="row.label"><dt>{{ row.label }}</dt><dd><span :class="{ 'has-date': row.before }">{{ row.before || '待确认' }}</span><span aria-hidden="true"> → </span><b>{{ row.after || '仍待核对' }}</b></dd></div></dl>
      <p v-else>{{ affected.join('、') }}</p>
    </section>
    <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
    <footer>
      <ElButton v-if="canClear && initialDate" text type="danger" :disabled="busy" @click="emit('clear')">清除实际记录</ElButton>
      <ElButton text :disabled="busy" @click="emit('close')">取消</ElButton>
      <ElButton type="primary" :disabled="busy || !date || !evidence.trim()" :loading="busy" native-type="submit">确认并重算</ElButton>
    </footer>
  </form>
</template>
<style scoped>
.contract-actual-editor { display: grid; gap: var(--space-3); min-width: 0; }
.contract-actual-editor.is-inline { padding: var(--space-4); background: var(--surface); border: 1px solid var(--line); border-radius: 8px; font-size: 13px; }
.contract-actual-caption { margin: 0; color: var(--muted); font-size: 12px; }
.contract-actual-fields { display: grid; grid-template-columns: minmax(0,1fr); gap: var(--space-3); }
.is-inline .contract-actual-fields { grid-template-columns: repeat(2,minmax(0,1fr)); gap: 10px; }
.contract-actual-fields label { display: grid; gap: 7px; min-width: 0; color: var(--text); font-size: 13px; }
.contract-actual-fields label > span { font-weight: 600; }
.contract-actual-fields label b, .contract-actual-fields .invalid small { color: var(--el-color-danger-dark-2); }
.contract-actual-fields .invalid :deep(:is(.el-input__wrapper,.el-textarea__inner)) { box-shadow: 0 0 0 1px var(--el-color-danger) inset; }
.contract-actual-fields :deep(.el-input__wrapper:focus-within), .contract-actual-fields :deep(.el-textarea__inner:focus) { outline: 2px solid var(--brand); outline-offset: 1px; }
.contract-actual-fields :deep(.el-date-editor) { width: 100%; }
.contract-actual-fields :deep(.el-input__wrapper) { box-shadow: 0 0 0 1px var(--line) inset; background: var(--surface); padding-inline: 9px; }
.contract-actual-fields :deep(.el-input__inner) { height: 32px; }
.contract-impact-preview { color: var(--muted); font-size: 11px; }
.contract-impact-preview dl { display: grid; grid-template-columns: repeat(auto-fit,minmax(125px,1fr)); gap: 10px; margin: 0; }
.contract-impact-preview dd { margin: var(--space-1) 0 0; font-variant-numeric: tabular-nums; font-size: 12px; }
.contract-impact-preview dd > span:first-child { color: var(--muted); }
.contract-impact-preview .has-date { text-decoration: line-through; }
.contract-impact-preview b { font-weight: 500; color: var(--text); }
.contract-impact-preview p { margin: 0; }
footer { display: flex; justify-content: flex-end; flex-wrap: wrap; align-items: center; gap: 9px; border-top: 1px solid var(--line); padding-top: var(--space-3); }
footer .el-button + .el-button { margin-left: 0; }
footer .el-button { font-size: 12px; }
@media(max-width:520px) { .is-inline .contract-actual-fields { grid-template-columns: minmax(0,1fr); } }
</style>
