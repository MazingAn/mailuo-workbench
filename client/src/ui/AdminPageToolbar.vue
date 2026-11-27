<script setup lang="ts">
import type { Component } from 'vue'
import { computed } from 'vue'
import { useRoute } from 'vue-router'

defineProps<{ title: string; titleId: string; icon: Component; count?: number }>()
const route = useRoute()
const eyebrow = computed(() => route.path.startsWith('/organization/') ? '组织与人员' : route.matched.length > 1 ? route.matched[0]?.meta.label : undefined)
</script>

<template>
  <header class="admin-page-toolbar">
    <div class="admin-toolbar mw-page-heading">
      <div><span v-if="eyebrow && eyebrow !== title" class="mw-eyebrow">{{ eyebrow }}</span>
      <h1 :id="titleId" class="admin-heading">{{ title }}<span v-if="count !== undefined">{{ count }}</span></h1>
      <slot name="title-meta" /></div>
      <div v-if="$slots.actions" class="admin-toolbar-actions"><slot name="actions" /></div>
    </div>
    <div v-if="$slots.sections" class="admin-toolbar-sections"><slot name="sections" /></div>
    <div v-if="$slots.filters" class="admin-filter-toolbar mw-table-controls"><slot name="filters" /><slot name="filter-actions" /></div>
  </header>
</template>
