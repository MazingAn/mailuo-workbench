<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { MessageCircle, Search, SquarePen, Ellipsis } from 'lucide-vue-next'
import { ElDropdown, ElDropdownMenu, ElDropdownItem } from 'element-plus'

const props = defineProps<{
  items: { id: string; title: string; detail?: string; status?: string; pending?: boolean }[]
  selected?: string
  disabled?: boolean
  loading?: boolean
  hasMore?: boolean
  remoteSearch?: boolean
  manageable?: boolean
}>()
const emit = defineEmits<{ select: [id: string]; create: []; more: []; search: [query: string]; action: [id: string, action: string] }>()
const query = ref('')
watch(query, value => { if (props.remoteSearch) emit('search', value) })
const filtered = computed(() => {
  if (props.remoteSearch) return props.items
  const term = query.value.trim().toLocaleLowerCase()
  return props.items.filter(item => [item.title, item.detail].some(label => label?.toLocaleLowerCase().includes(term)))
})
</script>

<template>
  <aside class="agent-conversation-list" aria-label="智能体对话列表">
    <button class="mw-new" type="button" :disabled="disabled" @click="emit('create')"><SquarePen aria-hidden="true" />新建对话</button>
    <label class="mw-side-search"><Search aria-hidden="true" /><input v-model="query" aria-label="查找对话" placeholder="查找对话" /></label>
    <slot name="shortcuts" />
    <nav aria-label="最近对话">
      <h2 class="mw-nav-caption">最近对话</h2>
      <ul v-if="filtered.length" :aria-busy="loading">
        <li v-for="item in filtered" :key="item.id">
          <button class="mw-session" :class="{ 'is-current': selected === item.id }" type="button" :aria-current="selected === item.id ? 'true' : undefined"
            :disabled="disabled && selected !== item.id" :title="item.title" @click="emit('select', item.id)">
            <span v-if="item.pending" class="mw-session-dot" aria-hidden="true" /><MessageCircle v-else aria-hidden="true" />
            <span><strong>{{ item.title }}</strong><small v-if="item.status">{{ item.status }}</small></span>
          </button>
          <ElDropdown v-if="manageable" trigger="click" popper-class="admin-theme" @command="action => emit('action', item.id, String(action))">
            <button class="mw-session-menu" type="button" :aria-label="'对话操作：'+item.title" title="对话操作" :disabled="disabled"><Ellipsis aria-hidden="true" /></button>
            <template #dropdown><ElDropdownMenu><ElDropdownItem command="organize">分类与项目</ElDropdownItem><ElDropdownItem command="archive">归档</ElDropdownItem><ElDropdownItem command="delete" class="is-danger">删除</ElDropdownItem></ElDropdownMenu></template>
          </ElDropdown>
        </li>
      </ul>
      <p v-else role="status">{{ loading ? '正在读取对话…' : query.trim() ? '没有匹配的对话' : '暂无对话' }}</p>
      <button v-if="hasMore" class="mw-subtle" type="button" :disabled="loading" @click="emit('more')">{{ loading ? '正在读取…' : '加载更早的对话' }}</button>
    </nav>
  </aside>
</template>

<style scoped>
.agent-conversation-list, nav, li { min-width: 0; }
.agent-conversation-list { display: flex; flex-direction: column; flex: 1; min-height: 0; }
nav { flex: 1; min-height: 0; overflow-y: auto; scrollbar-gutter: stable; }
.mw-nav-caption { position: sticky; top: 0; background: var(--mw-side); z-index: 1; }
ul { padding: 0; list-style: none; }
li strong { display: block; font-weight: inherit; overflow: hidden; text-overflow: ellipsis; }
li { display:flex;align-items:center;position:relative; }
.mw-session { flex:1;min-width:0;padding-right:30px; }
li :deep(.el-dropdown) { position:absolute;right:2px;top:6px; }
.mw-session-menu { width:26px;height:26px;opacity:0;background:var(--mw-side)!important; }
li:hover .mw-session-menu,li:focus-within .mw-session-menu,.mw-session-menu[aria-expanded=true] { opacity:1; }
nav p { margin: 5px 9px; font-size: 12px; color: var(--muted); }
</style>
