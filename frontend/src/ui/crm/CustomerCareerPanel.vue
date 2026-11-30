<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { EditPen, Plus, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElMessage, ElTag } from 'element-plus'
import type { CareerPage, CustomerAppointment } from '../../api/customer-career'
import { errorMessage } from '../../api/workstation'
import { loadCustomerAppointments } from '../../application/customer-career'
import CustomerCareerEditor from './CustomerCareerEditor.vue'

const props = defineProps<{ personId: string; canMaintain: boolean; affiliationName?: string }>()
const PAGE_SIZE = 20
const appointments = shallowRef<CareerPage<CustomerAppointment>>()
const editor = shallowRef<CustomerAppointment>()
const pageNumber = ref(1)
const hasMore = computed(() => appointments.value?.hasMore)
const loading = ref(false)
const error = ref('')
let requestNumber = 0

async function load(number = 1) {
  const request = ++requestNumber
  const offset = (number - 1) * PAGE_SIZE
  loading.value = true
  error.value = ''
  try {
    const result = await loadCustomerAppointments(props.personId, offset, PAGE_SIZE)
    if (request === requestNumber) {
      appointments.value = result
      pageNumber.value = number
    }
  } catch (failure) { if (request === requestNumber) error.value = errorMessage(failure) }
  finally { if (request === requestNumber) loading.value = false }
}

onMounted(() => load())

function period(item: CustomerAppointment) {
  const end = item.current ? '至今' : item.endedOn
  const start = item.startedOn
  if (start && end) return start + ' — ' + end
  if (start) return '始于 ' + start
  if (item.endedOn) return '结束于 ' + item.endedOn
  return '任职时间未登记'
}

function editAppointment(record?: CustomerAppointment) {
  editor.value = record ?? {
    id: crypto.randomUUID(), version: 0, unitName: '', department: null, title: '', current: true,
    startedOn: null, endedOn: null, managedScope: null, responsibilities: null, businessScope: null,
  }
}

function saved() {
  const edited = Boolean(editor.value?.version)
  editor.value = undefined
  ElMessage.success('任职经历已保存')
  void load(edited ? pageNumber.value : 1)
}
</script>

<template>
  <section class="crm-career" aria-label="客户任职经历">
    <header v-if="canMaintain" class="admin-toolbar-actions">
      <ElButton :icon="Plus" class="admin-action" plain @click="editAppointment()">新增任职</ElButton>
    </header>
    <p v-if="loading" class="career-muted" role="status">正在读取经历…</p>
    <div v-else-if="error" class="career-error">
      <ElAlert type="error" :title="error" :closable="false" show-icon />
      <ElButton :icon="RefreshRight" plain @click="load(pageNumber)">重新读取</ElButton>
    </div>
    <template v-else>
      <p v-if="!appointments?.items.length" class="career-muted">暂无任职经历</p>
      <ul v-else class="career-appointments">
        <li v-for="item in appointments.items" :key="item.id">
          <div class="career-item-heading">
            <div class="career-title">
              <h3>{{ item.title }}</h3>
              <ElTag size="small" :type="item.current ? 'success' : 'info'" effect="plain">{{ item.current ? '现任' : '曾任' }}</ElTag>
            </div>
            <ElButton v-if="canMaintain" :icon="EditPen" type="primary" link @click="editAppointment(item)">编辑</ElButton>
          </div>
          <p class="career-organization">{{ item.unitName }}<span v-if="item.department"> · {{ item.department }}</span></p>
          <p class="career-muted">{{ period(item) }}</p>
          <dl v-if="item.managedScope || item.responsibilities || item.businessScope" class="career-facts">
            <template v-if="item.managedScope"><dt>主管范围</dt><dd>{{ item.managedScope }}</dd></template>
            <template v-if="item.responsibilities"><dt>主要工作职责</dt><dd>{{ item.responsibilities }}</dd></template>
            <template v-if="item.businessScope"><dt>主要业务归口</dt><dd>{{ item.businessScope }}</dd></template>
          </dl>
        </li>
      </ul>
    </template>
    <div v-if="!loading && !error && (pageNumber > 1 || hasMore)" class="career-pagination">
      <span class="career-muted">第 {{ pageNumber }} 页</span>
      <div>
        <ElButton size="small" :disabled="pageNumber <= 1" @click="load(pageNumber - 1)">上一页</ElButton>
        <ElButton size="small" :disabled="!hasMore" @click="load(pageNumber + 1)">下一页</ElButton>
      </div>
    </div>
    <CustomerCareerEditor v-if="editor && canMaintain" :person-id="personId" :affiliation-name="affiliationName"
      :appointment="editor" @close="editor = undefined" @saved="saved" />
  </section>
</template>

<style scoped>
.crm-career { min-width: 0; display: grid; gap: var(--space-3); }
.career-item-heading, .career-title, .career-pagination { display: flex; gap: var(--space-2); align-items: center; }
.career-item-heading, .career-pagination { justify-content: space-between; }
.career-title { flex-wrap: wrap; }
.career-title { min-width: 0; }
.career-title h3 { margin: 0; font-size: 14px; font-weight: 600; overflow-wrap: anywhere; }
.career-muted { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; }
.career-error { display: grid; gap: var(--space-2); justify-items: start; }
.career-appointments { display: grid; gap: 10px; list-style: none; padding: 0; margin: 0; }
.career-appointments li { border: 1px solid var(--el-border-color-lighter); border-radius: var(--el-border-radius-base); padding: 10px var(--space-3); }
.career-organization { margin: 5px 0 3px; font-size: 13px; overflow-wrap: anywhere; }
.career-facts { display: grid; grid-template-columns: 6.8em minmax(0, 1fr); gap: 6px var(--space-2); margin: 10px 0 0; font-size: 13px; }
.career-facts dt { color: var(--el-text-color-secondary); }
.career-facts dd { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
