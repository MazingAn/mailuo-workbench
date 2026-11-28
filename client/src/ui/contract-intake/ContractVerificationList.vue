<script setup lang="ts">
import { EditPen } from '@element-plus/icons-vue'
import { ElButton } from 'element-plus'
import ContractSourceLink from './ContractSourceLink.vue'

defineProps<{
  groups: { label: string; rows: { id: string; label: string; detail: string; source?: string | null; canEdit?: boolean; editId?: string; editLabel?: string }[] }[]
  disabled?: boolean
  canOpenSource?: boolean
  compact?: boolean
  editingId?: string
}>()
const emit = defineEmits<{ edit: [id: string]; openSource: [page?: number, trigger?: HTMLElement] }>()
</script>

<template>
  <section v-if="groups.length" class="contract-verification" :class="{ 'contract-verification-workspace': $slots.heading }" aria-label="待核实清单">
    <h4><slot name="heading">待核实清单</slot></h4>
    <section v-for="group in groups" :key="group.label" class="contract-verification-group">
      <h5>{{ group.label }} <small>{{ group.rows.length }} 项</small></h5>
      <ul>
        <template v-for="row in group.rows" :key="row.id"><li>
          <div><strong>{{ row.label }}</strong><small>{{ row.detail }}</small>
            <details v-if="compact && row.source && canOpenSource" class="contract-evidence"><summary>原文依据</summary>
              <ContractSourceLink :source="row.source" @open="(page, trigger) => emit('openSource', page, trigger)" />
            </details>
          </div>
          <div class="contract-verification-actions">
            <ContractSourceLink v-if="!compact && row.source && canOpenSource" :source="row.source" @open="(page, trigger) => emit('openSource', page, trigger)" />
            <ElButton v-if="row.canEdit !== false" size="small" plain :icon="EditPen" :disabled="disabled"
              :aria-label="row.editLabel || '补录' + row.label" @click="emit('edit', row.editId || row.id)">{{ row.editLabel || '补录' }}</ElButton>
            <small v-else>只读</small>
          </div>
        </li>
        <li v-if="editingId === row.id" class="contract-verification-editor"><slot name="editor" /></li></template>
      </ul>
    </section>
  </section>
</template>

<style scoped>
.contract-verification { display: grid; gap: var(--space-2); }
.contract-verification > h4, .contract-verification-group h5 { margin: 0; }
.contract-verification-group { padding: var(--space-2) var(--space-3); border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.contract-verification-group h5 small, .contract-verification-group li small { color: var(--el-text-color-secondary); font-weight: 400; }
.contract-verification-group ul { padding: 0; margin: 5px 0 0; list-style: none; }
.contract-verification-group li { display: flex; gap: var(--space-2); align-items: center; justify-content: space-between; padding: 6px 0; }
.contract-verification-group li + li { border-top: 1px solid var(--el-border-color-lighter); }
.contract-verification-group li strong { margin-inline-end: var(--space-2); overflow-wrap: anywhere; }
.contract-verification-actions { display: flex; flex: none; gap: var(--space-2); align-items: center; }
.contract-verification-editor { display: block !important; padding: 0 0 10px !important; border: 0 !important; }
.contract-verification-workspace { padding: var(--space-3) 0; border-block: 1px solid var(--line); }
.contract-verification-workspace h4 { font-size: 13px; color: var(--warning); font-weight: 500; }
.contract-verification-workspace h4 strong { color: var(--contract-warning-text); font-variant-numeric: tabular-nums; }
.contract-verification-workspace .contract-verification-group { border: 0; padding: 0; }
.contract-verification-workspace .contract-verification-group li { min-height: 36px; }
.contract-verification-workspace .contract-verification-group li:first-child { padding-top: 0; }
.contract-verification-workspace .contract-verification-group li:last-child { padding-bottom: 0; }
.contract-verification-workspace .el-button.is-plain { color: var(--warning); background: var(--warning-soft); border-color: transparent; }
</style>
