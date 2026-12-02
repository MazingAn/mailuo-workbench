import { command } from './workstation'

export type OfficeKind = 'REIMBURSEMENT' | 'LEAVE' | 'COMP_TIME'
export interface OfficeDetails {
  kind: OfficeKind
  reason: string
  amount?: string
  voucher?: string
  startAt?: string
  endAt?: string
  leaveType?: string
  overtimeBasis?: string
}
export interface OfficeReceipt { filename: string; content: string }
export const officeRequestApi = {
  draft: (source: string) => command<Partial<OfficeDetails> & { kind: OfficeKind }>('draft_office_request', { source }),
  submit: (requestKey: string, details: OfficeDetails, receipt?: OfficeReceipt) =>
    command<{ id: string }>('submit_office_request', { input: { requestKey, details, receipt } }),
  receipt: (approvalId: string) => command<OfficeReceipt>('read_office_receipt', { approvalId }),
}
