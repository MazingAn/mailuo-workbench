<script setup lang="ts">
import { ElButton, ElResult } from 'element-plus'
import { useRouter } from 'vue-router'
const router = useRouter()
</script>

<template>
  <ElResult icon="warning" title="当前账号无组织管理权限" sub-title="如需查看组织与人员，请联系管理员开通目录权限。">
    <template #extra><ElButton type="primary" @click="router.push({ name: 'my-tasks' })">返回我的待办</ElButton></template>
  </ElResult>
</template>
