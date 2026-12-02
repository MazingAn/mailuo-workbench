<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter, RouterLink } from 'vue-router'
import { ChevronLeft } from 'lucide-vue-next'
import { projectActions } from '../../application/projects'
import { errorMessage } from '../../api/workstation'
import ProjectDesignWork from './ProjectDesignWork.vue'
const route = useRoute(),
  router = useRouter(),
  id = computed(() => String(route.params.id)),
  name = ref(''),
  error = ref(''),
  panel = ref<InstanceType<typeof ProjectDesignWork>>()
const returnStage = computed(() => typeof route.query.fromStage === 'string' ? route.query.fromStage : undefined)
const mode = computed(() => (route.query.rdRole === 'developer' ? 'developer' : 'architect'))
watch(
  id,
  async (value, _, cleanup) => {
    let current = true
    cleanup(() => {
      current = false
    })
    name.value = ''
    error.value = ''
    try {
      const v = await projectActions.get(value)
      if (current) name.value = v.project.information.name
    } catch (e) {
      if (current) error.value = errorMessage(e)
    }
  },
  { immediate: true },
)
onBeforeRouteLeave(() => panel.value?.leave() ?? true)
onBeforeRouteUpdate((to, from) =>
  to.params.id !== from.params.id || to.query.task !== from.query.task
    ? (panel.value?.leave() ?? true)
    : to.query.rdRole !== from.query.rdRole
      ? (panel.value?.canSwitchTopic() ?? true)
      : true,
)
</script>
<template>
  <main class="design-chat-page" aria-label="项目方案设计对话">
    <RouterLink
      class="project-back"
      :to="{ name: 'project-detail', params: { id }, query: returnStage ? {step:'execution', stage:returnStage} : {step:'information'} }"
      ><ChevronLeft />{{ returnStage ? '返回当前阶段' : '返回项目' }}</RouterLink
    >
    <p v-if="error" role="alert">{{ error }}</p>
    <ProjectDesignWork
      v-else-if="name"
      :key="id"
      ref="panel"
      :project-id="id"
      :project-name="name"
      :initial-mode="mode"
      @mode="(rdRole) => router.replace({ query: { ...route.query, rdRole } })"
      :initial-task="typeof route.query.task === 'string' ? route.query.task : undefined"
      active
    />
    <p v-else role="status">正在打开项目方案…</p>
  </main>
</template>
<style scoped>
.design-chat-page {
  height:100%; min-height:0; display:flex; flex-direction:column; overflow:hidden;
  width: 100%;
  color: #23362f;
  background: white;
}
.project-back {
  align-self:flex-start;flex:none;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 12px;
  color: #4c6559;
  text-decoration: none;
  padding: 7px 16px 0;
}
.project-back svg {
  width: 14px;
  height: 14px;
}
</style>
