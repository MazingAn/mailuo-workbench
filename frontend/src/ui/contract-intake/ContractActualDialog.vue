<script setup lang="ts">
import AdminDialog from '../primitives/AdminDialog.vue'
import {  } from 'element-plus'
import ContractActualEditor from './ContractActualEditor.vue'
import type { ContractActualEditorProps } from './contract-actual-editor'
const props = defineProps<ContractActualEditorProps>()
const emit = defineEmits<{ close: []; save: [date: string, evidence: string]; clear: [] }>()
</script>
<template>
  <AdminDialog :model-value="true" class="admin-theme admin-dialog" modal-class="admin-dialog-overlay"
    :title="initialDate ? '修改实际记录' : '补录实际记录'" :width="affected?.length ? 'min(580px, 92vw)' : 'min(480px, 92vw)'"
    append-to-body :close-on-click-modal="!busy" :close-on-press-escape="!busy" :show-close="!busy"
    @update:model-value="!$event && !busy && emit('close')">
    <ContractActualEditor v-bind="props" @close="emit('close')" @save="(date, evidence) => emit('save', date, evidence)" @clear="emit('clear')" />
  </AdminDialog>
</template>
