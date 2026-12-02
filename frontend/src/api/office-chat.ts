import { command } from './workstation'
import type { OfficeDetails, OfficeReceipt } from './office-requests'
import type { Approval } from './approvals'

export interface OfficeChatBinding { conversationId: string; turnId: string }
export interface OfficeChatReview { source: string; receipt: Approval | null }
export const officeChatApi = {
  review: (binding: OfficeChatBinding) => command<OfficeChatReview>('office_chat_action', { ...binding }),
  submit: (binding: OfficeChatBinding, details: OfficeDetails, receipt?: OfficeReceipt) =>
    command<Approval>('office_chat_action', { ...binding, confirmation: { confirmed: true, details, receipt } }),
}
