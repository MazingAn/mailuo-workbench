<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import type { CrmOption, CustomerCard, CustomerPage, CustomerType } from '../../api/crm'
import { findCustomers } from '../../application/crm'
import { errorMessage } from '../../api/workstation'

const props = defineProps<{ scopes:Partial<Record<CustomerType,CrmOption[]>>; label:string }>()
const emit = defineEmits<{ select:[customer:CustomerCard] }>()
const types = computed(() => (['PERSON','COMPANY'] as const).filter(t => props.scopes[t]?.length))
const type = ref<CustomerType>('PERSON'), org = ref(''), query = ref(''), page = ref(0)
const rows = shallowRef<CustomerPage>(), loading = ref(false), error = ref('')
const departments = computed(() => props.scopes[type.value] ?? [])
const typeLabel = {PERSON:'自然人客户',COMPANY:'单位客户'}
watch(types, values => { if (values.length && !values.includes(type.value)) type.value = values[0] }, {immediate:true})
watch(departments, values => {
  if (!values.some(v => v.id === org.value)) org.value = values[0]?.id ?? ''
}, {immediate:true})
watch([type,org,query], () => {page.value = 0}, {flush:'sync'})
watch([type,org,query,page], ([kind,department,q,index], _, cleanup) => {
  let active = true
  rows.value = undefined; error.value = ''; loading.value = Boolean(department)
  if (!department) return
  const timer = setTimeout(async () => {
    try {
      const result = await findCustomers({type:kind,organizationId:department,q:q.trim(),offset:index*20,limit:20,enabledOnly:true})
      if (active) rows.value = result
    } catch (failure) { if (active) error.value = errorMessage(failure) }
    finally { if (active) loading.value = false }
  }, q ? 200 : 0)
  cleanup(() => {active = false; clearTimeout(timer)})
}, {immediate:true})
</script>
<template>
  <section class="visit-picker" :aria-label="label">
    <h2>{{label}}</h2>
    <div v-if="types.length" class="picker-filters">
      <select v-if="types.length>1" v-model="type" aria-label="客户类型">
        <option v-for="t in types" :key="t" :value="t">{{typeLabel[t]}}</option>
      </select>
      <select v-if="departments.length>1" v-model="org" aria-label="客户负责部门">
        <option v-for="d in departments" :key="d.id" :value="d.id">{{d.name}}</option>
      </select>
      <input v-model="query" type="search" aria-label="搜索客户" placeholder="搜索客户名称或编号" maxlength="200"/>
    </div>
    <p v-if="error" role="alert">{{error}}</p><p v-else-if="loading" role="status">正在读取客户…</p>
    <ul v-else-if="rows?.items.length">
      <li v-for="row in rows.items" :key="row.id"><button type="button" @click="emit('select',row)">
        <strong>{{row.name}}</strong><small>{{[row.customerNumber,row.companyId && rows.companyNames[row.companyId]].filter(Boolean).join(' · ') || typeLabel[row.type]}}</small>
      </button></li>
    </ul>
    <p v-else>{{types.length ? '没有符合条件的启用客户。' : '当前岗位没有可办理的客户范围。'}}</p>
    <nav v-if="page || rows?.hasMore" aria-label="客户分页">
      <button type="button" :disabled="loading || !page" @click="page--">上一页</button>
      第 {{page+1}} 页
      <button type="button" :disabled="loading || !rows?.hasMore" @click="page++">下一页</button>
    </nav>
  </section>
</template>
<style scoped>
.visit-picker h2{font-size:17px;margin:0 0 12px}.picker-filters,.visit-picker nav{display:flex;flex-wrap:wrap;gap:8px;align-items:center}.picker-filters input,.picker-filters select{box-sizing:border-box;max-width:100%;padding:8px;border:1px solid var(--line);border-radius:5px;color:inherit;background:var(--surface);font:inherit}.picker-filters input{flex:1 1 160px}
.visit-picker ul{padding:0;list-style:none}.visit-picker li button{width:100%;display:grid;text-align:start;gap:4px;background:transparent;color:inherit;border:0;border-bottom:1px solid var(--line);padding:10px 4px;font:inherit;cursor:pointer}.visit-picker li button:hover{background:var(--brand-soft)}.visit-picker small,.visit-picker p{color:var(--muted)}.visit-picker nav button{cursor:pointer}
</style>
