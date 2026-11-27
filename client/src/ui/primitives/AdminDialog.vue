<script setup lang="ts">
import { ElDialog } from 'element-plus'
defineOptions({ inheritAttrs: false })
</script>

<template>
  <ElDialog class="admin-theme admin-dialog" modal-class="admin-dialog-overlay" align-center append-to-body v-bind="$attrs">
    <template v-for="(_, name) in $slots" #[name]="slotProps"><slot :name="name" v-bind="slotProps" /></template>
  </ElDialog>
</template>
