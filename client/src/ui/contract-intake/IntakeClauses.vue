<script setup lang="ts">
import { Delete, Plus } from '@element-plus/icons-vue'
import { ElButton, ElInput } from 'element-plus'
import type { IntakeClause } from '../../api/contract-intake'

const rows = defineModel<IntakeClause[]>({ required: true })
defineProps<{ title: string; textLabel: string; dueHint: string }>()
</script>

<template>
  <section class="intake-clauses" :aria-label="title">
    <div class="clause-toolbar">
      <h3>{{ title }}</h3>
      <ElButton :icon="Plus" plain class="admin-action"
        @click="rows.push({ text: '', due: '', source: '' })">添加一条</ElButton>
    </div>
    <p v-if="!rows.length" class="clause-empty">暂无条款</p>
    <div v-for="(row, index) in rows" :key="index" class="clause-row">
      <label>
        {{ textLabel }}
        <ElInput v-model="row.text" type="textarea" :autosize="{ minRows: 2, maxRows: 4 }" :maxlength="1000" />
      </label>
      <label>
        约定时间
        <ElInput v-model="row.due" :placeholder="dueHint" :maxlength="300" />
      </label>
      <details><summary>原文出处</summary>
        <ElInput v-model="row.source" placeholder="例如第 3 页" :maxlength="240" />
      </details>
      <ElButton :icon="Delete" text type="danger" :aria-label="'删除第 ' + (index + 1) + ' 条'" @click="rows.splice(index, 1)" />
    </div>
  </section>
</template>

<style scoped>
.intake-clauses { min-width: 0; }
.clause-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.clause-toolbar h3 { margin: 0; font-size: 14px; font-weight: 600; }
.clause-empty { margin: var(--space-2) 0 0; color: var(--el-text-color-secondary); font-size: 13px; }
.clause-row {
  display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1.3fr) minmax(0, 1fr) auto;
  align-items: start; gap: var(--space-2); margin-top: var(--space-2); padding: 10px;
  border: 1px solid var(--el-border-color-lighter); border-radius: var(--el-border-radius-base);
}
.clause-row label { min-width: 0; display: grid; gap: var(--space-1); font-size: 12px; color: var(--el-text-color-regular); }
.clause-row > .el-button { margin-top: 18px; }
@media (max-width: 900px) { .clause-row { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
