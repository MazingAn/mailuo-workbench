<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { Check, X } from 'lucide-vue-next'
import type { FollowUpPlan } from '../../api/contract-follow-up'
import { isAcceptanceNode } from '../../application/contract-intake'
import ContractAcceptanceArchive from '../projects/ContractAcceptanceArchive.vue'

const props = defineProps<{ plan: FollowUpPlan; nodeId: string }>()
const emit = defineEmits<{ dismiss: [] }>()
const panel = ref<HTMLElement>()
const saved = computed(() => props.plan.nodes.find(row => row.id === props.nodeId))
const acceptance = computed(() => saved.value?.kind === 'DELIVERY' && isAcceptanceNode(saved.value.label))
const payments = computed(() => props.plan.nodes.filter(row =>
  row.kind === 'PAYMENT' && row.prerequisiteNodeId === props.nodeId))

onMounted(async () => {
  await nextTick()
  panel.value?.focus({ preventScroll: true })
  panel.value?.scrollIntoView({ block: 'nearest' })
})
</script>

<template>
  <section v-if="saved?.actualOn" ref="panel" class="actual-receipt" tabindex="-1" aria-label="履约保存结果">
    <header>
      <span class="receipt-check"><Check :size="16" aria-hidden="true" /></span>
      <h3>{{ saved.label }}已登记 <time>{{ saved.actualOn }}</time></h3>
      <button type="button" class="receipt-close" aria-label="收起保存结果" @click="emit('dismiss')"><X :size="16" /></button>
    </header>
    <ul v-if="payments.length" aria-label="相关款项期限">
      <li v-for="row in payments" :key="row.id">
        <strong>{{ row.label }}</strong>
        <div>
          <span>预计期限 <b>{{ row.expectedOn || row.deadlineChange?.recalculatedOn || row.agreedOn || '待核对' }}</b></span>
          <span v-if="row.plannedOn && row.plannedOn !== row.agreedOn">跟进计划 {{ row.plannedOn }}</span>
          <span>{{ row.actualOn ? '实际收付 ' + row.actualOn : '实际收付未登记' }}</span>
        </div>
      </li>
    </ul>
    <ContractAcceptanceArchive v-if="acceptance" :contract-id="plan.contractId" />
  </section>
</template>

<style scoped>
.actual-receipt { display: grid; gap: 10px; min-width: 0; padding: 14px 16px; border: 1px solid var(--line); border-left: 3px solid var(--brand); border-radius: 8px; background: var(--surface); }
.actual-receipt:focus-visible { outline: 2px solid var(--brand); outline-offset: 2px; }
header, h3, li > div { display: flex; align-items: center; gap: 8px; }
h3 { flex-wrap: wrap; margin: 0; font-size: 15px; line-height: 1.45; overflow-wrap: anywhere; }
time, li b { font-variant-numeric: tabular-nums; }
.receipt-check { display: grid; flex: none; place-items: center; width: 24px; height: 24px; border-radius: 50%; color: var(--brand); background: var(--brand-soft); }
.receipt-close { display: grid; place-items: center; flex: none; margin-left: auto; width: 30px; height: 30px; border: 0; border-radius: 5px; color: var(--muted); background: transparent; cursor: pointer; }
.receipt-close:hover { background: var(--brand-soft); }
ul { display: grid; gap: 8px; margin: 0; padding: 0; list-style: none; }
li { display: flex; justify-content: space-between; flex-wrap: wrap; gap: 4px 14px; border-top: 1px solid var(--line); padding-top: 8px; font-size: 13px; overflow-wrap: anywhere; }
li > div { flex-wrap: wrap; gap: 4px 12px; color: var(--muted); }
li b { color: var(--ink); }
</style>
