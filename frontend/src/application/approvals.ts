import { approvalApi, type ApprovalDecision, type ApprovalLane, type ApprovalStatus } from '../api/approvals'
import type { Viewer } from '../api/contracts'
import { withSession } from './session'

export const approvalStatuses: Record<ApprovalStatus, string> = {
  PENDING: '待审批', APPROVED: '已通过', RETURNED: '已退回',
}
export const canReviewApprovals = (account: Viewer) => account.permissions.includes('approvals.review')
export const approvalActions = {
  list: (lane: ApprovalLane, offset: number, limit: number) =>
    withSession(() => approvalApi.list(lane, offset, limit)),
  detail: (id: string) => withSession(() => approvalApi.detail(id)),
  decide: (id: string, decision: ApprovalDecision, reason: string) =>
    withSession(() => approvalApi.decide(id, decision, reason)),
}
