<script setup lang="ts">
import { ElDrawer } from 'element-plus'
defineOptions({ inheritAttrs: false })
</script>

<template>
  <ElDrawer class="admin-theme admin-drawer" modal-class="admin-dialog-overlay" append-to-body v-bind="$attrs">
    <template v-for="(_, name) in $slots" #[name]="slotProps"><slot :name="name" v-bind="slotProps" /></template>
  </ElDrawer>
</template>
