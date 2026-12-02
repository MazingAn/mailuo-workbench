import { command } from './workstation'

export type ApprovalLane = 'mine' | 'inbox'
export type ApprovalDecision = 'APPROVE' | 'RETURN'
export type ApprovalStatus = 'PENDING' | 'APPROVED' | 'RETURNED'

export interface Approval {
  id: string
  sopId: string
  sopVersion: number
  submittedBy: string
  createdAt: string
  status: ApprovalStatus
  decidedBy: string | null
  decidedAt: string | null
  reason: string | null
  item: {
    title: string
    goal: string
    annotation: string
    attachments: { domain: string; id: string; version: number }[]
    nextAgent: string
    prompt: string
  }
}

export const approvalApi = {
  list: (lane: ApprovalLane, offset: number, limit: number) =>
    command<Approval[]>('list_approvals', { lane, offset, limit }),
  detail: (id: string) => command<Approval>('read_approval', { id }),
  decide: (id: string, decision: ApprovalDecision, reason: string) =>
    command<Approval>('decide_approval', { id, choice: { decision, reason: reason.trim() || null } }),
}
