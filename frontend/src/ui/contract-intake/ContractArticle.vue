<script setup lang="ts">
import { computed } from 'vue'
import ContractSourceLink from './ContractSourceLink.vue'

const props = defineProps<{ text: string; source?: string | null; canOpenSource?: boolean; ordered?: boolean }>()
const emit = defineEmits<{ open: [page?: number] }>()
type Block = { kind: 'paragraph'; text: string } | { kind: 'list'; items: string[] }
type Section = { title: string; source: string; blocks: Block[] }

function deliverable(item: string) {
  if (!props.ordered) return undefined
  const parts = /^(.{2,40}?)[：:]\s*(.+)$/.exec(item)
  return parts ? { title: parts[1].replace(/\*\*/g, ''), text: parts[2] } : undefined
}

const sections = computed(() => {
  const result: Section[] = []
  let section: Section | undefined
  for (const raw of props.text.split(/\r?\n/)) {
    const line = raw.trim()
    if (!line) continue
    const heading = line.match(/^#{1,3}\s+(.+?)(?:\s+【([^】]+)】)?$/)
    if (heading) {
      section = { title: heading[1], source: heading[2] ?? '', blocks: [] }
      result.push(section)
      continue
    }
    if (!section) {
      section = { title: '', source: props.source ?? '', blocks: [] }
      result.push(section)
    }
    const item = line.match(/^(?:-\s+|\d{1,2}[、.]\s*)(.+)$/)
    const last = section.blocks.at(-1)
    if (item && last?.kind === 'list') last.items.push(item[1])
    else if (item) section.blocks.push({ kind: 'list', items: [item[1]] })
    else section.blocks.push({ kind: 'paragraph', text: line })
  }
  return result
})
</script>

<template>
  <article class="contract-article">
    <section v-for="(section, index) in sections" :key="index">
      <header v-if="section.title || section.source" class="contract-article-heading">
        <h5 v-if="section.title">{{ section.title }}</h5>
        <ContractSourceLink v-if="section.source" :source="section.source" :disabled="!canOpenSource"
          @open="page => emit('open', page)" />
      </header>
      <template v-for="(block, i) in section.blocks" :key="i">
        <p v-if="block.kind === 'paragraph'">{{ block.text }}</p>
        <component :is="ordered ? 'ol' : 'ul'" v-else><li v-for="(item, j) in block.items" :key="j"><template v-if="deliverable(item)"><strong>{{ deliverable(item)?.title }}</strong><p>{{ deliverable(item)?.text }}</p></template><template v-else>{{ item }}</template></li></component>
      </template>
    </section>
  </article>
</template>
