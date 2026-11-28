import type { Viewer } from '../api/contracts'
import { intakeApi } from '../api/contract-intake'
import type { AgentContractPreview, ContractCustomerLink, ContractExtractionProgress, ContractFieldEvidence, ContractPreview, FulfillmentStatus, FulfillmentSuggestion, FulfillmentUpdate, InitialFulfillment, IntakeClause, IntakeContent, IntakeRecord, RecordedFulfillmentStatus, WorkingDraft } from '../api/contract-intake'
import { withSession } from './session'

export const readContractOcrPage = (retryId: string, page: number, draftId: string) => withSession(() => intakeApi.ocrPage(retryId, page, draftId))

export const prepareContractPdf = (draftId: string) => withSession(() => intakeApi.preparePdf(draftId))
export const readContractPdfRange = (draftId: string, begin: number, end: number) =>
  withSession(() => intakeApi.readPdfRange(draftId, begin, end))

const ATTACHMENT_CHUNK_BYTES = 1024 * 1024

export const fulfillmentLabels: Record<FulfillmentStatus, string> = {
  UNRECORDED: '待补录状态', PENDING: '待履行', IN_PROGRESS: '履行中', COMPLETED: '已完结', TERMINATED: '已终止',
}

export const contractFulfillmentOptions: RecordedFulfillmentStatus[] = ['PENDING', 'IN_PROGRESS', 'COMPLETED', 'TERMINATED']
export const isClosingContract = (status: FulfillmentStatus | '') => status === 'COMPLETED' || status === 'TERMINATED'
export const displayContractNumber = (number: string) =>
  /^无编号-[0-9a-f-]{36}$/.test(number) ? '无编号' : number

export interface ContractReview {
  number: string
  noNumber: boolean
  title: string
  partyA: string
  partyB: string
  ourSide: 'A' | 'B' | null
  confirmedFields: string[]
  content: IntakeContent
  lifecycle: Omit<InitialFulfillment, 'status'> & { status: FulfillmentStatus | '' }
  signedSource: string | null
  fulfillment: FulfillmentSuggestion | null
  evidence: ContractFieldEvidence[]
}

export function reviewFromPreview({ candidate, content, fulfillment, evidence }: ContractPreview, parties?: AgentContractPreview['parties']): ContractReview {
  return {
    number: candidate?.number ?? '', noNumber: false, title: candidate?.title ?? '',
    partyA: parties?.names.length === 1 ? parties.names[0] : '',
    partyB: parties?.partyBNames?.length === 1 ? parties.partyBNames[0] : '',
    ourSide: parties?.counterpartySide === 'A' ? 'B' : parties?.counterpartySide === 'B' ? 'A' : null,
    confirmedFields: [], content,
    signedSource: candidate?.signedSource ?? null,
    fulfillment: fulfillment ?? null,
    evidence: evidence ?? [],
    lifecycle: { signedOn: candidate?.signedOn ?? null, status: 'UNRECORDED', effectiveOn: null, note: null },
  }
}

export function missingReviewFields(review: ContractReview) {
  return [
    !review.noNumber && !review.number.trim() && '合同编号',
    !review.title.trim() && '合同标题',
    !review.partyA.trim() && '甲方',
    !review.partyB.trim() && '乙方',
  ].filter(Boolean)
}

export function reviewProblem(review: ContractReview) {
  const { amount, currency } = review.content
  if (amount && (!/^\d{1,24}(?:\.\d{1,4})?$/.test(amount) || amount.replace('.', '').length > 24))
    return '合同金额应为数字，最多保留 4 位小数。'
  if (Boolean(amount) !== Boolean(currency) || currency && !/^[A-Z]{3}$/.test(currency))
    return '请同时填写金额和三字母币种，例如 CNY。'
  const { signedOn, effectiveOn } = review.lifecycle
  if (signedOn && effectiveOn && effectiveOn < signedOn) return '状态生效日期不能早于签署日期。'
  return ''
}

export function contractDateDeviation(row: IntakeClause) {
  if (!row.plannedOn || !row.actualOn) return ''
  const days = Math.round((Date.parse(row.actualOn) - Date.parse(row.plannedOn)) / 86_400_000)
  return days === 0 ? '与计划同日' : (days < 0 ? '提前 ' : '晚于计划 ') + Math.abs(days) + ' 天'
}

export const manualActualEvidencePrefix = '经办人补录：'

export function contractNodeDeadline(row: IntakeClause) {
  return row.expectedOn || row.plannedOn || null
}

export function isAcceptanceNode(label: string) {
  return /(?:验收|终验)(?:合格|通过|完成)?(?:日期|日)?$/.test(label.trim())
}

export function dependsOnAcceptance(rule?: string | null) {
  return /(?:验收(?:合格|通过)?|终验)(?:之日起|之日后|日起|之后|后|满)/.test(rule ?? '')
}

export function contractTimingStatus(row: IntakeClause, referenceOn?: string | null) {
  if (!referenceOn) return null
  if (row.actualOn) {
    if (row.actualOn > referenceOn) return { text: '晚于本轮基准日', tone: 'warning' } as const
    const manual = row.actualSource === '经办人确认' || row.actualSource?.startsWith(manualActualEvidencePrefix)
    return { text: manual ? '经办人已补录' : row.actualSource ? '原文已记载' : '已有实际日期',
      tone: 'success' } as const
  }
  const date = contractNodeDeadline(row)
  if (!date) return null
  if (date < referenceOn) return { text: '已到期 · 待核实', tone: 'warning' } as const
  if (date === referenceOn) return { text: '基准日到期 · 待核实', tone: 'warning' } as const
  if (row.expectedOn && row.plannedOn && row.plannedOn < referenceOn)
    return { text: '原约定已到期 · 按预计跟进', tone: 'info' } as const
  return { text: row.expectedOn ? '预计未到期' : '约定未到期', tone: 'info' } as const
}

function retainEdits<T extends object>(current: T, before: T, next: T): T {
  const merged = { ...next }
  for (const key of Object.keys(current) as (keyof T)[]) {
    if (JSON.stringify(current[key]) !== JSON.stringify(before[key])) merged[key] = current[key]
  }
  return merged
}

function retainScheduleEdits(current: IntakeClause[], before: IntakeClause[], next: IntakeClause[]) {
  const key = (row: IntakeClause) => JSON.stringify([row.source, row.text])
  const previous = new Map(before.map(row => [key(row), row]))
  const currentKeys = new Set(current.map(key))
  const changed = new Map(current.filter(row => {
    const old = previous.get(key(row))
    return !old || row.due !== old.due || (row.actualOn ?? null) !== (old.actualOn ?? null)
      || (row.actualSource ?? null) !== (old.actualSource ?? null)
      || (row.extensionMonths ?? null) !== (old.extensionMonths ?? null)
  }).map(row => [key(row), row]))
  const removed = new Set(before.map(key).filter(id => !currentKeys.has(id)))
  if (!changed.size && !removed.size) return next
  const rows = next.filter(row => !removed.has(key(row))).map(row => {
    const edit = changed.get(key(row))
    changed.delete(key(row))
    return edit ?? row
  })
  return [...rows, ...changed.values()]
}

export function retainContractEdits(current: ContractReview, before: ContractReview, next: ContractReview): ContractReview {
  const kept = new Set(current.confirmedFields)
  const editedDate = kept.has('signedOn') || current.lifecycle.signedOn !== before.lifecycle.signedOn
  const editedAmount = kept.has('amount') || current.content.amount !== before.content.amount || current.content.currency !== before.content.currency
  const content = retainEdits(current.content, before.content, next.content)
  content.milestones = retainScheduleEdits(current.content.milestones, before.content.milestones, next.content.milestones)
  content.payments = retainScheduleEdits(current.content.payments, before.content.payments, next.content.payments)
  if (editedAmount) {
    content.amount = current.content.amount
    content.currency = current.content.currency
    content.amountSource = current.content.amountSource
  }
  for (const field of ['summary', 'technicalExcerpt', 'deliveryCycle'] as const) {
    if (kept.has(field)) content[field] = current.content[field]
  }
  if (kept.has('technicalExcerpt')) content.technicalSource = current.content.technicalSource
  const review = retainEdits(current, before, next)
  for (const field of ['number', 'title', 'partyA', 'partyB'] as const) {
    if (kept.has(field)) review[field] = current[field]
  }
  if (kept.has('ourSide')) review.ourSide = current.ourSide
  const lifecycle = retainEdits(current.lifecycle, before.lifecycle, next.lifecycle)
  if (editedDate) lifecycle.signedOn = current.lifecycle.signedOn
  if (kept.has('fulfillment')) {
    lifecycle.status = current.lifecycle.status
    lifecycle.effectiveOn = current.lifecycle.effectiveOn
    lifecycle.note = current.lifecycle.note
  }
  return {
    ...review,
    lifecycle,
    content,
    signedSource: editedDate ? current.signedSource : next.signedSource,
    fulfillment: next.fulfillment,
    evidence: [...current.evidence.filter(item => kept.has(item.field)), ...next.evidence.filter(item =>
      !kept.has(item.field) && (
      item.field === 'number' ? current.number === before.number
        : item.field === 'title' ? current.title === before.title
        : item.field === 'signedOn' ? current.lifecycle.signedOn === before.lifecycle.signedOn
        : item.field === 'amount' ? current.content.amount === before.content.amount && current.content.currency === before.content.currency
        : item.field === 'deliveryCycle' ? current.content.deliveryCycle === before.content.deliveryCycle
        : item.field === '主要事项' ? current.content.summary === before.content.summary
        : true))],
  }
}

function mergeRetryClauses(current: IntakeClause[], before: IntakeClause[], incoming: IntakeClause[], corrected: string[]) {
  const key = (row: IntakeClause) => [row.source, row.due, row.text.replace(/\s+/g, '')].join('\n')
  const previous = new Map(before.map(row => [key(row), row]))
  const replaced = new Set(incoming.map(row => row.source).filter(source => source && corrected.includes(source)))
  const rows = new Map(current.filter(row => {
    const original = previous.get(key(row))
    return !replaced.has(row.source) || !original || row.actualOn !== original.actualOn || row.actualSource !== original.actualSource || !!row.extensionMonths
  }).map(row => [key(row), row]))
  for (const row of incoming) {
    const id = key(row)
    if (!rows.has(id) && (!previous.has(id) || replaced.has(row.source))) rows.set(id, row)
  }
  return [...rows.values()]
}

export function mergeRetriedContract(current: ContractReview, before: ContractReview, preview: ContractPreview,
    correctedSources: string[] = []): ContractReview {
  const next = reviewFromPreview(preview)
  const fill = (value: string | null, previous: string | null, incoming: string | null) =>
    value === previous && !value?.trim() ? incoming ?? value : value
  const append = (value: string | null, previous: string | null, incoming: string | null, limit: number) => {
    if (value !== previous || !incoming || value?.includes(incoming)) return value
    const combined = [value, incoming].filter(Boolean).join('\n')
    return combined.length <= limit ? combined : value
  }
  const content = current.content
  const baseline = before.content
  const candidate = next.content
  const corrected = (source: string | null | undefined) => !!source && correctedSources.includes(source)
  const useAmount = content.amount === baseline.amount && content.currency === baseline.currency
    && content.amountSource === baseline.amountSource && !!candidate.amount
    && (!content.amount || corrected(content.amountSource) && content.amountSource === candidate.amountSource)
  const signedOn = current.lifecycle.signedOn === before.lifecycle.signedOn && corrected(current.signedSource)
    && current.signedSource === next.signedSource && next.lifecycle.signedOn
    ? next.lifecycle.signedOn : fill(current.lifecycle.signedOn, before.lifecycle.signedOn, next.lifecycle.signedOn)
  const nextEvidence = next.evidence.filter(item =>
    item.field === 'number' ? !current.number
      : item.field === 'title' ? !current.title
      : item.field === 'signedOn' ? signedOn !== current.lifecycle.signedOn
      : item.field === 'amount' ? useAmount
      : !current.evidence.some(existing => existing.field === item.field && existing.source === item.source && existing.quote === item.quote))
  let fulfillment = current.fulfillment
  if (fulfillment && next.fulfillment && fulfillment.status !== next.fulfillment.status) fulfillment = null
  else if (!fulfillment) fulfillment = next.fulfillment
  return {
    ...current,
    number: fill(current.number, before.number, next.number) ?? '',
    title: fill(current.title, before.title, next.title) ?? '',
    lifecycle: { ...current.lifecycle, signedOn },
    signedSource: signedOn !== current.lifecycle.signedOn ? next.signedSource : current.signedSource,
    fulfillment,
    evidence: [...current.evidence.filter(item =>
      item.field === 'deliveryCycle' || !nextEvidence.some(updated => updated.field === item.field)), ...nextEvidence],
    content: {
      ...content,
      summary: fill(content.summary, baseline.summary, candidate.summary),
      technicalExcerpt: append(content.technicalExcerpt, baseline.technicalExcerpt, candidate.technicalExcerpt, 12000),
      technicalSource: append(content.technicalSource, baseline.technicalSource, candidate.technicalSource, 240),
      deliveryCycle: append(content.deliveryCycle, baseline.deliveryCycle, candidate.deliveryCycle, 4000),
      payments: mergeRetryClauses(content.payments, baseline.payments, candidate.payments, correctedSources),
      milestones: mergeRetryClauses(content.milestones, baseline.milestones, candidate.milestones, correctedSources),
      ...(useAmount && { amount: candidate.amount, currency: candidate.currency, amountSource: candidate.amountSource }),
    },
  }
}

export function fulfillmentTag(status: FulfillmentStatus | null) {
  if (status === 'COMPLETED') return 'success'
  if (status === 'IN_PROGRESS') return 'primary'
  if (status === 'TERMINATED') return 'warning'
  return 'info'
}

export function emptyContractReview() {
  return reviewFromPreview({ candidate: null, notices: [], content: {
    summary: null, technicalExcerpt: null, technicalSource: null, milestones: [], amount: null, currency: null,
    amountSource: null, payments: [], deliveryCycle: null,
  } })
}

export interface ContractWorkingFields {
  review: ContractReview
  suggested: ContractReview
  customer: ContractCustomerLink | null
  customerConfirmed: boolean
  retryId: string | null
  result: Pick<AgentContractPreview, 'engine' | 'modelName' | 'progress' | 'referenceOn' | 'directBatches'> | null
  notices: string[]
}

export function hasContractLedgerActions(account: Viewer) {
  return ['contracts.manage', 'contracts.original.read', 'contracts.finance.read', 'contracts.technical.read']
    .some(action => account.permissions.includes(action))
}

export function checkContractFile(file: File) {
  if (!/\.(pdf|docx|txt)$/i.test(file.name)) throw new Error('请选择 PDF、DOCX 或 TXT 合同文件')
  if (!file.size) throw new Error('合同文件为空，请重新选择')
  if (file.name.trim().length > 180) throw new Error('合同文件名称最多 180 个字符')
}

async function withAttachment<T>(file: File, operation: (id: string) => Promise<T>) {
  checkContractFile(file)
  const id = crypto.randomUUID()
  await intakeApi.openAttachment(id)
  try {
    for (let offset = 0; offset < file.size; offset += ATTACHMENT_CHUNK_BYTES) {
      const chunk = await file.slice(offset, offset + ATTACHMENT_CHUNK_BYTES).arrayBuffer()
      await intakeApi.appendAttachment(id, chunk)
    }
    return await operation(id)
  } finally {
    // The command normally owns and closes the file. Release it here if transfer ended early.
    await intakeApi.closeAttachment(id).catch(() => {})
  }
}

export function previewContractFile(customerId: string, file: File) {
  return withSession(() => withAttachment(file, id => intakeApi.preview({ customerId, filename: file.name }, id)))
}

export const uploadWorkingContract = (file: File) =>
  withSession(() => withAttachment(file, id => intakeApi.uploadDraft<ContractWorkingFields>(file.name, id)))
export const createWorkingContract = () => withSession(() => intakeApi.createWorkingDraft<ContractWorkingFields>())
export const attachWorkingContractOriginal = (draft: WorkingDraft<ContractWorkingFields>, file: File) =>
  withSession(() => withAttachment(file, id => intakeApi.attachWorkingOriginal(draft, file.name, id)))
export const listWorkingContracts = (offset = 0, includeRegistered = true) => withSession(() => intakeApi.listWorkingDrafts(offset, includeRegistered))
export const loadWorkingContract = (id: string) => withSession(() => intakeApi.getWorkingDraft<ContractWorkingFields>(id))
export const openContractOriginal = (id: string, filename: string, revision?: number, page?: number) =>
  withSession(() => intakeApi.openOriginal(id, filename, revision, page))
export const saveWorkingContract = (draft: WorkingDraft<ContractWorkingFields>, fields: ContractWorkingFields) =>
  withSession(() => intakeApi.saveWorkingDraft(draft.id, draft.version, fields))
export const readWorkingContract = (id: string, instruction: string, onProgress: (value: ContractExtractionProgress) => void) =>
  withSession(() => intakeApi.readWorkingDraft(id, instruction, onProgress))
export const enrichWorkingContract = (draftId: string, retryId: string, pages: number[], onProgress: (value: ContractExtractionProgress) => void) =>
  withSession(() => intakeApi.enrichWorkingDraft(draftId, retryId, pages, onProgress))
export const loadContractHarnessHistory = (draftId: string) => withSession(() => intakeApi.harnessHistory(draftId))
export const askContractHarness = (...args:Parameters<typeof intakeApi.askHarness>) => withSession(() => intakeApi.askHarness(...args))
export function registerWorkingContract(draft: WorkingDraft<ContractWorkingFields>, review: ContractReview, customerId: string) {
  const lifecycle = isClosingContract(review.lifecycle.status) && !review.lifecycle.note?.trim()
    ? { signedOn: review.lifecycle.signedOn, status: 'UNRECORDED' as const, effectiveOn: null, note: null }
    : { ...review.lifecycle, status: review.lifecycle.status || 'UNRECORDED' as const }
  return withSession(() => intakeApi.registerWorkingDraft(draft.id, {
    version: draft.version, number: review.number, noNumber: review.noNumber, title: review.title, customerId,
    partyA: review.partyA, partyB: review.partyB, ourSide: review.ourSide,
    lifecycle,
    content: { ...review.content, milestones: review.content.milestones.filter(row => row.text.trim()),
      payments: review.content.payments.filter(row => row.text.trim()) },
  }))
}

export function extractContractFile(customerId: string | undefined, file: File, instruction: string,
    onProgress: (value: ContractExtractionProgress) => void) {
  return withSession(() => withAttachment(file,
    id => intakeApi.agentPreview({ customerId, filename: file.name }, instruction, id, onProgress)))
}

export const retryContractPages = (id: string, pages: number[], instruction: string, onProgress: (value: ContractExtractionProgress) => void) =>
  withSession(() => intakeApi.retryPages(id, pages, instruction, onProgress))
export const refineContract = (id: string, instruction: string, onProgress: (value: ContractExtractionProgress) => void) =>
  withSession(() => intakeApi.refine(id, instruction, onProgress))
export const associateContractCustomer = (id: string, customerId: string) =>
  withSession(() => intakeApi.associate(id, customerId))
export const refreshContractSchedule = (review: ContractReview) => withSession(() => intakeApi.schedule({
  signedOn: review.lifecycle.signedOn,
  milestones: review.content.milestones.filter(row => row.text.trim()),
  payments: review.content.payments.filter(row => row.text.trim()),
}))
export const discardContractExtraction = (id: string) => intakeApi.discardExtraction(id)

export function recordContract(record: IntakeRecord, content: IntakeContent | null, lifecycle: InitialFulfillment,
    file: File | undefined, confirmed: boolean) {
  const input = {
    ...record, filename: file?.name ?? null, confirmed, lifecycle,
    content: content && {
      ...content,
      milestones: content.milestones.filter(clause => clause.text.trim()),
      payments: content.payments.filter(clause => clause.text.trim()),
    },
  }
  return withSession(() => file ? withAttachment(file, id => intakeApi.record(input, id)) : intakeApi.record(input, null))
}

export const loadIntakeContext = () => withSession(intakeApi.context)
export const searchIntakeCustomers = (query: string, offset: number) => withSession(() => intakeApi.customers(query, offset))
export const listIntakeContracts = (offset: number, status: FulfillmentStatus | null) => withSession(() => intakeApi.list(offset, status))
export const deleteIntakeContract = (id: string) => withSession(() => intakeApi.remove(id))
export const loadIntakeDraft = (id: string) => withSession(() => intakeApi.draft(id))
export const loadContractFulfillment = (id: string) => withSession(() => intakeApi.fulfillment(id))
export const updateContractFulfillment = (id: string, input: FulfillmentUpdate) =>
  withSession(() => intakeApi.updateFulfillment(id, input))
