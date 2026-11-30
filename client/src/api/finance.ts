import { command } from './workstation'

export type FinanceDirection = 'RECEIPT' | 'PAYMENT' | 'CUSTOMER_REFUND' | 'SUPPLIER_REFUND'
export interface FinanceOrganization { id: string; name: string }
export interface FlowInput {
  organizationId: string
  direction: FinanceDirection
  bookedOn: string
  reference: string
  counterparty: string
  currency: string
  amount: string
  notes: string | null
}
export interface Flow extends FlowInput {
  id: string
  allocatedAmount: string
  remainingAmount: string
  createdBy: string
  createdAt: string
}
export interface InvoiceBalance {
  id: string
  invoiceNumber: string
  direction: 'SALES' | 'PURCHASE'
  credit: boolean
  issuedOn: string
  counterparty: string
  currency: string
  grossAmount: string
  allocatedAmount: string
  remainingAmount: string
}
export interface Allocation {
  kind?: 'ALLOCATION' | 'REVERSAL'
  originalAllocationId?: string | null
  reason?: string | null
  id: string
  invoiceId: string
  invoiceNumber: string
  flowId: string
  reference: string
  amount: string
  createdBy: string
  createdAt: string
}
export interface FlowView { flow: Flow; allocations: Allocation[] }
export interface BalanceView { invoice: InvoiceBalance; allocations: Allocation[] }
export interface BankImportRow extends Omit<FlowInput, 'organizationId' | 'direction'> { rowNumber: number; direction: string }
export interface BankImportBatch {
  batchId: string
  organizationId: string
  sourceName: string
  state: 'PREVIEW' | 'BLOCKED' | 'PROCESSING' | 'PARTIAL' | 'COMPLETED'
  canConfirm: boolean
  rows: { rowNumber: number; input: BankImportRow; status: 'NEW' | 'DUPLICATE' | 'INVALID' | 'CONFLICT' | 'IMPORTED'
    message: string; flowId: string | null; duplicateOfRow: number | null }[]
}
interface Page<T> { items: T[]; nextOffset: number; hasMore: boolean }
const request = <T>(operation: string, args: Record<string, unknown> = {}) =>
  command<T>('invoice_request', {request: {operation, ...args}})

export const financeApi = {
  context: () => request<{organizations: FinanceOrganization[]}>('finance-context'),
  flows: (organizationId: string, offset: number) => request<Page<Flow>>('finance-flows', {organizationId, offset}),
  invoices: (organizationId: string, offset: number, query: string, flowId?: string) =>
    request<Page<InvoiceBalance>>('finance-invoices', {organizationId, offset, query, flowId}),
  flow: (id: string) => request<FlowView>('finance-flow', {id}),
  balance: (id: string) => request<BalanceView>('finance-invoice', {id}),
  register: (id: string, input: FlowInput) => request<FlowView>('finance-register', {id, input}),
  allocate: (id: string, requestId: string, invoiceId: string, amount: string) =>
    request<FlowView>('finance-allocate', {id, requestId, input: {invoiceId, amount}}),
  reverse: (id: string, allocationId: string, requestId: string, reason: string) =>
    request<FlowView>('finance-reverse', {id, allocationId, requestId, input: {reason}}),
  previewImport: (id: string, organizationId: string, sourceName: string, rows: BankImportRow[]) =>
    request<BankImportBatch>('finance-import-preview', {id, input:{organizationId, sourceName, rows}}),
  confirmImport: (id: string) => request<BankImportBatch>('finance-import-confirm', {id}),
  getImport: (id: string) => request<BankImportBatch>('finance-import-get', {id}),
}
