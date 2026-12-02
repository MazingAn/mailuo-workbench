<script setup lang="ts">
import type { Component } from 'vue'

defineProps<{ title: string; titleId: string; icon: Component; count?: number }>()
</script>

<template>
  <header class="admin-page-toolbar">
    <div class="admin-toolbar mw-page-heading">
      <div><h1 :id="titleId" class="admin-heading"><component :is="icon" class="admin-title-icon" aria-hidden="true" />{{ title }}<span v-if="count !== undefined">{{ count }}</span></h1>
      <slot name="title-meta" /></div>
      <div v-if="$slots.actions" class="admin-toolbar-actions"><slot name="actions" /></div>
    </div>
    <div v-if="$slots.sections" class="admin-toolbar-sections"><slot name="sections" /></div>
    <div v-if="$slots.filters" class="admin-filter-toolbar mw-table-controls"><slot name="filters" /><slot name="filter-actions" /></div>
  </header>
</template>
