<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ElButton, ElInput } from 'element-plus'
import { ClipboardCheck, FileText, Inbox, Plus, RefreshCw } from 'lucide-vue-next'
import type { Approval, ApprovalDecision, ApprovalLane } from '../../api/approvals'
import { errorMessage } from '../../api/workstation'
import { approvalActions, approvalStatuses, canReviewApprovals } from '../../application/approvals'
import { canReadProjects } from '../../application/projects'
import { viewer } from '../../application/session'
import AdminDialog from '../primitives/AdminDialog.vue'
import OfficeRequestForm from './OfficeRequestForm.vue'
import OfficeReceiptButton from './OfficeReceiptButton.vue'
import '../tasks/inbox.css'

const route = useRoute(), router = useRouter()
const reviewer = computed(() => !!viewer.value && canReviewApprovals(viewer.value))
const lane = computed<ApprovalLane>(() => route.query.view === 'inbox' && reviewer.value ? 'inbox' : 'mine')
const selectedId = computed(() => typeof route.query.id === 'string' ? route.query.id : '')
const formOpen = computed(() => route.query.action === 'new' && !selectedId.value)
const rows = shallowRef<Approval[]>([]), detail = shallowRef<Approval>()
const offset = ref(0), hasMore = ref(false), loading = ref(false)
const loadingDetail = ref(false), saving = ref(false), note = ref('')
const listError = ref(''), detailError = ref(''), receipt = ref('')
const mayDecide = computed(() => !!detail.value && reviewer.value && detail.value.status === 'PENDING'
  && detail.value.sopId !== 'resource/review' && detail.value.submittedBy !== viewer.value?.employeeId)
const contractLink = computed(() => reviewer.value && viewer.value?.permissions.includes('contracts.original.read'))
const attachments = computed(() => detail.value?.item.attachments.filter(file => file.domain !== 'office-request') ?? [])
const projectLink = computed(() => !!viewer.value && canReadProjects(viewer.value))
const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai' })
const time = (iso: string) => dateFormat.format(new Date(iso))
const person = (id: string) => id === viewer.value?.employeeId ? viewer.value.displayName : id
let listSerial = 0, detailSerial = 0

async function loadList(more = false) {
  const serial = ++listSerial
  listError.value = ''
  loading.value = true
  if (!more) { rows.value = []; offset.value = 0; hasMore.value = false }
  try {
    const items = await approvalActions.list(lane.value, offset.value, 30)
    if (serial !== listSerial) return
    const known = new Set(rows.value.map(row => row.id))
    rows.value = [...rows.value, ...items.filter(row => !known.has(row.id))]
    offset.value += items.length
    hasMore.value = items.length === 30
  } catch (e) {
    if (serial === listSerial) listError.value = errorMessage(e)
  } finally {
    if (serial === listSerial) loading.value = false
  }
}

async function loadDetail() {
  const serial = ++detailSerial, id = selectedId.value
  detail.value = undefined
  loadingDetail.value = !!id
  detailError.value = ''
  saving.value = false
  if (!id || !viewer.value) return
  try {
    const result = await approvalActions.detail(id)
    if (serial !== detailSerial) return
    if (result.id !== id) throw new Error('审批单与所选记录不一致')
    detail.value = result
  } catch (e) {
    if (serial === detailSerial) detailError.value = errorMessage(e)
  } finally {
    if (serial === detailSerial) loadingDetail.value = false
  }
}

function setLane(next: ApprovalLane) {
  void router.replace({ query: { view: next === 'inbox' ? 'inbox' : undefined } })
}
function closeForm() {
  if (formOpen.value) void router.replace({ query: { ...route.query, action: undefined } })
}
function closeDetail() {
  if (!saving.value && selectedId.value) void router.replace({ query: { ...route.query, id: undefined } })
}
function openItem(id: string) {
  void router.replace({ query: { ...route.query, id, action: undefined } })
}
async function submitted({ id }: { id: string }) {
  const wasMine = lane.value === 'mine'
  await router.replace({ query: { id } })
  if (wasMine) void loadList()
  receipt.value = '申请已提交'
}
async function decide(decision: ApprovalDecision) {
  const item = detail.value, serial = detailSerial
  if (!item || saving.value || !mayDecide.value || (decision === 'RETURN' && !note.value.trim())) return
  saving.value = true
  detailError.value = ''
  try {
    const result = await approvalActions.decide(item.id, decision, note.value)
    if (serial !== detailSerial) return
    if (result.id !== item.id || result.status !== (decision === 'RETURN' ? 'RETURNED' : 'APPROVED')) {
      throw new Error('审批回执与本次操作不一致，请刷新核对')
    }
    detail.value = result
    receipt.value = decision === 'RETURN' ? '申请已退回' : '审批已通过'
    void loadList()
  } catch (e) {
    if (serial !== detailSerial) return
    // A decision may already have been committed. Read the current authorized state before retrying.
    const message = errorMessage(e)
    await loadDetail()
    if (serial + 1 === detailSerial) {
      detailError.value = [message, detailError.value].filter(Boolean).join('。')
      void loadList()
    }
  } finally {
    if (serial === detailSerial) saving.value = false
  }
}

watch([viewer, lane], () => {
  receipt.value = ''
  if (viewer.value) void loadList()
  else { listSerial++; rows.value = [] }
}, { immediate: true })
watch([viewer, selectedId], () => { note.value = ''; void loadDetail() }, { immediate: true })
onBeforeUnmount(() => { listSerial++; detailSerial++ })
</script>

<template>
  <section v-if="viewer" class="task-inbox approval-page">
    <header class="inbox-heading">
      <div class="inbox-heading-title"><ClipboardCheck :size="20" /><h1>办公与审批</h1></div>
      <div class="inbox-tools">
        <ElButton aria-label="刷新审批列表" :icon="RefreshCw" :disabled="loading" @click="loadList()" />
        <ElButton type="primary" :icon="Plus" @click="router.replace({ query: { ...route.query, id: undefined, action: 'new' } })">发起申请</ElButton>
      </div>
    </header>
    <nav class="inbox-controls" aria-label="审批栏目">
      <div class="inbox-tabs">
        <button type="button" :aria-current="lane === 'mine' ? 'page' : undefined" @click="setLane('mine')">我发起的</button>
        <button v-if="reviewer" type="button" :aria-current="lane === 'inbox' ? 'page' : undefined" @click="setLane('inbox')">待我审批</button>
      </div>
    </nav>
    <div class="inbox-scroll" :aria-busy="loading">
      <p v-if="receipt" role="status" class="approval-receipt">{{ receipt }}</p>
      <p v-if="listError" class="inbox-alert" role="alert">{{ listError }}</p>
      <div v-if="!rows.length && !listError" class="inbox-empty">
        <span><Inbox :size="22" /></span>
        <h2>{{ loading ? '正在读取审批单…' : lane === 'inbox' ? '暂无待你审批的事项' : '暂无发起的申请' }}</h2>
      </div>
      <div v-if="rows.length" class="inbox-group">
        <article v-for="row in rows" :key="row.id" class="inbox-row">
          <span class="task-symbol"><FileText :size="18" /></span>
          <div class="task-copy">
            <button class="task-title approval-title" @click="openItem(row.id)">{{ row.item.title }}</button>
            <p>{{ person(row.submittedBy) }}<i>·</i><time :datetime="row.createdAt">{{ time(row.createdAt) }}</time></p>
          </div>
          <span class="task-state">{{ approvalStatuses[row.status] }}</span>
        </article>
      </div>
      <ElButton v-if="hasMore" :disabled="loading" @click="loadList(true)">继续加载</ElButton>
      <aside v-if="contractLink || projectLink" class="approval-domains" aria-label="业务专审">
        <span>业务专审</span>
        <RouterLink v-if="contractLink" :to="{ name: 'contract-intake', query: { view: 'ledger', scope: 'list' } }">到合同台账查看送审材料</RouterLink>
        <RouterLink v-if="projectLink" :to="{ name: 'projects' }">到项目中查看方案审查</RouterLink>
      </aside>
    </div>
    <OfficeRequestForm :key="viewer.employeeId" :open="formOpen" @close="closeForm" @submitted="submitted" />
    <AdminDialog :model-value="!!selectedId" title="审批详情" width="min(660px, 94vw)"
      :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" @update:model-value="!$event && closeDetail()">
      <p v-if="loadingDetail" role="status">正在读取审批详情…</p>
      <p v-if="detailError" role="alert" class="inbox-alert">{{ detailError }}</p>
      <article v-if="detail" class="approval-detail">
        <span class="task-state">{{ approvalStatuses[detail.status] }}</span>
        <h2>{{ detail.item.title }}</h2>
        <dl>
          <dt>申请人</dt><dd>{{ person(detail.submittedBy) }}</dd>
          <dt>申请时间</dt><dd>{{ time(detail.createdAt) }}</dd>
          <dt>申请内容</dt><dd>{{ detail.item.goal }}</dd>
          <template v-if="detail.item.annotation"><dt>补充说明</dt><dd>{{ detail.item.annotation }}</dd></template>
          <template v-if="attachments.length">
            <dt>随附资料</dt><dd>
              <div v-for="file in attachments" :key="file.domain + '/' + file.id + '/' + file.version">
                <OfficeReceiptButton v-if="file.domain === 'office-receipt'" :approval-id="detail.id" />
                <template v-else>{{ file.domain }} · {{ file.id }} · 版本 {{ file.version }}</template>
              </div>
            </dd>
          </template>
          <template v-if="detail.item.nextAgent"><dt>后续办理人</dt><dd>{{ detail.item.nextAgent }}</dd></template>
          <template v-if="detail.item.prompt"><dt>交接说明</dt><dd>{{ detail.item.prompt }}</dd></template>
          <template v-if="detail.decidedBy"><dt>审批人</dt><dd>{{ person(detail.decidedBy) }}</dd></template>
          <template v-if="detail.decidedAt"><dt>审批时间</dt><dd>{{ time(detail.decidedAt) }}</dd></template>
          <template v-if="detail.reason"><dt>审批意见</dt><dd>{{ detail.reason }}</dd></template>
        </dl>
        <template v-if="mayDecide">
          <label for="approval-note">审批意见</label>
          <ElInput id="approval-note" v-model="note" :disabled="saving" type="textarea" :rows="3" :maxlength="2000" placeholder="退回时请填写原因" />
        </template>
      </article>
      <template #footer>
        <ElButton v-if="detailError && !detail" :disabled="loadingDetail" @click="loadDetail">重新读取</ElButton>
        <ElButton :disabled="saving" @click="closeDetail">关闭</ElButton>
        <template v-if="mayDecide">
          <ElButton :disabled="saving || !note.trim()" @click="decide('RETURN')">退回</ElButton>
          <ElButton type="primary" :disabled="saving" @click="decide('APPROVE')">通过</ElButton>
        </template>
      </template>
    </AdminDialog>
  </section>
</template>

<style scoped>
.approval-title { background: none; border: 0; padding: 0; cursor: pointer; text-align: left; font: inherit; font-weight: 600; }
.approval-domains { display: flex; flex-wrap: wrap; align-items: baseline; column-gap: 16px; row-gap: 6px; border-top: 1px solid var(--mw-line); padding-block: 12px; font-size: 13px; }
.approval-domains span { color: var(--mw-secondary); }
.approval-domains a, .approval-receipt { color: var(--mw-green); }
.approval-receipt { margin: 10px 0; }
.approval-detail h2 { margin: 10px 0; font-size: 18px; overflow-wrap: anywhere; }
.approval-detail dl { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 10px 20px; }
.approval-detail dt, .approval-detail label { color: var(--mw-secondary); }
.approval-detail dd { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.approval-detail label { display: block; margin: 18px 0 6px; }
</style>
