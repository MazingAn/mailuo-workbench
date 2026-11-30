<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElButton } from 'element-plus'
import { BarChart3, CalendarDays, Coins, Layers3, UsersRound } from 'lucide-vue-next'
import type { CompanyUsageReport } from '../api/models'
import { errorMessage } from '../api/workstation'
import { loadCompanyUsage } from '../application/models'
import { costLines, fundingLabel, initialUsagePeriod, periodError, summarizeUsage, workTypeLabel,
  type UsageDimension, type UsageFilters } from '../application/company-usage-summary'
import AdminPage from './primitives/AdminPage.vue'
import AdminPageToolbar from './AdminPageToolbar.vue'

const dates = reactive(initialUsagePeriod())
const filters = reactive<UsageFilters>({personId:'',workType:'',funding:''})
const dimension = ref<UsageDimension>('day')
const dimensions = [
  {key:'day',label:'每日',icon:CalendarDays}, {key:'personId',label:'使用人',icon:UsersRound},
  {key:'workType',label:'工作类型',icon:Layers3},
] as const
const report = ref<CompanyUsageReport>()
const loading = ref(false), error = ref('')
let sequence = 0
async function load() {
  const ticket = ++sequence
  report.value = undefined
  error.value = periodError(dates)
  loading.value = !error.value
  if (error.value) return
  try {
    const result = await loadCompanyUsage(dates.from, dates.to)
    if (ticket === sequence) report.value = result
  } catch (failure) {
    if (ticket === sequence) error.value = errorMessage(failure)
  } finally {
    if (ticket === sequence) loading.value = false
  }
}
onMounted(load)
onBeforeUnmount(()=>{sequence++})

const people = computed(()=> {
  const names = new Map<string,string>()
  for (const r of report.value?.rows ?? []) names.set(r.personId, r.personName || r.personId)
  if (filters.personId && !names.has(filters.personId)) names.set(filters.personId,filters.personId)
  return names
})
const personOptions = computed(()=> {
  const duplicates = new Set<string>(), seen = new Set<string>()
  for (const name of people.value.values()) { if (seen.has(name)) duplicates.add(name); seen.add(name) }
  return [...people.value].map(([id,name])=>({id,label:duplicates.has(name) ? name+' · '+id : name}))
    .sort((a,b)=>a.label.localeCompare(b.label,'zh-CN'))
})
const workTypes = computed(()=>[...new Set([filters.workType,...(report.value?.rows ?? []).map(r=>r.workType)])].filter(Boolean).sort((a,b)=>workTypeLabel(a).localeCompare(workTypeLabel(b),'zh-CN')))
const fundingTypes = computed(()=>[...new Set(['PERSONAL','MEETING_POOL',...(report.value?.rows ?? []).map(r=>r.funding)])])
const summary = computed(()=>summarizeUsage(report.value?.rows ?? [], filters, dimension.value, report.value ?? dates))
const totals = computed(()=>summary.value.total)
const compareRows = computed(() => summary.value.groups.filter(group => group.stats.actualTokens > 0).length > 1)
const selectedDimension = computed(()=>dimensions.find(d=>d.key===dimension.value)!)
const number = (n:number)=>n.toLocaleString('zh-CN')
function groupLabel(key:string) {
  if (dimension.value==='personId') return people.value.get(key) ?? key
  return dimension.value==='day' ? key : workTypeLabel(key)
}
function resetFilters(){ filters.personId=''; filters.workType=''; filters.funding='' }
</script>

<template>
  <AdminPage aria-label="公司用量与费用">
    <AdminPageToolbar title="用量与费用" title-id="company-usage-heading" :icon="BarChart3">
      <template #actions><ElButton @click="$router.push({name:'meeting-budget-settings'})">管理会议额度</ElButton></template>
    </AdminPageToolbar>
    <div class="company-usage-scroll">
      <div class="usage-body">
        <section class="filters" aria-label="查询条件">
          <form class="date-form" novalidate @submit.prevent="load">
            <label>开始日期<input type="date" v-model="dates.from" required></label>
            <label>结束日期<input type="date" v-model="dates.to" required></label>
            <ElButton type="primary" native-type="submit" :loading="loading">查询</ElButton>
          </form>
          <div class="facet-fields">
            <label>使用人<select aria-label="使用人" v-model="filters.personId"><option value="">全部使用人</option><option v-for="p in personOptions" :key="p.id" :value="p.id">{{p.label}}</option></select></label>
            <label>工作类型<select aria-label="工作类型" v-model="filters.workType"><option value="">全部类型</option><option v-for="type in workTypes" :key="type" :value="type">{{workTypeLabel(type)}}</option></select></label>
            <label>出资账户<select aria-label="出资账户" v-model="filters.funding"><option value="">全部账户</option><option v-for="fund in fundingTypes" :key="fund" :value="fund">{{fundingLabel(fund)}}</option></select></label>
            <button v-if="filters.personId || filters.workType || filters.funding" type="button" class="clear" @click="resetFilters">清除筛选</button>
          </div>
        </section>
        <p v-if="error" class="usage-error" role="alert">{{error}}</p>
        <p v-else-if="loading" role="status" class="loading">正在读取公司用量…</p>
        <template v-else-if="report">
          <header class="summary-head"><h2>期间汇总</h2><p>{{report.from}} 至 {{report.to}} · 上海时间</p></header>
          <div class="metrics">
            <section class="cost-total"><h3><Coins/> 已知费用</h3><div v-if="totals.costs.size" class="metric-costs"><strong v-for="cost in costLines(totals)" :key="cost">{{cost}}</strong></div><strong v-else class="unpriced">无已计价调用</strong><small>按调用时配置价格计，分币种合计</small></section>
            <section><h3><Layers3/> 实际 Token</h3><strong>{{number(totals.actualTokens)}}</strong><small>输入 {{number(totals.inputTokens)}} · 输出 {{number(totals.outputTokens)}}</small></section>
            <section><h3><UsersRound/> 使用人数</h3><strong>{{number(totals.people.size)}}</strong><small>共 {{number(totals.calls)}} 次调用</small></section>
            <section><h3><BarChart3/> 在途及待核实 Token</h3><strong>{{number(totals.heldTokens)}}</strong><small>未回报用量 {{number(totals.unreportedCalls)}} 次 · 费用未知 {{number(totals.unpricedCalls)}} 次</small></section>
          </div>
          <section class="breakdown" aria-label="用量明细">
            <div class="table-head"><h2>用量明细</h2><nav aria-label="汇总维度"><button v-for="tab in dimensions" :key="tab.key" :aria-pressed="dimension===tab.key" @click="dimension=tab.key"><component :is="tab.icon"/>{{tab.label}}</button></nav></div>
            <div v-if="!summary.groups.length" class="empty">所选日期和筛选条件内没有模型调用。</div>
            <div v-else class="table-scroll">
              <table><thead><tr><th scope="col">{{selectedDimension.label}}</th><th scope="col">调用次数</th><th scope="col">输入 Token</th><th scope="col">输出 Token</th><th scope="col">实际 Token</th><th scope="col">占用 Token</th><th scope="col">已知费用</th><th scope="col">待核对</th></tr></thead>
                <tbody><tr v-for="{key,stats} in summary.groups" :key="key">
                  <th scope="row">{{groupLabel(key)}}<small v-if="dimension==='personId' && groupLabel(key)!==key">{{key}}</small><small v-else-if="dimension!=='personId'">{{number(stats.people.size)}} 人</small></th>
                  <td data-label="调用次数">{{number(stats.calls)}}</td><td data-label="输入 Token">{{number(stats.inputTokens)}}</td><td data-label="输出 Token">{{number(stats.outputTokens)}}</td><td data-label="实际 Token">{{number(stats.actualTokens)}}
                    <span v-if="compareRows" class="token-share" :title="'占所选用量 ' + (100*stats.actualTokens/totals.actualTokens).toFixed(1) + '%'"><i :style="{ width: (100*stats.actualTokens/totals.actualTokens)+'%' }" /></span>
                  </td>
                  <td data-label="占用 Token">{{number(stats.heldTokens)}}</td><td data-label="已知费用"><span v-for="cost in costLines(stats)" :key="cost">{{cost}}</span><span v-if="!stats.costs.size">—</span></td>
                  <td data-label="待核对" class="flags"><span v-if="stats.unreportedCalls">未回报 {{number(stats.unreportedCalls)}} 次</span><span v-if="stats.unpricedCalls">费用未知 {{number(stats.unpricedCalls)}} 次</span><span v-if="!stats.unpricedCalls && !stats.unreportedCalls">—</span></td>
                </tr></tbody>
              </table>
            </div>
          </section>
        </template>
      </div>
    </div>
  </AdminPage>
</template>

<style scoped>
.company-usage-scroll { flex:1; min-width:0; min-height:0; overflow:auto; container: company-usage / inline-size; }
.usage-body { display:grid; gap:16px; align-content:start; padding:2px 2px 22px; font-size:14px; color:var(--text); }
.filters { display:flex; align-items:end; flex-wrap:wrap; gap:12px 24px; padding:14px; background:#f7f9fc; border:1px solid var(--line); border-radius:10px; }
.date-form,.facet-fields { display:flex; flex-wrap:wrap; gap:8px; align-items:end; min-width:0; }
.filters label { min-width:0; display:grid; gap:4px; color:#536079; font-size:12px; font-weight:550; }
.filters input,.filters select { min-width:0; min-height:32px; max-width:100%; padding:5px 8px; border:1px solid #ccd5e3; border-radius:6px; background:white; color:var(--text); font:inherit; font-size:13px; }
.filters select { max-width:190px; }.filters .clear { color:var(--brand); background:transparent; border:0; padding:7px 4px; cursor:pointer; }
.usage-body :is(h2,h3,p) { margin:0; }.usage-body h2 { font-size:16px; }
.summary-head,.table-head,.table-head nav,.metrics h3 { display:flex; align-items:center; gap:7px; }
.summary-head,.table-head { justify-content:space-between; flex-wrap:wrap; gap:8px; }
.summary-head p,.metrics small,.breakdown small { font-size:12px; color:var(--muted); }
.metrics { display:grid; grid-template-columns:minmax(0,1.35fr) repeat(3,minmax(0,1fr)); padding:14px 0; border-block:1px solid var(--line); }
.metrics section { padding:0 16px; border-inline-start:1px solid var(--line); display:flex; flex-direction:column; align-items:start; gap:6px; min-width:0; }
.metrics h3 { color:#4b5872; font-size:13px; font-weight:550; }.metrics svg,.table-head svg { height:15px; width:15px; flex:none; color:var(--brand); }
.metrics strong { font-size:clamp(19px,2.1vw,29px); line-height:1.3; font-variant-numeric:tabular-nums; overflow-wrap:anywhere; }
.metrics small { margin-top:auto; }.metrics .cost-total { border-inline-start:0; }
.metrics .metric-costs strong { display:block; color:#2445a6; font-size:clamp(21px,2.2vw,30px); letter-spacing:-.035em; }
.metrics .unpriced { font-size:16px; }
.breakdown { min-width:0; border:1px solid var(--line); border-radius:10px; overflow:hidden; }
.table-head { padding:12px 14px; }.table-head nav { flex-wrap:wrap; gap:3px; padding:3px; background:#f0f3f9; border-radius:7px; }
.table-head button { display:flex; align-items:center; gap:4px; padding:5px 10px; border:0; background:transparent; color:#4d5971; font:inherit; font-size:13px; cursor:pointer; border-radius:5px; }
.table-head button[aria-pressed=true] { background:white; color:var(--brand); box-shadow:0 1px 3px #1c315c20; }
.table-scroll { overflow-x:auto; }.breakdown table { width:100%; border-collapse:collapse; font-size:13px; line-height:1.5; font-variant-numeric:tabular-nums; }
.breakdown :is(td,th) { text-align:right; padding:9px 10px; border-top:1px solid #e5eaf2; vertical-align:top; }
.breakdown thead { background:#f7f9fc; }.breakdown thead th { color:#56627a; font-size:12px; font-weight:550; }
.token-share { width: min(64px, 100%); height: 3px; margin: 4px 0 0 auto; border-radius: 2px; overflow: hidden; background: #e8edf6; }
.token-share i { display:block; height:100%; background:#7290d6; }
.breakdown th:first-child { text-align:left; }.breakdown tbody th { min-width:85px; overflow-wrap:anywhere; }
.breakdown td span,.breakdown th small { display:block; }.breakdown th small { font-weight:400; }.flags { color:#6b5848; }
.loading,.empty,.usage-error { padding:16px; color:var(--muted); }.usage-error { background:#fff0f1; color:#9a303f; border-radius:7px; }
@container company-usage (max-width: 850px) {
  .metrics { grid-template-columns:repeat(2,minmax(0,1fr)); }.metrics { row-gap:14px; }.metrics section { padding:2px 12px; }.metrics section:nth-child(odd) { border-inline-start:0; }
  .filters { gap:9px; }.breakdown :is(th,td) { padding:8px 6px; }
}
@container company-usage (max-width: 650px) {
  .usage-body { gap:12px; }.filters { padding:10px; }.metrics section { padding:10px; }.table-head { padding:10px; }
  .date-form,.facet-fields { flex:1 1 100%; }.filters label { flex:1; }
  .token-share { margin-left:0; }.table-scroll { overflow:visible; }.breakdown table,.breakdown tbody { display:block; }
  .breakdown thead { position:absolute; width:1px; height:1px; clip-path:inset(50%); overflow:hidden; }
  .breakdown tr { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:6px 14px; padding:12px; border-top:1px solid var(--line); }
  .breakdown tbody th { grid-column:1/-1; display:flex; align-items:baseline; flex-wrap:wrap; gap:7px; }
  .breakdown :is(td,th) { border:0; padding:0; text-align:left; overflow-wrap:anywhere; }
  .breakdown td::before { content:attr(data-label); display:block; font-size:11px; color:var(--muted); }
}
</style>
