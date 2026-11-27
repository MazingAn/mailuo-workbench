<script setup lang="ts">
import { ElButton, ElOption, ElSelect } from 'element-plus'
import type { IntakeCustomer } from '../../api/contract-intake'

const model = defineModel<string>({ required: true })
defineProps<{
  options: IntakeCustomer[]
  loading: boolean
  more: boolean
  disabled?: boolean
  search: (query: string) => void
}>()
const emit = defineEmits<{ more: [] }>()
</script>

<template>
  <ElSelect v-model="model" filterable remote :remote-method="search" :loading="loading" :disabled="disabled"
    placeholder="搜索客户名称、别称或编号" popper-class="admin-theme admin-select-menu">
    <ElOption v-for="customer in options" :key="customer.id" :value="customer.id" :label="customer.name">
      <span>{{ customer.name }}</span>
      <small class="intake-customer-id">{{ [customer.customerNumber, ...customer.aliases].filter(Boolean).join(' · ') }}</small>
    </ElOption>
    <template #footer>
      <ElButton v-if="more" text :loading="loading" @click.stop="emit('more')">加载更多客户</ElButton>
    </template>
  </ElSelect>
</template>
