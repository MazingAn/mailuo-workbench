<script setup lang="ts">
import { computed, ref } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElCheckbox, ElCheckboxGroup, ElEmpty, ElInput, ElRadioButton, ElRadioGroup } from 'element-plus'
import type { PermissionModule } from '../../api/contracts'
import { normalizeSearch } from '../../application/directory'

const props = defineProps<{ actions: string[]; modules: PermissionModule[]; editable?: boolean }>()
const selected = defineModel<string[]>({ default: () => [] })
const query = ref('')
const activeModule = ref('')
const scope = ref<'all' | 'selected'>(props.editable && selected.value.length ? 'selected' : 'all')
const selectedCodes = computed(() => new Set(selected.value))

const moduleLabels: Record<string, string> = {
  directory: '组织与人员', accounts: '登录账号', tasks: '任务', customers: '客户',
  files: '文件', sops: 'SOP', components: '业务组件', approvals: '审批', reports: '公司报表',
  permissions: '权限配置', audit: '操作审计', models: '模型配置', assessment: '测评',
}
const actionLabels: Record<string, string> = {
  'directory.read': '查看组织和人员', 'directory.manage': '维护组织和人员', 'accounts.manage': '管理登录账号',
  'tasks.read': '查看任务', 'tasks.manage': '管理任务', 'customers.read': '查看客户', 'customers.manage': '管理客户',
  'files.submit': '提交文件', 'files.read': '查看文件', 'sops.manage': '管理 SOP', 'components.manage': '管理业务组件',
  'approvals.review': '处理审批', 'reports.company.read': '查看公司报表', 'permissions.manage': '配置角色与授权',
  'audit.read': '查看操作审计', 'models.manage': '管理模型配置', 'assessment.manage': '管理测评',
}

const groups = computed(() => {
  const declared = new Map(props.modules.flatMap(module => module.permissions.map(permission => [permission.code, {
    id: module.id, label: permission.name, description: permission.description,
  }] as const)))
  const names = new Map(props.modules.map(module => [module.id, module.name]))
  const modules = new Map<string, { code: string; label: string; description?: string | null }[]>()
  for (const code of new Set(props.actions)) {
    const definition = declared.get(code)
    const key = definition?.id ?? (code.includes('.') ? code.split('.')[0] : 'other')
    const entries = modules.get(key) ?? []
    entries.push({ code, label: definition?.label ?? (Object.hasOwn(actionLabels, code) ? actionLabels[code] : code), description: definition?.description })
    modules.set(key, entries)
  }
  return Array.from(modules, ([key, entries]) => ({ key,
    name: names.get(key) ?? (Object.hasOwn(moduleLabels, key) ? moduleLabels[key] : key === 'other' ? '其他权限' : key), entries }))
})
const matchedGroups = computed(() => {
  const keyword = normalizeSearch(query.value)
  if (!keyword && scope.value === 'all') return groups.value
  return groups.value.map(group => ({ ...group, entries: group.entries.filter(entry =>
    (scope.value === 'all' || selectedCodes.value.has(entry.code))
    && (!keyword || normalizeSearch(`${group.name} ${entry.label} ${entry.code} ${entry.description ?? ''}`).includes(keyword))) })).filter(group => group.entries.length)
})
const currentGroup = computed(() => matchedGroups.value.find(group => group.key === activeModule.value) ?? matchedGroups.value[0])
const visibleGroups = computed(() => scope.value === 'selected' ? matchedGroups.value : currentGroup.value ? [currentGroup.value] : [])
</script>

<template>
  <section class="permission-catalog" :class="{ 'permission-catalog--editable': editable }" aria-label="权限目录">
    <div class="permission-catalog-toolbar">
      <ElInput v-model="query" :prefix-icon="Search" clearable placeholder="搜索业务、权限名称或编码" aria-label="搜索权限" />
      <ElRadioGroup v-if="editable" v-model="scope" size="small" aria-label="显示权限范围">
        <ElRadioButton value="all">全部权限</ElRadioButton>
        <ElRadioButton value="selected">已选 {{ selected.length }} 项</ElRadioButton>
      </ElRadioGroup>
      <span v-else class="permission-catalog-count">{{ groups.length }} 个分组 · {{ actions.length }} 项权限</span>
    </div>
    <div v-if="visibleGroups.length" class="permission-catalog-layout" :class="{ 'permission-catalog-selection': scope === 'selected' }">
      <nav v-if="scope === 'all'" class="permission-catalog-modules" aria-label="业务分组">
        <button v-for="group in matchedGroups" :key="group.key" class="permission-catalog-module" type="button"
          :aria-pressed="group.key === currentGroup?.key" @click="activeModule = group.key">
          <span>{{ group.name }}</span>
          <small v-if="editable">{{ group.entries.filter(entry => selectedCodes.has(entry.code)).length }}/{{ group.entries.length }}</small>
          <small v-else>{{ group.entries.length }}</small>
        </button>
      </nav>
      <div class="permission-catalog-detail" :key="scope === 'selected' ? scope : currentGroup?.key">
        <section v-for="group in visibleGroups" :key="group.key" class="permission-catalog-group">
          <h3>{{ group.name }} <small>{{ group.entries.length }} 项</small></h3>
          <ElCheckboxGroup v-if="editable" v-model="selected" class="permission-catalog-options" :aria-label="`${group.name}权限`">
            <ElCheckbox v-for="entry in group.entries" :key="entry.code" :value="entry.code">
              <span>{{ entry.label }}</span>
              <small v-if="entry.label !== entry.code">{{ entry.code }}</small>
              <small v-if="entry.description" class="permission-catalog-hint">{{ entry.description }}</small>
            </ElCheckbox>
          </ElCheckboxGroup>
          <ul v-else class="permission-catalog-options">
            <li v-for="entry in group.entries" :key="entry.code">
              <span>{{ entry.label }}</span>
              <small v-if="entry.label !== entry.code">{{ entry.code }}</small>
              <small v-if="entry.description" class="permission-catalog-hint">{{ entry.description }}</small>
            </li>
          </ul>
        </section>
      </div>
    </div>
    <ElEmpty v-else :image-size="64" :description="query ? '没有匹配的权限' : scope === 'selected' ? '尚未选择权限' : '工作站暂无可配置权限'" />
  </section>
</template>
