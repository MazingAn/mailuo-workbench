<script setup lang="ts">
import { ref } from 'vue'
import { Clock } from '@element-plus/icons-vue'
import { ElButton, ElDatePicker, ElPopover, ElTag } from 'element-plus'
import type { IntakeClause } from '../../api/contract-intake'

defineProps<{ row: IntakeClause; disabled: boolean; calculating: boolean }>()
const emit = defineEmits<{ agreed: [value: unknown]; extend: [months: number | null] }>()
const open = ref(false)
const durations = [1, 2, 3, 6, 12] as const
const durationLabel = (months: number) => months === 12 ? '1 年' : `${months} 个月`

function extend(months: number | null) {
  open.value = false
  emit('extend', months)
}
</script>

<template>
  <div class="contract-date-plan">
    <ElDatePicker :model-value="row.plannedOn ?? null" value-format="YYYY-MM-DD" size="small"
      :placeholder="row.due?.includes('工作日') ? '按工作日核对' : row.due ? '待确认起算日' : '选择日期'"
      aria-label="约定截止日" :disabled="disabled" @update:model-value="value => emit('agreed', value)" />
    <small v-if="row.due && row.due !== row.plannedOn" :class="row.plannedOn ? 'chat-muted' : 'contract-pending'">
      {{ row.due }}
    </small>
    <div v-if="row.plannedOn || row.expectedOn || row.extensionMonths" class="contract-date-adjustment">
      <ElPopover v-model:visible="open" trigger="click" placement="bottom-start" :width="248" popper-class="contract-delay-popover">
        <template #reference>
          <ElButton plain size="small" :icon="Clock" :disabled="disabled" :aria-label="'为' + (row.text || '节点') + '设置延期'">
            {{ row.extensionMonths ? '延期 ' + durationLabel(row.extensionMonths) : '延期' }}
          </ElButton>
        </template>
        <div class="contract-delay-options">
          <strong>延期时长</strong>
          <small v-if="row.plannedOn">原约定 {{ row.plannedOn }}</small>
          <div class="contract-delay-choices">
            <ElButton v-for="months in durations" :key="months" plain size="small"
              :type="row.extensionMonths === months ? 'primary' : 'default'"
              :aria-pressed="row.extensionMonths === months"
              @click="extend(months)">{{ durationLabel(months) }}</ElButton>
          </div>
          <ElButton v-if="row.extensionMonths" link size="small" type="primary" @click="extend(null)">撤销延期</ElButton>
        </div>
      </ElPopover>
      <ElTag v-if="row.expectedOn" size="small" effect="light" type="warning" disable-transitions class="contract-expected-date">
        预计 {{ row.expectedOn }}
      </ElTag>
      <small v-else-if="calculating && row.extensionMonths" class="chat-muted" role="status">计算中</small>
    </div>
  </div>
</template>
