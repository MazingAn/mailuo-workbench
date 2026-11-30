<script setup lang="ts">
import { computed, defineAsyncComponent, inject, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowRight, ArrowUpRight, ChevronDown, Ellipsis, FileText, PanelRight } from 'lucide-vue-next'
import { Check, Document, Expand, Fold, FolderOpened, RefreshRight } from '@element-plus/icons-vue'
import { ElAlert, ElButton, ElIcon, ElMessage, ElPopover, ElTag } from 'element-plus'
import AgentComposer from '../../agent/AgentComposer.vue'
import AgentConversationList from '../../agent/AgentConversationList.vue'
import AgentFilePicker from '../../agent/AgentFilePicker.vue'
import AgentMessage from '../../agent/AgentMessage.vue'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import UserMessage from '../../agent/UserMessage.vue'
import SpeechPlayback from '../../agent/SpeechPlayback.vue'
import { projectTranscript } from '../../application/dsh-transcript.mjs'
import PendingQuestionPanel from '../../agent/PendingQuestionPanel.vue'
import ReplyProgress from '../../agent/ReplyProgress.vue'
import {useReplyStream} from '../../application/reply-stream'
import ReferenceSources from '../../agent/ReferenceSources.vue'
import type { ResourceRef } from '../../api/resources'
import { useProjectSharing } from '../use-project-sharing'
import type { AgentContractPreview, ContractCustomerLink, ContractExtractionProgress, ContractHarnessTurn, ContractReviewSection, FulfillmentStatus, IntakeClause, IntakeCustomer, IntakeRecord, WorkingDraft, WorkingDraftInfo } from '../../api/contract-intake'
import { errorMessage } from '../../api/workstation'
import { applyContractChanges, contractChangeSection, contractReviewSections } from '../../application/contract-draft-changes'
import {
  fulfillmentLabels, fulfillmentTag, loadContractFulfillment, attachWorkingContractOriginal, createWorkingContract, loadIntakeDraft, askContractHarness, checkContractFile, discardContractExtraction, displayContractNumber, emptyContractReview, enrichWorkingContract,
  listWorkingContracts, loadContractHarnessHistory, loadWorkingContract, mergeRetriedContract, missingReviewFields,
  openContractOriginal, readWorkingContract, refreshContractSchedule,
  registerWorkingContract, retainContractEdits, retryContractPages, reviewFromPreview, reviewProblem, saveWorkingContract,
  uploadWorkingContract, type ContractReview, type ContractWorkingFields,
} from '../../application/contract-intake'
import ContractAgentResult from './ContractAgentResult.vue'
import ContractConfirm from './ContractConfirm.vue'
import ContractDraftChangeCard from './ContractDraftChangeCard.vue'
import ContractExtractionStatus from './ContractExtractionStatus.vue'
import './contract-chat.css'
import './contract-workspace.css'
import { workspaceSlotsKey } from '../workspace-slots'
import { activeConversation, organizationFor, refreshConversationOrganization, readConversationOrganization, saveConversationOrganization, startContractConversation, recordConversationActivity } from '../../application/conversation-organization'
import ConversationOrganizer from '../history/ConversationOrganizer.vue'
import ContractFollowUpChat from './ContractFollowUpChat.vue'

const ContractOriginalPreview = defineAsyncComponent(() => import('./ContractOriginalPreview.vue'))

const props = withDefaults(defineProps<{ customer?: IntakeCustomer; active?: boolean; presentation?: 'agent' | 'business'; requestedDraftId?: string }>(), { active: true, presentation: 'agent' })
const workspace = inject(workspaceSlotsKey, undefined)
const router = useRouter()
const references=ref<ResourceRef[]>([]),shareProject=ref(''),sharing=useProjectSharing()
const actionsTarget = computed(() => workspace?.actions.value)
const emit = defineEmits<{ busy: [value: boolean]; reset: []; openRecord: [id: string]; openFollowUp: [id: string]; context: [draftId?: string, contractId?: string]; switchMode: [view: 'agent' | 'ledger'] }>()
const current = shallowRef<WorkingDraft<ContractWorkingFields>>()
const fields = shallowRef<ContractWorkingFields>()
const pendingFile = shallowRef<File>()
const receipt = shallowRef<IntakeRecord>()
const registeredState = ref<FulfillmentStatus>()
const recordStateError = ref('')
let stateRequest = 0
async function refreshState() {
  const id = receipt.value?.id, request = ++stateRequest
  if (!id) { registeredState.value = undefined; return }
  recordStateError.value = ''
  try {
    const result = await loadContractFulfillment(id)
    if (!disposed && request === stateRequest && receipt.value?.id === id) registeredState.value = result.state.status
  } catch (failure) { if (!disposed && request === stateRequest) { registeredState.value = undefined; recordStateError.value = errorMessage(failure) } }
}
watch([() => receipt.value?.id, () => props.active, () => props.presentation], () => { if (props.active) void refreshState() })
const recent = ref<WorkingDraftInfo[]>([])
const uploading = ref(false)
const opening = ref(false)
const openingOriginal = ref(false)
const reading = ref(false)
const harnessRunning = ref(false)
const registeredChatBusy = ref(false)
const historyLoading = ref(false)
const listLoading = ref(false)
const hasEarlier = ref(false)
let listOffset = 0
let listRequest = 0
const sidebarOpen = ref(window.innerWidth >= 1050)
const historyError = ref('')
const chatError = ref('')
const question = ref('')
const composer = ref<InstanceType<typeof AgentComposer>>()
const registeredComposerHost = ref<HTMLElement>()
const navigationOpen = ref(false)
const organizing = ref(false)
const pendingNodes = ref(0)
const pendingQuestion = ref('')
const replyStream=reactive(useReplyStream())
const turns = ref<ContractHarnessTurn[]>([])
const transcript = computed(() => projectTranscript(turns.value, row => row.question, row => row.answer))
const latestQuestion = computed(() => turns.value.at(-1)?.pendingQuestion)
async function answerPending(value: string, expectedId?: string) {
  if (busyNavigation.value || !latestQuestion.value || (expectedId && expectedId !== latestQuestion.value.id)) throw new Error('待答问题已更新')
  await sendQuestion(value, [], '', expectedId)
  if (chatError.value) throw new Error(chatError.value)
}
const reviewFolded = ref(false)
const reviewMain = ref<HTMLElement>()
const reviewCard = ref<InstanceType<typeof ContractAgentResult>>()
const previewPage = ref<number>()
const previewQuote = ref('')
const narrowPreview = window.matchMedia('(max-width: 850px)')
const previewOverlay = ref(narrowPreview.matches)
watch([previewPage, previewOverlay, () => props.active], ([page, overlay, active]) => {
  if (workspace) { workspace.originalVisible.value = active && !!page && !overlay; workspace.originalOverlay.value = active && !!page && overlay }
}, { immediate: true })
let previewTrigger: HTMLElement | undefined
const saving = ref(false)
const registering = ref(false)
const scheduling = ref(false)
const progress = ref<ContractExtractionProgress>()
const retrying = ref<number[]>([])
const reopenedOn = ref<string | null>(null)
const searching = ref(false)
const error = ref('')
const readError = ref('')
const saved = ref('')
let activeRead = 0
let disposed = false
let saveQueue = Promise.resolve(true)
let scheduleRequest = 0
let scheduleTask = Promise.resolve()

const filename = computed(() => current.value?.filename ?? pendingFile.value?.name)
const contextMatches = computed(() => !props.requestedDraftId || props.requestedDraftId === current.value?.id)
const hasOriginal = computed(() => contextMatches.value && !!current.value && current.value.hasOriginal !== false)
const isPdf = computed(() => /\.pdf$/i.test(filename.value ?? ''))
const reviewDate = computed(() => {
  const readOn = fields.value?.result?.referenceOn
  return reopenedOn.value && (!readOn || reopenedOn.value > readOn) ? reopenedOn.value : readOn
})
const providerModels = computed(() => [...new Set(fields.value?.result?.directBatches
  ?.flatMap(batch => batch.providerModel ? [batch.providerModel] : []) ?? [])])
const busyNavigation = computed(() => uploading.value || opening.value || registering.value || reading.value || !!pendingQuestion.value || registeredChatBusy.value)
const conversations = computed(() => {
  const items = new Map(recent.value.map(item => [item.id, item]))
  if (current.value) {
    const { id, filename } = current.value
    items.set(id, { id, filename, title: receipt.value?.title || current.value.fields?.review.title || null,
      registered: !!receipt.value })
  }
  return [...items.values()].filter(item => {
    const kind = item.registered ? 'CONTRACT_FOLLOW_UP' : 'CONTRACT_DRAFT'
    return organizationFor(kind, item.id)?.conversationStarted && activeConversation(kind, item.id)
  }).map(item => ({ id: item.id, title: item.title || item.filename,
    detail: item.filename, pending: item.id === current.value?.id && !item.registered && !!(reviewTodoCount.value || problem.value),
    status: item.registered ? '已登记到台账' : item.id === current.value?.id && reviewTodoCount.value
      ? `还有 ${reviewTodoCount.value} 项待核对` : item.id === current.value?.id ? saved.value || '录入待保存' : '录入已保存' }))
})
const missing = computed(() => {
  if (!fields.value) return []
  return [...missingReviewFields(fields.value.review), ...(!fields.value.customerConfirmed ? ['客户关联'] : [])]
})
const problem = computed(() => fields.value ? reviewProblem(fields.value.review) : '')

const reviewTodoCount = computed(() => missing.value.length + pendingNodes.value)
const readingSummary = computed(() => progress.value?.totalPages
  ? `${progress.value.recognizedPages} / ${progress.value.totalPages} 页已识别` + (progress.value.failedPages.length ? ` · ${progress.value.failedPages.length} 页待重试` : '')
  : undefined)
const replyText = computed(() => {
  const review = fields.value?.review
  if (!review) return ''
  return [review.title, `甲方：${review.partyA}`, `乙方：${review.partyB}`, `合同编号：${displayContractNumber(review.number)}`,
    `签订日期：${review.lifecycle.signedOn || '待核对'}`, `金额：${review.content.amount || '待核对'} ${review.content.currency || ''}`,
    review.content.summary || '', ...review.content.payments.map(row => `${row.text}：${row.due || '待核对'}`)].filter(Boolean).join('\n')
})
function useSuggestion(text: string) {
  question.value = text
  void nextTick(() => composer.value?.focus())
}
function reviewPending() {
  if (missing.value.length || problem.value) { reviewRequired(); return }
  reviewFolded.value = false
  reviewCard.value?.reveal('identity')
  void nextTick(() => {
    const target = reviewMain.value?.querySelector<HTMLElement>('[data-review-section="pending"]')
    target?.scrollIntoView({ block: 'nearest' }); target?.focus({ preventScroll: true })
  })
}

function initialFields(): ContractWorkingFields {
  return { review: emptyContractReview(), suggested: emptyContractReview(), customer: null, customerConfirmed: false,
    retryId: null, result: null, notices: [] }
}

async function refreshList(older = false) {
  if (listLoading.value && older) return
  const offset = older ? listOffset : 0
  const request = ++listRequest
  listLoading.value = true
  try {
    const [rows] = await Promise.all([listWorkingContracts(offset), refreshConversationOrganization()])
    if (request !== listRequest || disposed) return
    const items = new Map((older ? recent.value : []).map(item => [item.id, item]))
    for (const row of rows) items.set(row.id, row)
    recent.value = [...items.values()]
    listOffset = offset + rows.length
    hasEarlier.value = rows.length === 30
  }
  catch (failure) { if (!disposed) error.value = errorMessage(failure) }
  finally { if (request === listRequest) listLoading.value = false }
}

function updatePreviewMode(event: MediaQueryListEvent) { previewOverlay.value = event.matches }
onMounted(() => {
  narrowPreview.addEventListener('change', updatePreviewMode)
  void refreshList()
  if (props.requestedDraftId) void openDraft(props.requestedDraftId)
})
onBeforeUnmount(() => {
  if (workspace) { workspace.originalVisible.value = false; workspace.originalOverlay.value = false }
  narrowPreview.removeEventListener('change', updatePreviewMode)
  disposed = true
  activeRead++
})

watch([() => props.requestedDraftId, () => props.active, () => props.presentation], ([id, active, presentation]) => {
  if (id && id !== current.value?.id) void openDraft(id)
  else if (!id && active && presentation === 'agent' && current.value) showDraft()
  if (active && presentation === 'agent' && current.value && (!id || current.value.id === id))
    void startContractConversation(current.value.id).catch(failure => { error.value = errorMessage(failure) })
})
function publishContext() { emit('context', current.value?.id, receipt.value?.id) }
async function prepareNavigation() {
  if (busyNavigation.value || pendingQuestion.value) { ElMessage.info('当前合同正在处理，请等本次操作完成后切换。'); return false }
  return !current.value || !!receipt.value || await persist()
}
let creatingManual = false
async function createManual() {
  if (creatingManual) return
  creatingManual = true
  try {
    if (!await prepareNavigation()) return
    opening.value = true
    emit('busy', true)
    showDraft(await createWorkingContract())
    await persist()
    void refreshList()
  } catch (failure) { error.value = errorMessage(failure) }
  finally { opening.value = false; creatingManual = false; emit('busy', false) }
}

defineExpose({ prepareNavigation, createManual, refreshList, refreshState, currentId: computed(() => current.value?.id) })

function update(change: Partial<ContractWorkingFields>) {
  if (!fields.value) return
  fields.value = { ...fields.value, ...change }
  saved.value = ''
}

function editReview(review: ContractReview) {
  const roleChanged = review.ourSide !== fields.value?.review.ourSide
  update({ review, ...(roleChanged && { customerConfirmed: false }) })
}

function persist(showResult = false) {
  const target = current.value?.id
  const operation = saveQueue.then(async () => {
    let calculation: Promise<void>
    do {
      calculation = scheduleTask
      await calculation
    } while (calculation !== scheduleTask)
    const job = current.value
    const form = fields.value
    if (!job || !form || job.id !== target || disposed || receipt.value) return false
    if (job.fields && JSON.stringify(job.fields) === JSON.stringify(form)) {
      if (showResult) saved.value = '录入内容已保存'
      return true
    }
    saving.value = true
    if (showResult) error.value = ''
    try {
      const response = await saveWorkingContract(job, form)
      if (disposed || current.value?.id !== job.id) return false
      current.value = response
      error.value = ''
      if (fields.value === form) saved.value = '录入内容已保存'
      return true
    } catch (failure) {
      if (!disposed) error.value = errorMessage(failure)
      return false
    } finally { saving.value = false }
  })
  saveQueue = operation
  return operation
}

function showDraft(job?: WorkingDraft<ContractWorkingFields>) {
  activeRead++
  reading.value = false
  harnessRunning.value = false
  turns.value = []
  reviewFolded.value = false
  question.value = ''
  references.value=[];shareProject.value=''
  historyError.value = ''
  chatError.value = ''
  historyLoading.value = false
  previewPage.value = undefined
  retrying.value = []
  current.value = job
  if (job && !job.registered && job.hasOriginal !== false && isPdf.value && window.innerWidth >= 1280) previewPage.value = 1
  reopenedOn.value = job?.referenceOn ?? null
  pendingNodes.value = 0
  fields.value = job && (job.fields ?? initialFields())
  pendingFile.value = undefined
  receipt.value = job?.registered ?? undefined
  progress.value = fields.value?.result?.progress
  saved.value = job ? '录入内容已保存' : ''
  searching.value = false
  error.value = ''
  readError.value = ''
  emit('reset')
  publishContext()
  if (job && !job.registered) void loadHistory(job.id)
  if (fields.value && !receipt.value && [...fields.value.review.content.milestones, ...fields.value.review.content.payments]
      .some(row => row.extensionMonths || row.actualOn)) void recalculate()
}

async function newConversation() {
  if (!busyNavigation.value) await router.push({ name: 'general-chat' })
}

const deletedDraftId = ref('')
async function openDraft(id: string, restore = false) {
  if (busyNavigation.value || id === current.value?.id) return
  opening.value = true
  try {
    if (current.value && !receipt.value && !await persist()) return
    const organization = await readConversationOrganization('CONTRACT_DRAFT', id)
    if (organization.kind === 'CONTRACT_FOLLOW_UP' && props.presentation === 'agent') {
      opening.value = false
      await router.replace({ name: 'contract-follow-up-chat', params: { contractId: organization.subjectId } })
      return
    }
    if (organization.state === 'DELETED') {
      if (props.presentation !== 'agent') throw new Error('这条记录已删除，可到合同台账的已删除列表恢复。')
      if (!restore || id !== deletedDraftId.value) {
        deletedDraftId.value = id
        error.value = ''
        return
      }
      await saveConversationOrganization(organization.kind, id, { version: organization.version,
        category: organization.category, projectId: organization.projectId, state: 'ACTIVE' })
    }
    deletedDraftId.value = ''
    const job = await loadWorkingContract(id)
    if (!disposed) {
      if (props.presentation === 'agent') await startContractConversation(id)
      showDraft(job)
      if (window.innerWidth < 1050) sidebarOpen.value = false
    }
  } catch (failure) { if (!disposed) error.value = errorMessage(failure) }
  finally { opening.value = false }
}

async function upload(file: File, retry = false) {
  if (busyNavigation.value) return
  if (current.value && current.value.hasOriginal !== false) {
    error.value = '当前事项已有合同原件。录入另一份合同，请从合同台账新建合同录入对话。'
    return
  }
  try { checkContractFile(file) }
  catch (failure) { error.value = errorMessage(failure); return }
  uploading.value = true
  emit('busy', true)
  try {
    if (current.value && !receipt.value && !await persist()) return
    const manualDraft = current.value?.hasOriginal === false ? current.value : undefined
    const retainedFields = manualDraft ? fields.value : undefined
    activeRead++
    current.value = manualDraft
    previewPage.value = undefined
    if (!manualDraft) turns.value = []
    reviewFolded.value = false
    historyLoading.value = false
    historyError.value = ''
    chatError.value = ''
    if (!manualDraft) question.value = ''
    reopenedOn.value = null
    receipt.value = undefined
    pendingFile.value = file
    if (!retry) fields.value = retainedFields ?? initialFields()
    progress.value = undefined
    reading.value = false
    harnessRunning.value = false
    retrying.value = []
    searching.value = false
    error.value = ''
    readError.value = ''
    saved.value = ''
    emit('reset')
    const job = manualDraft ? await attachWorkingContractOriginal(manualDraft, file) : await uploadWorkingContract(file)
    if (disposed) return
    current.value = job
    if (props.presentation === 'agent') await startContractConversation(job.id)
    pendingFile.value = undefined
    saved.value = '原件已保存'
    publishContext()
    if (await persist()) void refreshList()
  } catch (failure) { if (!disposed) error.value = errorMessage(failure) }
  finally { uploading.value = false; emit('busy', false) }
  if (current.value && !error.value && !disposed) void runRead('original')
}

function drop(event: DragEvent) {
  if (event.dataTransfer?.files.length === 1) void upload(event.dataTransfer.files[0])
  else error.value = '每次请选择一份合同。'
}

function openOriginal(page?: number, trigger?: HTMLElement) {
  if (!current.value || !hasOriginal.value) return
  if (receipt.value) { void openExternal(page); return }
  if (!isPdf.value) { void openExternal(page); return }
  if (trigger) previewTrigger = trigger
  else if (!previewPage.value && document.activeElement instanceof HTMLElement) previewTrigger = document.activeElement
  previewQuote.value = trigger?.dataset.contractSource || ''
  previewPage.value = page ?? previewPage.value ?? 1
}

function returnToReview() {
  if (previewOverlay.value) { closePreview(); return }
  reviewFolded.value = false
  void nextTick(() => {
    if (!focusReviewOrigin(previewTrigger, true)) reviewMain.value?.focus({ preventScroll: true })
  })
}

function focusReviewOrigin(origin?: HTMLElement, scroll = false) {
  if (!origin?.isConnected) return false
  let target = origin
  for (let ancestor = origin.parentElement; ancestor && ancestor !== reviewMain.value; ancestor = ancestor.parentElement) {
    if (ancestor instanceof HTMLDetailsElement && !ancestor.open) {
      const summary = ancestor.querySelector<HTMLElement>(':scope > summary')
      if (summary) target = summary
    }
  }
  if (target.closest('[inert]') || ![...target.getClientRects()].some(rect => rect.width > 0 && rect.height > 0)) return false
  if (scroll) target.scrollIntoView({ block: 'nearest' })
  target.focus({ preventScroll: true })
  return document.activeElement === target
}

function closePreview() {
  previewPage.value = undefined
  void nextTick(() => {
    if (focusReviewOrigin(previewTrigger)) return
    const label = previewTrigger?.getAttribute('aria-label')
    const replacement = label && [...(reviewMain.value?.querySelectorAll<HTMLElement>('[aria-label]') ?? [])]
      .find(element => element.getAttribute('aria-label') === label && element.getClientRects().length)
    if (!focusReviewOrigin(replacement instanceof HTMLElement ? replacement : undefined)) reviewMain.value?.focus({ preventScroll: true })
  })
}

function reviewRequired() {
  reviewCard.value?.reveal(missing.value[0] === '客户关联' ? 'customer' : 'identity')
  reviewFolded.value = false
  void nextTick(() => focusRequired())
}

function focusRequired() {
  const id = missing.value[0] === '客户关联' ? 'contract-review-customer' : 'contract-review-fields'
  const section = reviewMain.value?.querySelector<HTMLElement>(`#${id}`)
  if (section instanceof HTMLDetailsElement) section.open = true
  section?.scrollIntoView({ block: 'start' })
  section?.focus({ preventScroll: true })
}

async function scrollToLatest() {
  await nextTick()
  if (reviewMain.value) reviewMain.value.scrollTop = reviewMain.value.scrollHeight
}

async function loadHistory(id: string) {
  historyLoading.value = true
  historyError.value = ''
  try {
    const history = await loadContractHarnessHistory(id)
    if (disposed || current.value?.id !== id) return
    turns.value = history
    reviewFolded.value = !!history.length
    if (history.length) void scrollToLatest()
    else if (reviewMain.value) reviewMain.value.scrollTop = 0
  } catch (failure) {
    if (!disposed && current.value?.id === id) historyError.value = errorMessage(failure)
  } finally { if (!disposed && current.value?.id === id) historyLoading.value = false }
}

async function sendQuestion(message?: string,contextReferences:ResourceRef[]=references.value,sharedProjectId=shareProject.value,expectedQuestionId?:string) {
  const id = current.value?.id
  const text = message ?? question.value.trim()
  if (!id || !text || busyNavigation.value || historyLoading.value || receipt.value) return
  pendingQuestion.value = text
  replyStream.begin()
  chatError.value = ''
  try {
    if (!await persist()) { replyStream.fail();chatError.value = '请先保存录入内容再发送。'; return }
    question.value = ''
    reviewFolded.value = true
    void scrollToLatest()
    const reply = await askContractHarness(id, text,contextReferences,event=>{if(!disposed&&current.value?.id===id){replyStream.receive(event);void scrollToLatest()}},expectedQuestionId)
    replyStream.complete(reply.answer)
    if (!disposed && current.value?.id === id) turns.value.push(reply)
    if(sharedProjectId)await sharing.share(sharedProjectId,text,reply.answer,reply.references||contextReferences)
    try { await recordConversationActivity('CONTRACT_DRAFT', id) }
    catch (failure) { if (!disposed) chatError.value = '回复已保存，最近对话更新失败：' + errorMessage(failure) }
  } catch (failure) {
    if (disposed || current.value?.id !== id) return
    replyStream.fail()
    chatError.value = errorMessage(failure)
    if (expectedQuestionId) { turns.value = []; await loadHistory(id) }
    else question.value = text
  } finally { pendingQuestion.value = ''; void scrollToLatest() }
}

async function revealReview(section: ContractReviewSection) {
  reviewFolded.value = false
  reviewCard.value?.reveal(section)
  await nextTick()
  const element = reviewMain.value?.querySelector<HTMLElement>(`[data-review-section="${section}"]`)
  if (element instanceof HTMLDetailsElement) element.open = true
  element?.scrollIntoView({ block: 'nearest' })
  element?.focus({ preventScroll: true })
}

async function applyTurn(turn: ContractHarnessTurn) {
  if (!fields.value || receipt.value || busyNavigation.value || scheduling.value) return
  const result = applyContractChanges(fields.value.review, turn.changes)
  if (!result) return
  update({ review: result.review, ...(result.needsCustomerReview && { customerConfirmed: false }) })
  if (result.recalculate) await recalculate()
  if (await persist()) ElMessage.success('已应用到录入内容，请核对修改项')
}

async function openExternal(page?: number) {
  const job = current.value
  if (!job || openingOriginal.value) return
  openingOriginal.value = true
  try {
    if (receipt.value) {
      const record = await loadIntakeDraft(receipt.value.id)
      if (!record.contract.canOpenOriginal || !record.filename) throw new Error('当前账号无权查看这份合同的原件')
      await openContractOriginal(receipt.value.id, record.filename, record.contract.revision, page)
    } else await openContractOriginal(job.id, job.filename, undefined, page)
  }
  catch (failure) { if (!disposed) ElMessage.error(errorMessage(failure)) }
  finally { openingOriginal.value = false }
}

async function applyReadResult(result: AgentContractPreview, partial = false, pages: number[] = []) {
  const state = fields.value!
  const next = reviewFromPreview(result.preview, result.parties)
  const replaceSources = pages.filter(page => result.progress.reviewedPages?.includes(page)).map(page => `第${page}页`)
  const review = partial
    ? mergeRetriedContract(state.review, state.suggested, result.preview, replaceSources)
    : retainContractEdits(state.review, state.suggested, next)
  if (partial) {
    if (!review.partyA && state.review.partyA === state.suggested.partyA) review.partyA = next.partyA
    if (!review.partyB && state.review.partyB === state.suggested.partyB) review.partyB = next.partyB
  }
  update({
    review, suggested: partial ? mergeRetriedContract(state.suggested, state.suggested, result.preview, replaceSources) : next,
    customer: state.customerConfirmed ? state.customer : result.parties?.customer ?? state.customer,
    retryId: result.retryId,
    result: { engine: result.engine, modelName: result.modelName, progress: result.progress, referenceOn: result.referenceOn,
      directBatches: result.directBatches },
    notices: result.preview.notices,
  })
  progress.value = result.progress
  if (review.lifecycle.signedOn !== next.lifecycle.signedOn || !partial &&
      (review.content.milestones !== next.content.milestones || review.content.payments !== next.content.payments))
    await recalculate()
  if (!registering.value) void persist()
}

async function runRead(mode: 'original' | 'retry', pages: number[] = []) {
  const job = current.value
  if (!job || !hasOriginal.value || reading.value || registering.value || receipt.value) return
  const turn = ++activeRead
  reading.value = true
  readError.value = ''
  retrying.value = pages
  const previousProgress = progress.value
  const valid = () => !disposed && turn === activeRead
  const acceptingChanges = () => valid() && !receipt.value && !registering.value
  const report = (value: ContractExtractionProgress) => { if (acceptingChanges()) progress.value = value }
  let local: AgentContractPreview | undefined
  try {
    const id = fields.value?.retryId
    local = mode === 'retry' && id ? await retryContractPages(id, pages, '', report)
      : await readWorkingContract(job.id, '', report)
    if (!acceptingChanges()) {
      if (local.retryId && local.retryId !== id) void discardContractExtraction(local.retryId).catch(() => {})
      return
    }
    const partial = mode === 'retry' && local.engine !== 'workstation-local' || local.engine === 'workstation-text' && !!fields.value?.result
    if (mode === 'original' && id && local.retryId !== id) void discardContractExtraction(id).catch(() => {})
    await applyReadResult(local, partial, pages)
    const recovered = pages.filter(page => !local?.progress.failedPages.includes(page) && !local?.progress.blankPages?.includes(page))
    if (acceptingChanges() && local.retryId && local.engine === 'workstation-local' && (mode === 'original' || recovered.length)) {
      harnessRunning.value = true
      const enriched = await enrichWorkingContract(job.id, local.retryId, recovered, report)
      if (enriched && acceptingChanges()) await applyReadResult(enriched)
    }
  } catch (failure) {
    if (acceptingChanges()) {
      progress.value = local?.progress ?? previousProgress
      readError.value = local ? '已保留工作站识别结果。' + errorMessage(failure) : errorMessage(failure)
    }
  } finally { if (valid()) { reading.value = false; harnessRunning.value = false; retrying.value = [] } }
}

function confirmCustomer(customer: ContractCustomerLink) {
  update({ customer, customerConfirmed: true })
  searching.value = false
  void persist()
}

function toggleCustomerConfirmation() {
  const customer = fields.value?.customer
  if (!customer) return
  if (fields.value?.customerConfirmed) {
    update({ customerConfirmed: false })
    void persist()
  } else confirmCustomer(customer)
}

function mergeScheduleRows(rows: IntakeClause[], calculated: IntakeClause[]) {
  let index = 0
  return rows.map(row => row.text.trim() ? calculated[index++] ?? row : row)
}

function recalculate() {
  const review = fields.value?.review
  if (!review) return Promise.resolve()
  const draft = current.value?.id
  const request = ++scheduleRequest
  scheduling.value = true
  scheduleTask = refreshContractSchedule(review).then(({ payments, milestones }) => {
    const active = fields.value?.review
    if (disposed || request !== scheduleRequest || current.value?.id !== draft || !active
        || active.lifecycle.signedOn !== review.lifecycle.signedOn
        || active.content.payments !== review.content.payments || active.content.milestones !== review.content.milestones) return
    update({ review: { ...active, content: { ...active.content,
      payments: mergeScheduleRows(active.content.payments, payments), milestones: mergeScheduleRows(active.content.milestones, milestones) } } })
  }).catch(failure => {
    if (!disposed && request === scheduleRequest) error.value = errorMessage(failure)
  }).finally(() => {
    if (request === scheduleRequest) scheduling.value = false
  })
  return scheduleTask
}

async function saveActualRecord() {
  const draft = current.value?.id
  await recalculate()
  if (draft && current.value?.id === draft && !disposed) void persist()
}

async function register() {
  const job = current.value
  const checked = fields.value
  if (!job || !checked?.customer || missing.value.length || problem.value || busyNavigation.value || scheduling.value) return
  registering.value = true
  emit('busy', true)
  error.value = ''
  try {
    if (!await persist()) return
    const savedDraft = current.value
    if (!savedDraft || savedDraft.id !== job.id) return
    const result = await registerWorkingContract(savedDraft, checked.review, checked.customer.id)
    if (disposed) return
    receipt.value = result
    if (current.value) current.value = { ...current.value, registered: result }
    publishContext()
    previewPage.value = undefined
    activeRead++
    reading.value = false
    retrying.value = []
    if (checked.retryId) void discardContractExtraction(checked.retryId).catch(() => {})
    void refreshList()
  } catch (failure) { if (!disposed) error.value = errorMessage(failure) }
  finally { registering.value = false; emit('busy', false) }
}
</script>

<template>
  <section class="contract-chat contract-working-editor" :data-presentation="presentation" :aria-label="presentation === 'business' ? '合同录入' : '智能体录入'" @dragover.prevent @drop.prevent="drop">
    <Teleport v-if="active && actionsTarget" :to="actionsTarget">
      <span class="mw-save-indicator" :class="{ 'is-pending': current && !saved }" role="status"><span />{{ saving ? '正在保存…' : saved || (current ? '录入待保存' : '等待上传') }}</span>
      <ElPopover v-model:visible="navigationOpen" trigger="click" placement="bottom-end" :width="165" popper-class="admin-theme contract-entry-popover">
        <template #reference><button class="mw-icon-button" type="button" aria-label="合同录入其他操作"><Ellipsis aria-hidden="true" /></button></template>
        <nav class="contract-entry-menu" aria-label="合同录入其他操作" @click="navigationOpen = false"><slot name="navigation" /></nav>
      </ElPopover>
      <button class="mw-subtle mw-original-toggle" type="button" :aria-pressed="!!previewPage" :disabled="!hasOriginal || openingOriginal"
        @click="previewPage ? closePreview() : openOriginal()"><PanelRight aria-hidden="true" />{{ previewPage ? '收起原件' : '对照原件' }}</button>
    </Teleport>
    <header v-if="!workspace" class="contract-working-toolbar">
      <div class="contract-workspace-brand">
        <ElButton text circle :icon="sidebarOpen ? Fold : Expand" :aria-expanded="sidebarOpen"
          :aria-label="sidebarOpen ? '收起对话列表' : '展开对话列表'" @click="sidebarOpen = !sidebarOpen" />
        <div><h1>合同录入</h1><small v-if="filename" :title="filename">{{ receipt?.title || fields?.review.title || filename }}</small></div>
      </div>
      <div class="contract-working-actions">
        <slot name="navigation" />
      </div>
    </header>

    <div class="contract-conversation-workspace" :class="{ 'has-conversation-list': sidebarOpen && !workspace }">
      <AgentConversationList v-if="sidebarOpen && !workspace && presentation === 'agent'" :items="conversations" :selected="current?.id" :disabled="busyNavigation"
        :loading="listLoading" :has-more="hasEarlier" :inert="previewOverlay && !!previewPage"
        @select="openDraft" @create="newConversation" @more="refreshList(true)" />
      <div class="contract-workspace-body" :class="{ 'has-original': !!previewPage }">
      <div class="contract-conversation-main">
    <section ref="reviewMain" class="chat-thread" aria-label="合同对话" tabindex="-1" :inert="previewOverlay && !!previewPage">
      <header v-if="presentation === 'business' && current && contextMatches" class="contract-business-heading">
        <div><small>{{ receipt ? '已登记到合同台账' : '未完成录入 · 尚未登记' }}</small><h2>{{ receipt?.title || fields?.review.title || '未命名合同' }}</h2>
          <p>{{ hasOriginal ? filename : '尚未上传原件，可先填写基本信息' }}</p></div>
        <div class="contract-working-actions"><AgentFilePicker v-if="!hasOriginal && !receipt" :disabled="busyNavigation" accept=".pdf,.docx,.txt" @select="file => upload(file)" /><ElButton :disabled="busyNavigation" @click="emit('switchMode', 'agent')">继续对话</ElButton></div>
      </header>
      <ElButton v-if="current && contextMatches" text :disabled="busyNavigation" @click="organizing = true">整理合同对话</ElButton>
      <div v-if="presentation === 'agent' && deletedDraftId && (!requestedDraftId || deletedDraftId === requestedDraftId)" class="chat-card-actions">
        <span role="status">这条合同录入对话已删除。</span>
        <ElButton :loading="opening" @click="openDraft(deletedDraftId, true)">恢复合同录入对话</ElButton>
      </div>
      <ElAlert v-if="!contextMatches && error" type="error" :title="error" :closable="false" />
      <p v-else-if="!contextMatches && deletedDraftId !== requestedDraftId" role="status">正在读取这份合同事项…</p>
      <div v-show="contextMatches" class="contract-conversation-flow">
      <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
      <div v-if="!fields" class="chat-welcome">
        <ElIcon class="chat-welcome-icon"><Document /></ElIcon>
        <h2>录入一份合同</h2>
        <p>把合同拖到这里，或选择文件开始。</p>
        <AgentFilePicker primary :disabled="busyNavigation" accept=".pdf,.docx,.txt" @select="file => upload(file)" />
        <div class="chat-welcome-navigation"><slot name="navigation" /></div>
      </div>
      <template v-else>
        <header v-if="!receipt && presentation === 'agent'" class="contract-thread-heading mw-thread-heading">
          <small class="mw-eyebrow">合同录入</small>
          <h2>{{ fields.review.title || (hasOriginal ? filename : '未命名合同') }}</h2>
          <div v-if="reviewDate" class="contract-thread-meta">核对参考日 {{ reviewDate }}</div>
        </header>
        <AgentMessage v-if="hasOriginal || pendingFile" role="user">
          <p class="contract-message-text">请录入这份合同。</p>
          <button class="mw-attachment" type="button" :disabled="!hasOriginal || openingOriginal" @click="openOriginal()">
            <span class="mw-file-icon"><FileText aria-hidden="true" /></span>
            <span>{{ filename }}<small>{{ isPdf ? 'PDF' : '合同原件' }}<template v-if="progress?.totalPages"> · {{ progress.totalPages }} 页</template></small></span><ArrowUpRight aria-hidden="true" />
          </button>
        </AgentMessage>
        <AgentMessage v-if="!receipt" role="assistant">
        <template #status><span v-if="readingSummary" class="contract-reading-summary">{{ readingSummary }}</span></template>
        <p v-if="presentation === 'agent'" class="mw-answer"><template v-if="reading || uploading">正在读取合同，已知信息可以直接补充。</template><template v-else-if="!hasOriginal">可以先填写合同基本信息，上传原件后再识别补全。</template><template v-else>合同信息已经整理好了，付款安排和技术事项都在里面。<br v-if="reviewTodoCount" /><button v-if="reviewTodoCount" type="button" class="contract-inline-warning" @click="reviewPending">还有 {{ reviewTodoCount }} 项需要你核对</button><span v-else>登记信息已核对，可以确认登记。</span></template></p>
        <div v-if="uploading || reading || pendingFile" class="contract-read-state" role="status">
          <span v-if="uploading">正在上传到工作站，可先填写已知信息</span>
          <span v-else-if="harnessRunning">{{ progress?.phase === 'agent' ? `正在提取条款 · 第 ${progress.batch} / ${progress.totalBatches} 批` : '正在准备条款提取' }}</span>
          <span v-else-if="reading">{{ progress?.totalPages ? `工作站识别中 · ${progress.recognizedPages} / ${progress.totalPages} 页` : '工作站正在读取原件' }}</span>
          <ElButton v-if="pendingFile && !uploading" size="small" :icon="RefreshRight" @click="upload(pendingFile, true)">重试上传</ElButton>
        </div>
        <ElAlert v-if="readError" :title="readError" type="warning" show-icon :closable="false" />
        <div v-if="presentation === 'agent' && (turns.length || pendingQuestion)" class="contract-review-toggle">
          <span v-if="reviewFolded"><ElIcon><Document /></ElIcon><strong>{{ fields.review.title || '合同核对卡' }}</strong></span>
          <ElButton size="small" text :aria-expanded="!reviewFolded" @click="reviewFolded = !reviewFolded">
            {{ reviewFolded ? '展开核对卡' : '收起核对卡' }}
          </ElButton>
        </div>
        <ContractAgentResult ref="reviewCard" v-show="presentation === 'business' || !reviewFolded" :key="current?.id ?? 'upload'" :draft="fields.review" :disabled="registering"
          :can-open-source="hasOriginal" :scheduling="scheduling"
          :reference-on="reviewDate" :customer-pending="!fields.customerConfirmed" :ready="!!current && !missing.length && !problem" :copy-text="replyText" @pending-count="pendingNodes = $event"
          @update:draft="editReview" @schedule-change="recalculate" @actual-recorded="saveActualRecord" @open-source="openOriginal">
          <template #recognition>
            <details v-if="current" class="contract-read-details">
              <summary><ChevronDown aria-hidden="true" />{{ progress?.failedPages.length ? `查看读取明细 · ${progress.failedPages.length} 页待重试` : '查看读取明细' }}</summary>
              <div class="contract-recognition-details">
                <span v-if="fields.result?.engine === 'desktop-harness-direct'">
                  {{ ['客户端智能体已直连提取', providerModels.join('、') || fields.result.modelName].filter(Boolean).join(' · ') }}
                </span>
                <span v-else-if="fields.result?.engine === 'desktop-harness'">{{ ['客户端智能体已提取', fields.result.modelName].filter(Boolean).join(' · ') }}</span>
                <ContractExtractionStatus v-if="progress" :value="progress" :can-retry="!!fields.retryId" local-only
                  :busy="reading || registering" :retrying="retrying" @retry="pages => runRead('retry', pages)" />
                <ul v-if="fields.result?.directBatches?.length">
                  <li v-for="batch in fields.result.directBatches" :key="batch.index">
                    第 {{ batch.index + 1 }} 批 · {{ batch.providerModel || '供应商未返回型号' }}
                    <template v-if="batch.responseId"> · {{ batch.responseId }}</template>
                  </li>
                </ul>
                <ul v-if="fields.notices.length"><li v-for="note in fields.notices" :key="note">{{ note }}</li></ul>
                <ElButton size="small" text :icon="RefreshRight" :disabled="reading || registering"
                  @click="runRead('original')">重新读取原件</ElButton>
              </div>
            </details>
          </template>
          <template #customer>
            <div id="contract-review-customer" class="contract-customer" data-review-section="customer" tabindex="-1">
              <div class="contract-working-title">
                <div><strong>关联客户</strong><small>{{ fields.customer ? '已匹配到' + fields.customer.name : '尚未匹配到客户' }}</small></div>
              </div>
              <div class="contract-working-actions">
                <button v-if="fields.customer" type="button" class="mw-warm-button" :class="{ 'is-confirmed': fields.customerConfirmed }"
                  :disabled="registering" :aria-pressed="fields.customerConfirmed" :aria-label="fields.customerConfirmed ? '撤销确认关联客户' : '确认关联客户'"
                  @click="toggleCustomerConfirmation">{{ fields.customerConfirmed ? '已确认' : '确认关联' }}<ElIcon><Check /></ElIcon></button>
                <ElButton size="small" text :disabled="registering" @click="searching = !searching">{{ searching ? '收起搜索' : fields.customer ? '更换客户' : '搜索客户' }}</ElButton>
              </div>
              <div v-if="searching" class="contract-customer-search">
                <slot name="customer" :disabled="registering" />
                <ContractConfirm v-if="props.customer" :label="props.customer.name" :confirmed="false" :disabled="registering"
                  @toggle="confirmCustomer(props.customer)" />
              </div>
            </div>
          </template>
          <template #actions>
            <footer class="contract-working-footer">
              <div class="contract-save-state">
                <ElIcon v-if="saved && !saving" class="contract-save-check"><Check /></ElIcon><span v-else class="contract-unsaved-dot" aria-hidden="true" /><small role="status">{{ saving ? '正在保存…' : saved || (current ? '有未保存的修改' : '等待原件上传') }}</small>
                <button v-if="problem || missing.length" type="button" class="contract-required-link" :title="problem || missing.join('、')"
                  @click="reviewRequired">{{ problem ? '登记信息需修正' : `还有 ${missing.length} 项待核对` }}</button>
              </div>
              <div class="contract-working-actions">
                <ElButton text :disabled="!current || registering || scheduling" :loading="saving" @click="persist(true)">保存录入内容</ElButton>
                <ElButton type="primary" :disabled="!current || !!missing.length || !!problem || scheduling || busyNavigation"
                  :loading="registering" @click="register">确认登记<ArrowRight aria-hidden="true" /></ElButton>
              </div>
            </footer>
          </template>
        </ContractAgentResult>
        </AgentMessage>
        <p v-if="historyLoading" class="contract-conversation-status" role="status">正在恢复本地对话…</p>
        <div v-else-if="historyError" class="contract-history-error">
          <ElAlert :title="historyError" type="warning" show-icon :closable="false" />
          <ElButton size="small" text @click="current && loadHistory(current.id)">重新读取对话</ElButton>
        </div>
        <template v-for="{source: turn, prompt: userText, answer} in presentation === 'agent' && !receipt ? transcript : []" :key="turn.id">
          <AgentMessage role="user"><UserMessage class="contract-message-text" :text="userText" /></AgentMessage>
          <AgentMessage role="assistant">
            <MessageMarkdown class="contract-message-text" :text="answer" />
            <SpeechPlayback v-if="!receipt && (turn.id!==turns.at(-1)?.id || replyStream.active || !replyStream.audioState || replyStream.audioState==='stopped' || replyStream.audioError)" :draft-id="current?.id" :text="answer" :disabled="busyNavigation || !active" />
            <ReferenceSources :references="turn.references" />
            <p v-if="turn.rejected" class="contract-conversation-status">本轮变更未通过校验，录入内容没有修改。</p>
            <ContractDraftChangeCard v-if="turn.changes.length" :changes="turn.changes" :review="receipt ? undefined : fields.review"
              :disabled="busyNavigation || scheduling" :can-open-source="!!current && !receipt"
              @apply="applyTurn(turn)" @open-source="openOriginal" />
            <ElButton v-if="!receipt && (turn.section || turn.changes.length)" size="small" text
              @click="revealReview(turn.section || contractChangeSection(turn.changes[0]))">
              查看{{ contractReviewSections[turn.section || contractChangeSection(turn.changes[0])] }}
            </ElButton>
          </AgentMessage>
        </template>
        <template v-if="pendingQuestion && replyStream.active">
          <AgentMessage role="user"><MessageMarkdown class="contract-message-text" :text="pendingQuestion" /></AgentMessage>
          <AgentMessage role="assistant"><ReplyProgress :text="replyStream.text" :status="replyStream.status" :active="replyStream.active" :audio-state="replyStream.audioState" :audio-error="replyStream.audioError" :paused="replyStream.paused" @toggle-audio="replyStream.toggleAudio" @stop-audio="replyStream.stopAudio" @replay-audio="replyStream.replayAudio" /></AgentMessage>
        </template>
        <ReplyProgress v-if="!replyStream.active && replyStream.audioState" :text="chatError && replyStream.phase !== 'complete' ? replyStream.text : ''" :status="replyStream.status" :active="false" :audio-state="replyStream.audioState" :audio-error="replyStream.audioError" :paused="replyStream.paused" @toggle-audio="replyStream.toggleAudio" @stop-audio="replyStream.stopAudio" @replay-audio="replyStream.replayAudio" />
        <ElAlert v-if="chatError" :title="chatError" type="error" show-icon :closable="false" />
        <p v-if="sharing.warning.value" role="alert">{{sharing.warning.value}}<ElButton link :loading="sharing.sharing.value" @click="sharing.retry">重试项目共享</ElButton></p>
        <AgentMessage v-if="receipt" role="assistant">
          <section class="chat-result" aria-label="合同登记回执">
            <ElAlert type="success" :title="`已登记 ${displayContractNumber(receipt.number)} · ${receipt.title}`" show-icon :closable="false" />
            <p v-if="registeredState" class="contract-record-state">履约状态：<ElTag effect="plain" :type="fulfillmentTag(registeredState)">{{ fulfillmentLabels[registeredState] }}</ElTag></p>
            <ElAlert v-if="recordStateError" type="warning" :title="recordStateError" :closable="false" />
            <div class="chat-card-actions">
              <ElButton :icon="Document" plain @click="emit('openRecord', receipt.id)">查看合同</ElButton>
              <ElButton plain @click="emit('openFollowUp', receipt.id)">履约跟进</ElButton>
            </div>
          </section>
        </AgentMessage>
        <ContractFollowUpChat v-if="receipt && presentation === 'agent'" :key="receipt.id" :contract-id="receipt.id"
          history-kind="CONTRACT_DRAFT" :composer-target="registeredComposerHost" :scroll-target="reviewMain" @busy="registeredChatBusy = $event; emit('busy', $event)" />
      </template>
      </div>
    </section>
    <div v-show="presentation === 'agent'" v-if="fields && !receipt" class="contract-composer-dock" :inert="previewOverlay && !!previewPage">
      <div class="contract-suggestions">
        <button type="button" :disabled="busyNavigation" @click="useSuggestion('我想修改质保金的支付期限，请先说明原约定并等我给出新的期限。')">修改质保金期限<ArrowUpRight aria-hidden="true" /></button>
        <button type="button" :disabled="busyNavigation" @click="useSuggestion('请核对合同中的付款节点、比例和日期。')">核对付款节点<ArrowUpRight aria-hidden="true" /></button>
      </div>
      <PendingQuestionPanel v-if="latestQuestion && current && !receipt && !busyNavigation && !historyLoading && active" :session-id="current.id" :question="latestQuestion" :submit="answerPending" />
      <AgentComposer ref="composer" v-model="question" v-model:references="references" v-model:share-project="shareProject" :disabled="!current || reading || uploading || opening || historyLoading || registering"
        :speech-context="['合同录入对话',...turns.slice(-2).map(turn=>turn.question)].join('\n').slice(-2800)" :context-key="current?.id" :busy="!!pendingQuestion" :max-length="16000"
        :placeholder="current && !reading ? '询问合同，或说明要修改哪项录入内容' : '原件读取完成后可继续对话'" @send="sendQuestion">
        <span class="mw-context"><FileText aria-hidden="true" />合同上下文</span>
      </AgentComposer>
      <small class="contract-composer-note">修改先保存到录入内容，由你确认登记。</small>
    </div>
    <div v-if="receipt && presentation === 'agent'" ref="registeredComposerHost" class="contract-composer-dock"
      :inert="previewOverlay && !!previewPage" />
      </div>
      <button v-if="previewPage && previewOverlay" class="contract-original-scrim" type="button" tabindex="-1"
        aria-label="返回合同核对" @click="closePreview" />
      <ContractOriginalPreview v-if="current && previewPage" :key="current.id" :draft-id="current.id" :page="previewPage"
        :overlay="previewOverlay" :quote="previewQuote" :extraction-id="fields?.retryId ?? undefined" @back="returnToReview" @close="closePreview" @page="previewPage = $event" @external="openExternal" />
    </div>
    </div>
    <ConversationOrganizer v-if="organizing && current" kind="CONTRACT_DRAFT" :subject-id="current.id" :title="fields?.review.title || filename || '合同对话'" @close="organizing = false" @saved="organizing = false; refreshList()" />
  </section>
</template>


<style scoped>
.contract-working-editor[data-presentation="business"] .contract-conversation-flow { max-width: none; }
.contract-working-editor[data-presentation="business"] :deep(.agent-message-byline),
.contract-working-editor[data-presentation="business"] .agent-message-user,
.contract-working-editor[data-presentation="business"] .contract-review-toggle { display: none; }
.contract-business-heading { position: sticky; top: 0; z-index: 2; padding: var(--space-3) 0; background: var(--surface-canvas); display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: var(--space-4); margin-bottom: var(--space-5); }
.contract-business-heading h2 { margin: 5px 0; font-size: 22px; font-weight: 550; }
.contract-business-heading small, .contract-business-heading p { color: var(--muted); font-size: 12px; margin: 0; overflow-wrap: anywhere; }
</style>

