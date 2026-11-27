<script setup lang="ts">
import { computed } from 'vue'
import { renderMessageMarkdown } from './message-markdown'

const props = defineProps<{ text: string }>()
const html = computed(() => renderMessageMarkdown(props.text))
</script>

<template>
  <div class="message-markdown" v-html="html" />
</template>

<style scoped>
.message-markdown {
  box-sizing: border-box;
  min-width: 0;
  max-width: 100%;
  white-space: normal;
  overflow-wrap: anywhere;
  line-height: 1.7;
}
.message-markdown :deep(:is(p, ul, ol, blockquote, pre, .message-table-scroll, hr)) { margin: .55em 0; }
.message-markdown :deep(:is(h1, h2, h3, h4, h5, h6)) { margin: 1em 0 .35em; font-weight: 600; line-height: 1.4; }
.message-markdown :deep(h1) { font-size: 1.4em; }
.message-markdown :deep(h2) { font-size: 1.25em; }
.message-markdown :deep(:is(h3, h4, h5, h6)) { font-size: 1.08em; }
.message-markdown :deep(:is(ul, ol)) { padding-inline-start: 1.6em; }
.message-markdown :deep(li > :is(ul, ol)) { margin-block: .1em; }
.message-markdown :deep(blockquote) { padding-inline-start: .8em; border-inline-start: 3px solid var(--el-border-color); color: var(--el-text-color-regular); }
.message-markdown :deep(a) { color: var(--el-color-primary); text-decoration: underline; text-underline-offset: .17em; }
.message-markdown :deep(code) { font: .93em/1.6 Consolas, monospace; padding: .1em .3em; border-radius: 4px; background: var(--el-fill-color-light); }
.message-markdown :deep(pre) { padding: .65em .8em; overflow-x: auto; border-radius: 6px; background: var(--el-fill-color-light); }
.message-markdown :deep(pre code) { padding: 0; white-space: pre; overflow-wrap: normal; background: transparent; }
.message-markdown :deep(.message-table-scroll) { max-width: 100%; overflow-x: auto; }
.message-markdown :deep(table) { border-collapse: collapse; }
.message-markdown :deep(:is(th, td)) { padding: .3em .65em; border: 1px solid var(--el-border-color); text-align: start; }
.message-markdown :deep(th) { background: var(--el-fill-color-light); font-weight: 600; }
.message-markdown :deep(hr) { border: 0; border-top: 1px solid var(--el-border-color); }
.message-markdown :deep(> :first-child) { margin-top: 0; }
.message-markdown :deep(> :last-child) { margin-bottom: 0; }
</style>
