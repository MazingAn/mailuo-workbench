<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { Setting } from '@element-plus/icons-vue'
import { ChevronRight } from 'lucide-vue-next'
import { ElBreadcrumb, ElBreadcrumbItem, ElIcon } from 'element-plus'

const route = useRoute()
const crumbs = computed(() => route.matched.flatMap(record => record.meta.label
  ? [{ label: record.meta.label, icon: record.meta.icon ?? Setting, to: record.meta.breadcrumbLink }] : []))
</script>

<template>
  <nav aria-label="面包屑" class="breadcrumbs">
    <ElBreadcrumb v-if="crumbs.length" :separator-icon="ChevronRight">
      <ElBreadcrumbItem v-for="(crumb, i) in crumbs" :key="crumb.label"
        :to="i + 1 < crumbs.length && crumb.to !== crumbs[i + 1]?.to ? crumb.to : undefined">
        <span class="breadcrumb-label" :aria-current="i + 1 === crumbs.length ? 'page' : undefined">
          <ElIcon class="navigation-icon" aria-hidden="true"><component :is="crumb.icon" /></ElIcon>
          {{ crumb.label }}
        </span>
      </ElBreadcrumbItem>
    </ElBreadcrumb>
    <span v-else class="breadcrumb-label">
      <ElIcon class="navigation-icon" aria-hidden="true"><Setting /></ElIcon>系统管理
    </span>
  </nav>
</template>
