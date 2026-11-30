<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { ElAlert, ElButton, ElMessage } from 'element-plus'
import { BriefcaseBusiness } from 'lucide-vue-next'
import type { WorkbenchEditor } from '../../api/position-workbench'
import { errorMessage } from '../../api/workstation'
import { positionWorkbench } from '../../application/position-workbench'
import AdminDialog from '../primitives/AdminDialog.vue'
import { componentGroups, componentIcon } from './workbench-presentation'

const props = defineProps<{ positionId: string }>()
const emit = defineEmits<{close: []}>()
const data = shallowRef<WorkbenchEditor>(), template = ref(''), selected = ref<string[]>([])
const busy = ref(false), error = ref('')
const groups = computed(() => componentGroups(data.value?.components ?? []))
async function load() {
  busy.value = true; error.value = ''
  try {
    const result = await positionWorkbench.edit(props.positionId)
    data.value = result; template.value = result.configuration.templateId
    selected.value = [...result.configuration.componentIds]
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
function applyTemplate() {
  const model = data.value?.templates.find(t => t.id === template.value)
  if (model) selected.value = [...model.componentIds]
}
async function save() {
  if (!data.value || busy.value) return
  busy.value = true; error.value = ''
  try {
    await positionWorkbench.save(props.positionId,{templateId:template.value, componentIds:[...selected.value], version:data.value.configuration.version})
    ElMessage.success('岗位工作台已保存'); emit('close')
  } catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <AdminDialog :model-value="true" title="配置岗位工作台" width="min(760px,94vw)" :close-on-click-modal="false"
    :show-close="!busy" :close-on-press-escape="!busy" @close="emit('close')">
    <ElAlert v-if="error" :title="error" type="error" :closable="false" />
    <p v-if="busy && !data" role="status">正在读取岗位配置…</p>
    <form v-if="data" id="workbench-edit-form" class="board-editor" @submit.prevent="save">
      <header class="editor-position"><BriefcaseBusiness aria-hidden="true"/><div><strong>{{data.positionName}}</strong><small>岗位编号 {{data.positionId}}</small></div></header>
      <label class="editor-template">岗位模板<select v-model="template" aria-label="岗位模板" :disabled="busy" @change="applyTemplate">
        <option v-for="t in data.templates" :key="t.id" :value="t.id">{{t.label}}</option>
      </select></label>
      <p>切换模板会重置勾选项。员工仅可使用在本人业务权限内的组件。</p>
      <div class="editor-selection"><strong>分配组件</strong><span aria-live="polite">已选 {{selected.length}} 项</span></div>
      <fieldset v-for="group in groups" :key="group.id" :disabled="busy"><legend>{{group.label}}</legend>
        <label v-for="card in group.cards" :key="card.id" :class="{'is-selected':selected.includes(card.id)}">
          <input v-model="selected" type="checkbox" :aria-label="card.label" :value="card.id" />
          <component :is="componentIcon(card.id)" aria-hidden="true" /><span><strong>{{card.label}}</strong><small>{{card.description}}</small></span>
        </label>
      </fieldset>
      <p v-if="!groups.length">当前没有可分配的业务组件。</p>
    </form>
    <template #footer>
      <ElButton v-if="error" :disabled="busy" @click="load">重新读取</ElButton>
      <ElButton :disabled="busy" @click="emit('close')">取消</ElButton>
      <ElButton type="primary" :loading="busy" :disabled="!data" native-type="submit" form="workbench-edit-form">保存工作台</ElButton>
    </template>
  </AdminDialog>
</template>

<style scoped>
.board-editor {display:grid;gap:12px;--editor-blue:var(--action-accent,light-dark(#2459ea,#91b1ff))}
.editor-position,.editor-selection,.board-editor fieldset label {display:flex;align-items:center;gap:10px}
.editor-position {border-bottom:1px solid var(--line);padding-bottom:12px}.editor-position>svg {width:26px;color:var(--editor-blue)}
.editor-position strong {font-size:18px}.board-editor small {display:block;color:var(--muted);font-weight:400;font-size:12px}
.editor-template {display:grid;gap:5px;font-weight:600}.editor-template select {padding:8px;border:1px solid var(--line);border-radius:5px;background:var(--surface);color:inherit;font:inherit}
.editor-selection {justify-content:space-between}.editor-selection span,.board-editor p {font-size:13px;color:var(--muted)}.board-editor p {margin:0}
.board-editor fieldset {border:0;margin:0;padding:0;display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,240px),1fr));gap:4px}
.board-editor legend {font-size:13px;color:var(--muted);margin-bottom:4px}
.board-editor fieldset label {padding:7px 9px;border:1px solid transparent;border-radius:5px;cursor:pointer;line-height:1.45}
.board-editor fieldset label:focus-within,.editor-template select:focus-visible {outline:2px solid var(--editor-blue);outline-offset:-2px}
.board-editor fieldset label:hover {border-color:var(--line)}.board-editor fieldset label.is-selected {background:light-dark(#edf2ff,#23334c)}
.board-editor fieldset svg {width:17px;flex-shrink:0}.board-editor input {accent-color:var(--editor-blue);width:16px;height:16px;flex-shrink:0}
</style>
