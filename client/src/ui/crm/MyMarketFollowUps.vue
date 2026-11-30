<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { UsersRound } from 'lucide-vue-next'
import { ElButton, ElAlert, ElMessage } from 'element-plus'
import type { AssignedCustomer, FollowUpHistory, FollowUpInput } from '../../api/position-workbench'
import { errorMessage } from '../../api/workstation'
import { positionWorkbench as api } from '../../application/position-workbench'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import AdminDialog from '../primitives/AdminDialog.vue'
import { confirmAction } from '../primitives/confirm-action'

const customers = shallowRef<AssignedCustomer[]>([]), selected = shallowRef<AssignedCustomer>()
const history = shallowRef<FollowUpHistory>(), input = ref(''), query = ref(''), offset = ref(0), page = ref(0)
const loading = ref(false), error = ref(''), formError = ref(''), writing = ref(false), draft = ref<FollowUpInput>()
const valid = computed(() => draft.value?.subject.trim() && (draft.value.outcome.trim() || draft.value.nextStep.trim()))
async function list(start = 0) {
  if (loading.value) return
  selected.value = undefined; history.value = undefined; loading.value = true; error.value = ''
  try {
    customers.value = await api.customers(query.value,start); offset.value = start
  } catch (failure) { customers.value = []; error.value = errorMessage(failure) }
  finally { loading.value = false }
}
async function open(customer: AssignedCustomer, index = 0) {
  selected.value = customer; history.value = undefined; loading.value = true; error.value = ''
  try { history.value = await api.history(customer.id,index); page.value = index }
  catch (failure) { error.value = errorMessage(failure) }
  finally { loading.value = false }
}
function search() { query.value = input.value.trim(); void list() }
function create() { formError.value = ''; draft.value = {requestId:crypto.randomUUID(), subject:'',outcome:'',nextStep:''} }
async function mayLeave() {
  if (writing.value) return false
  if (!draft.value || !(draft.value.subject || draft.value.outcome || draft.value.nextStep)) return true
  try { await confirmAction('放弃尚未保存的客户跟进？','放弃修改'); return true } catch { return false }
}
async function close() { if(await mayLeave()) draft.value = undefined }
async function save() {
  if (!valid.value || !selected.value || !draft.value || writing.value) return
  writing.value = true; formError.value = ''
  try {
    await api.record(selected.value.id,{...draft.value}); draft.value = undefined
    ElMessage.success('已记录客户跟进'); await open(selected.value)
  } catch (failure) { formError.value = errorMessage(failure) }
  finally { writing.value = false }
}
onMounted(() => list())
onBeforeRouteLeave(mayLeave)
</script>

<template>
  <section class="market-work admin-theme" aria-labelledby="market-follow-title">
    <AdminPageToolbar title-id="market-follow-title" title="客户跟进" :icon="UsersRound">
      <template #actions><ElButton v-if="selected" :disabled="loading" @click="list(offset)">返回我的客户</ElButton></template>
    </AdminPageToolbar>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" />
    <template v-if="!selected">
      <h2>我负责或协作的客户</h2>
      <form class="market-tools" @submit.prevent="search"><input v-model="input" aria-label="查找我的客户" placeholder="输入客户名称" maxlength="200" /><ElButton native-type="submit" :disabled="loading">查找</ElButton></form>
      <p v-if="loading" role="status">正在读取客户…</p>
      <ul v-else-if="customers.length"><li v-for="c in customers" :key="c.id"><button type="button" @click="open(c)">{{c.name}}</button><small>{{c.organizationName}} · {{c.role === 'OWNER' ? '负责人' : '协作人'}}</small></li></ul>
      <p v-else-if="!error">{{query ? '没有匹配的客户。' : '目前没有分派给你的客户。'}}</p>
      <div v-if="offset || customers.length === 20" class="market-tools"><ElButton :disabled="loading || !offset" @click="list(offset-20)">上一页</ElButton><ElButton :disabled="loading || customers.length < 20" @click="list(offset+20)">下一页</ElButton></div>
    </template>
    <template v-else>
      <h2>{{selected.name}}</h2>
      <p v-if="loading" role="status">正在读取跟进记录…</p>
      <template v-if="history">
        <ElButton type="primary" @click="create">记录跟进</ElButton>
        <ul v-if="history.items.length"><li v-for="row in history.items" :key="row.id"><strong>{{row.subject}}</strong><small>{{new Date(row.recordedAt).toLocaleString('zh-CN')}}</small>
          <p v-if="row.outcome">沟通结果 · {{row.outcome}}</p><p v-if="row.nextStep">下一步 · {{row.nextStep}}</p></li></ul>
        <p v-else>该客户尚无你登记的跟进。</p>
        <div v-if="page || history.hasMore" class="market-tools"><ElButton :disabled="loading || !page" @click="open(selected,page-1)">上一页</ElButton><ElButton :disabled="loading || !history.hasMore" @click="open(selected,page+1)">下一页</ElButton></div>
      </template>
    </template>
    <AdminDialog v-if="draft" :model-value="true" title="记录客户跟进" width="min(540px,94vw)" :before-close="close" :close-on-click-modal="false">
      <ElAlert v-if="formError" type="error" :title="formError" :closable="false"/>
      <form class="market-form" id="my-follow-up-form" @submit.prevent="save">
        <label>跟进主题<input v-model="draft.subject" maxlength="200" required :disabled="writing"/></label>
        <label>沟通结果<textarea v-model="draft.outcome" maxlength="2000" rows="3" :disabled="writing"/></label>
        <label>下一步<textarea v-model="draft.nextStep" maxlength="2000" rows="3" :disabled="writing"/></label>
      </form>
      <template #footer><ElButton :disabled="writing" @click="close">取消</ElButton><ElButton type="primary" form="my-follow-up-form" native-type="submit" :loading="writing" :disabled="!valid">保存跟进</ElButton></template>
    </AdminDialog>
  </section>
</template>
<style scoped>
.market-work {height:100%;overflow:auto;box-sizing:border-box;padding:24px clamp(18px,3vw,44px);color:#22394a}
.market-work h2 {font-size:19px;margin:22px 0 15px}
.market-tools {display:flex;align-items:center;gap:10px}
.market-work ul {list-style:none;padding:0}
.market-work li {padding:14px 0;border-bottom:1px solid #d9e2e8}
.market-work li button {border:0;background:none;color:#28675f;cursor:pointer;padding:0;font:inherit;font-weight:600}
.market-work li small {margin-left:12px;color:#536778}
.market-form,.market-form label {display:grid;gap:6px}
.market-form {gap:12px}
.market-tools input,.market-form input,.market-form textarea {padding:8px;border:1px solid #c8d4df;border-radius:5px;font:inherit}
</style>
