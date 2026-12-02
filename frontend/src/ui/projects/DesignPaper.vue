<script setup lang="ts">
import { computed } from 'vue'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import DesignDiagram from './DesignDiagram.vue'
import { paperParts } from '../../application/design-document'
const props = defineProps<{ body: string }>(),
  parts = computed(() => paperParts(props.body))
</script>
<template>
  <div class="design-paper">
    <template v-for="(part, i) in parts" :key="i"
      ><DesignDiagram v-if="'map' in part" :map="part.map" /><MessageMarkdown v-else :text="part.text"
    /></template>
  </div>
</template>
<style scoped>
.design-paper {
  min-width: 0;
  overflow-wrap: anywhere;
}
.design-paper :deep(h2) {
  border-bottom: 1px solid #dce5e1;
  padding-bottom: 6px;
  font-size: 1.2em;
  color: #263f37;
}
.design-paper :deep(.message-markdown) {
  line-height: 1.8;
}
</style>
