import { Channel } from '@tauri-apps/api/core'
import { command } from './workstation'
import {replyCommand,type ReplyEvent} from './reply-stream'
import type { PendingQuestion } from './pending-input'
import type { ResourceRef } from './resources'

export interface IntakeClause {
  text: string
  due: string | null
  source: string | null
  plannedOn?: string | null
  actualOn?: string | null
  actualSource?: string | null
  extensionMonths?: number | null
  expectedOn?: string | null
}

export interface IntakeContent {
  summary: string | null
  technicalExcerpt: string | null
  technicalSource: string | null
  milestones: IntakeClause[]
  amount: string | null
  currency: string | null
  amountSource: string | null
  payments: IntakeClause[]
  deliveryCycle: string | null
}

export interface ContractPreview {
  content: IntakeContent
  notices: string[]
  candidate: { number: string | null; title: string | null; signedOn: string | null; signedSource?: string | null } | null
  fulfillment?: FulfillmentSuggestion | null
  evidence?: ContractFieldEvidence[]
}

export interface ContractFieldEvidence { field: string; source: string; quote: string }

export interface FulfillmentSuggestion {
  status: RecordedFulfillmentStatus
  effectiveOn: string | null
  source: string
  quote: string
}

export interface AgentContractPreview {
  preview: ContractPreview
  engine: 'global-model' | 'workstation-text' | 'workstation-local' | 'desktop-harness' | 'desktop-harness-direct' | 'awaiting-customer'
  modelName: string | null
  retryId: string | null
  progress: ContractExtractionProgress
  referenceOn?: string | null
  directBatches?: { index: number; providerModel: string | null; responseId: string | null }[]
  parties: { names: string[]; customer: ContractCustomerLink | null; confirmed: boolean; partyBNames?: string[]; counterpartySide?: 'A' | 'B' | null } | null
}

export interface ContractCustomerLink { id: string; name: string; organizationId: string }

export interface ContractSchedule {
  signedOn: string | null
  milestones: IntakeClause[]
  payments: IntakeClause[]
}

export interface ContractExtractionProgress {
  phase: 'reading' | 'ocr' | 'vision' | 'agent' | 'complete'
  totalPages: number
  recognizedPages: number
  batch: number
  totalBatches: number
  batchPages: number[]
  failedPages: number[]
  blankPages?: number[]
  reviewPages?: number[]
  reviewedPages?: number[]
}

export interface IntakeCustomer {
  id: string
  customerNumber?: string | null
  name: string
  organizationId: string
  enabled: boolean
  aliases: string[]
}

export interface IntakeRecord {
  id: string
  number: string
  title: string
  customerId: string
}

export interface WorkingDraftInfo { id: string; filename: string; title: string | null; registered?: boolean }
export interface WorkingDraft<T> {
  id: string
  filename: string
  version: number
  fields: T | null
  registered: IntakeRecord | null
  referenceOn?: string | null
  hasOriginal?: boolean
}
export interface WorkingDraftRegistration {
  version: number
  number: string
  noNumber: boolean
  title: string
  customerId: string
  partyA: string
  partyB: string
  ourSide: string | null
  content: IntakeContent
  lifecycle: InitialFulfillment
}

export interface IntakeContractItem extends IntakeRecord {
  status: string
  canEdit: boolean
  revision: number
  canOpenOriginal: boolean
  signedOn: string | null
  fulfillmentStatus: FulfillmentStatus | null
  canMaintainFulfillment: boolean
  canDelete: boolean
  canViewDraft: boolean
  canFinance: boolean
}

interface IntakeContext {
  managedOrganizations: string[]
  materialOrganizations: string[] | null
  registrationUnavailableReason: string | null
}

export type FulfillmentStatus = 'UNRECORDED' | 'PENDING' | 'IN_PROGRESS' | 'COMPLETED' | 'TERMINATED'
export type RecordedFulfillmentStatus = Exclude<FulfillmentStatus, 'UNRECORDED'>

export interface InitialFulfillment {
  signedOn: string | null
  status: FulfillmentStatus
  effectiveOn: string | null
  note: string | null
}

export interface FulfillmentUpdate extends Omit<InitialFulfillment, 'signedOn'> {
  version: number
  status: RecordedFulfillmentStatus
}

export interface FulfillmentView {
  state: {
    version: number
    status: FulfillmentStatus
    effectiveOn: string | null
    signedOn: string | null
    history: {
      from: FulfillmentStatus | null
      status: FulfillmentStatus
      effectiveOn: string | null
      note: string | null
      recordedBy: string
      recordedAt: string
    }[]
  }
  nextStatuses: RecordedFulfillmentStatus[]
}

interface IntakeSource {
  customerId?: string
  filename: string
}

export interface IntakeDraft extends Omit<IntakeContent, 'summary' | 'milestones' | 'payments' | 'deliveryCycle'> {
  contract: IntakeContractItem
  filename: string | null
  intake: (Pick<IntakeContent, 'summary' | 'milestones' | 'payments' | 'deliveryCycle'> & {
    partyA?: string | null; partyB?: string | null; ourSide?: string | null
  }) | null
}

export type ContractReviewSection = 'identity' | 'customer' | 'technical' | 'payments' | 'milestones' | 'fulfillment'
export type ContractDraftField = 'number' | 'title' | 'partyA' | 'partyB' | 'signedOn' | 'amount' | 'currency'
  | 'summary' | 'technicalExcerpt' | 'deliveryCycle'
type ContractValueChange = { before: string | null; after: string }
export type ContractDraftChange = ContractValueChange & (
  { field: ContractDraftField; group?: undefined } |
  { group: 'payments' | 'milestones'; row: number; label: string; field: 'text' | 'due';
    originalDue: string | null; originalSource: string | null }
)

export interface ContractHarnessTurn {
  pendingQuestion?: PendingQuestion | null
  id: number
  question: string
  answer: string
  section: ContractReviewSection | null
  changes: ContractDraftChange[]
  rejected: boolean
  references?:ResourceRef[]
}

export const intakeApi = {
  context: () => command<IntakeContext>('read_contract_intake_context'),
  customers: (query: string, offset: number) =>
    command<{ items: IntakeCustomer[]; hasMore: boolean }>('search_contract_customers', { query, offset }),
  openAttachment: (id: string) => command<void>('open_contract_attachment', { id }),
  appendAttachment: (id: string, bytes: ArrayBuffer) =>
    command<void>('append_contract_attachment', bytes, { headers: { 'x-contract-attachment': id } }),
  closeAttachment: (id: string) => command<void>('close_contract_attachment', { id }),
  preview: (source: IntakeSource, attachmentId: string) =>
    command<ContractPreview>('preview_contract_intake', { source, attachmentId }),
  agentPreview: (source: IntakeSource, instruction: string, attachmentId: string, onProgress: (value: ContractExtractionProgress) => void) =>
    command<AgentContractPreview>('extract_contract_with_agent', { source, instruction, attachmentId, progress: new Channel(onProgress) }),
  retryPages: (retryId: string, pages: number[], instruction: string, onProgress: (value: ContractExtractionProgress) => void) =>
    command<AgentContractPreview>('retry_contract_pages', { retryId, pages, instruction, progress: new Channel(onProgress) }),
  refine: (retryId: string, instruction: string, onProgress: (value: ContractExtractionProgress) => void) =>
    command<AgentContractPreview>('refine_contract_with_agent', { retryId, instruction, progress: new Channel(onProgress) }),
  associate: (retryId: string, customerId: string) =>
    command<ContractCustomerLink>('associate_contract_customer', { retryId, customerId }),
  schedule: (input: ContractSchedule) => command<ContractSchedule>('calculate_contract_schedule', { input }),
  discardExtraction: (retryId: string) => command<void>('discard_contract_extraction', { retryId }),
  uploadDraft: <T>(filename: string, attachmentId: string) =>
    command<WorkingDraft<T>>('upload_contract_working_draft', { filename, attachmentId }),
  createWorkingDraft: <T>() => command<WorkingDraft<T>>('create_contract_working_draft'),
  attachWorkingOriginal: <T>(draft: WorkingDraft<T>, filename: string, attachmentId: string) =>
    command<WorkingDraft<T>>('attach_contract_working_original', { id: draft.id, version: draft.version, filename, attachmentId }),
  listWorkingDrafts: (offset: number, includeRegistered = true) => command<WorkingDraftInfo[]>('list_contract_working_drafts', { offset, includeRegistered }),
  getWorkingDraft: <T>(id: string) => command<WorkingDraft<T>>('get_contract_working_draft', { id }),
  openOriginal: (id: string, filename: string, revision?: number, page?: number) =>
    command<void>('open_contract_original', { id, filename, revision: revision ?? null, page: page ?? null }),
  ocrPage: (retryId: string, page: number, draftId: string) => command<ContractOcrPage | null>('read_contract_ocr_page', { retryId, page, draftId }),
  preparePdf: (draftId: string) => command<number>('prepare_contract_pdf', { draftId }),
  readPdfRange: (draftId: string, begin: number, end: number) =>
    command<ArrayBuffer>('read_contract_pdf_range', { draftId, begin, end }),
  saveWorkingDraft: <T>(id: string, version: number, fields: T) =>
    command<WorkingDraft<T>>('save_contract_working_draft', { id, input: { version, fields } }),
  readWorkingDraft: (id: string, instruction: string, onProgress: (value: ContractExtractionProgress) => void) =>
    command<AgentContractPreview>('read_contract_working_draft', { id, instruction, progress: new Channel(onProgress) }),
  enrichWorkingDraft: (draftId: string, retryId: string, pages: number[], onProgress: (value: ContractExtractionProgress) => void) =>
    command<AgentContractPreview | null>('enrich_contract_with_harness', { draftId, retryId, pages, progress: new Channel(onProgress) }),
  harnessHistory: (draftId: string) => command<ContractHarnessTurn[]>('read_contract_harness_history', { draftId }),
  askHarness: (draftId: string, question: string, references:ResourceRef[]=[],progress?:(event:ReplyEvent)=>void,expectedQuestionId?:string) => replyCommand<ContractHarnessTurn>('ask_contract_harness', { draftId, question,references,expectedQuestionId },progress),
  registerWorkingDraft: (id: string, input: WorkingDraftRegistration) =>
    command<IntakeRecord>('register_contract_working_draft', { id, input }),
  record: (input: IntakeRecord & {
    filename: string | null; content: IntakeContent | null; confirmed: boolean; lifecycle: InitialFulfillment
  }, attachmentId: string | null) =>
    command<IntakeRecord>('record_contract_intake', { input, attachmentId }),
  list: (offset: number, fulfillmentStatus: FulfillmentStatus | null) =>
    command<IntakeContractItem[]>('list_intake_contracts', { offset, fulfillmentStatus }),
  remove: (id: string) => command<void>('delete_intake_contract', { id }),
  draft: (id: string) => command<IntakeDraft>('read_intake_contract', { id }),
  fulfillment: (id: string) => command<FulfillmentView>('read_contract_fulfillment', { id }),
  updateFulfillment: (id: string, input: FulfillmentUpdate) =>
    command<FulfillmentView>('save_contract_fulfillment', { id, input }),
}

/** Coordinates are normalized against the rendered PDF crop box, with page rotation already applied. */
export interface ContractOcrPage {
  page: number; width: number; height: number
  regions: { text: string; confidence: number; polygons: number[][][] }[]
}
