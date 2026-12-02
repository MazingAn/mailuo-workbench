<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElButton } from 'element-plus'
import type { PersonalModelBudget } from '../api/models'
import { errorMessage } from '../api/workstation'
import { loadPersonalModelBudget } from '../application/models'
import { viewer } from '../application/session'

const budget = ref<PersonalModelBudget>(), loading = ref(false), error = ref('')
let ticket = 0
const number = new Intl.NumberFormat('zh-CN')
async function load() {
  const current = ++ticket
  budget.value = undefined
  error.value = ''
  if (!viewer.value) return
  loading.value = true
  try {
    const result = await loadPersonalModelBudget()
    if (current === ticket) budget.value = result
  } catch (failure) {
    if (current === ticket) error.value = errorMessage(failure)
  } finally { if (current === ticket) loading.value = false }
}
watch(() => viewer.value?.employeeId, load, {immediate:true})
</script>

<template>
  <section class="personal-budget" aria-labelledby="usage-heading">
    <header><h1 id="usage-heading">个人模型用量</h1><ElButton :loading="loading" @click="load">刷新</ElButton></header>
    <p v-if="error" role="alert">{{error}}</p><p v-else-if="loading" role="status">正在读取用量…</p>
    <div v-else-if="budget" class="budget-body">
      <h2>今日额度</h2>
      <p>每日按北京时间零点重置。智能会议单独使用公司会议额度。</p>
      <p v-if="budget.administrator">当前管理员账号不受个人每日额度限制。</p>
      <p v-else-if="!budget.quotas.length">当前没有已开通的模型额度。</p>
      <article v-for="q in budget.administrator ? [] : budget.quotas" :key="q.routeId">
        <h3>{{q.name}}</h3><strong>剩余 {{number.format(Math.max(0,q.limit-q.charged-q.held))}} token</strong>
        <p>已计 {{number.format(q.charged)}} · 占用待核 {{number.format(q.held)}} · 每日上限 {{number.format(q.limit)}}</p>
      </article>
      <h2>最近 30 天</h2>
      <p v-if="!budget.usage.length">这段时间还没有个人模型调用。</p>
      <article v-for="row in budget.usage" :key="row.routeId+'|'+row.currency">
        <h3>{{budget.quotas.find(q=>q.routeId===row.routeId)?.name || row.routeId}}</h3>
        <p>{{number.format(row.calls)}} 次调用 · 输入 {{number.format(row.inputTokens)}} · 输出 {{number.format(row.outputTokens)}} token</p>
        <p>已计费用 {{row.configuredCost}} {{row.currency}}<span v-if="row.unreportedCalls"> · {{row.unreportedCalls}} 次待回报</span><span v-if="row.unpricedCalls"> · {{row.unpricedCalls}} 次未定价</span></p>
      </article>
    </div>
  </section>
</template>

<style scoped>
.personal-budget{display:flex;flex-direction:column;max-width:960px;max-height:100%;min-height:0;margin:auto;color:var(--text)}
.personal-budget header{display:flex;align-items:center;justify-content:space-between;gap:12px;border-bottom:1px solid var(--line);padding-bottom:10px}
.personal-budget h1{font-size:24px;margin:0}.budget-body{min-height:0;overflow:auto;overscroll-behavior:contain}
.budget-body h2{margin:18px 0 6px;font-size:17px}.budget-body h3{font-size:14px;margin:0 0 6px}
.budget-body article{padding:12px 0;border-bottom:1px solid var(--line)}.budget-body p{margin:5px 0;font-size:13px;color:var(--muted)}
</style>
