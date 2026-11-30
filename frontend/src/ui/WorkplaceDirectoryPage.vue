<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { Postcard, RefreshRight, Search } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElInput, ElTable, ElTableColumn, vLoading } from 'element-plus'
import 'element-plus/es/components/loading/style/css'
import type { WorkplacePerson } from '../api/workplace-directory'
import { errorMessage } from '../api/workstation'
import { filterWorkplacePeople, loadWorkplacePeople } from '../application/workplace-directory'
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import AdminPagination from './AdminPagination.vue'
import './primitives/business-records.css'

const people = shallowRef<WorkplacePerson[]>([])
const search = ref('')
const page = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const error = ref('')
const filtered = computed(() => filterWorkplacePeople(people.value, search.value))
const rows = computed(() => filtered.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value))
watch([search, pageSize], () => { page.value = 1 })
watch(filtered, result => { page.value = Math.min(page.value, Math.max(1, Math.ceil(result.length / pageSize.value))) })

async function refresh() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    people.value = await loadWorkplacePeople()
  } catch (cause) {
    people.value = []
    error.value = errorMessage(cause)
  } finally {
    loading.value = false
  }
}
onMounted(refresh)
</script>

<template>
  <AdminPage aria-labelledby="workplace-directory-title">
    <AdminPageToolbar title="工作通讯录" title-id="workplace-directory-title" :icon="Postcard"
      :count="loading || error ? undefined : people.length">
      <template #filters>
        <div class="admin-filters" role="search" aria-label="工作通讯录搜索">
          <ElInput v-model="search" class="admin-search workplace-search" :prefix-icon="Search" clearable
            placeholder="搜索姓名、所属部门、职务或负责部门" aria-label="搜索工作通讯录" />
        </div>
      </template>
      <template #filter-actions>
        <ElButton class="admin-action" :icon="RefreshRight" :disabled="loading" @click="refresh">刷新</ElButton>
      </template>
    </AdminPageToolbar>
    <ElAlert v-if="error" class="admin-load-error" type="error" :title="error" :closable="false" show-icon />
    <div v-else class="table-frame admin-table-frame business-record-viewport">
      <ElTable v-loading="loading" class="admin-table business-record-table" :data="rows" row-key="id" height="100%"
        :empty-text="loading ? '正在读取通讯录…' : search.trim() ? '没有匹配的员工' : '通讯录中暂无在职员工'">
        <ElTableColumn prop="name" label="姓名" min-width="100" class-name="record-title" />
        <ElTableColumn label="所属部门" min-width="144" class-name="record-field workplace-home">
          <template #default="{ row }">{{ row.organizationName || '—' }}</template>
        </ElTableColumn>
        <ElTableColumn label="当前职务" min-width="144" class-name="record-field workplace-position">
          <template #default="{ row }">{{ row.positions.join('、') || '—' }}</template>
        </ElTableColumn>
        <ElTableColumn label="负责部门" min-width="158" class-name="record-field workplace-managed">
          <template #default="{ row }">{{ row.managedDepartments.join('、') || '—' }}</template>
        </ElTableColumn>
      </ElTable>
    </div>
    <AdminPagination v-if="!error && filtered.length" v-model:page="page" v-model:page-size="pageSize" :total="filtered.length" />
  </AdminPage>
</template>

<style scoped>
.workplace-search { width: min(340px, 100%); }
:deep(.workplace-home) { --record-label: '所属部门'; }
:deep(.workplace-position) { --record-label: '当前职务'; }
:deep(.workplace-managed) { --record-label: '负责部门'; }
</style>
