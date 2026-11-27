<script setup lang="ts">
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'
import { onMounted, ref } from 'vue'
import { List, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElTable, ElTableColumn } from 'element-plus'
import type { WorkTask } from '../api/contract-follow-up'
import { errorMessage } from '../api/workstation'
import { loadMyTasks } from '../application/contract-follow-up'
import ContractFollowUpDrawer from './contract-intake/ContractFollowUpDrawer.vue'

const tasks = ref<WorkTask[]>([])
const selected = ref<string>()
const busy = ref(false)
const error = ref('')
const formatter = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai' })
async function load() {
  busy.value = true
  error.value = ''
  try { tasks.value = (await loadMyTasks()).active }
  catch (failure) { error.value = errorMessage(failure) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <AdminPage aria-labelledby="my-tasks-title">
      <AdminPageToolbar title-id="my-tasks-title" title="我的待办" :icon="List">
        <template #actions>
          <ElButton class="admin-action" :icon="RefreshRight" :loading="busy" @click="load">刷新</ElButton>
        </template>
      </AdminPageToolbar>
      <ElAlert v-if="error" class="admin-load-error" :title="error" type="error" :closable="false" show-icon />
      <div class="table-frame admin-table-frame">
        <ElTable height="100%" :data="tasks" class="admin-table" row-key="id" :empty-text="busy ? '正在读取…' : '暂无待办'">
          <ElTableColumn prop="title" label="事项" min-width="240" />
          <ElTableColumn label="创建时间" width="190">
            <template #default="{ row }">{{ row.createdAt ? formatter.format(new Date(row.createdAt)) : '—' }}</template>
          </ElTableColumn>
          <ElTableColumn label="操作" width="126" align="right">
            <template #default="{ row }">
              <ElButton v-if="row.id.startsWith('contract-follow-up-')" type="primary" link @click="selected = row.id">核对合同节点</ElButton>
            </template>
          </ElTableColumn>
        </ElTable>
      </div>
    <template #overlays>
    <ContractFollowUpDrawer v-if="selected" :task-id="selected" @close="selected = undefined" @changed="load" />
  </template>
  </AdminPage>
</template>
