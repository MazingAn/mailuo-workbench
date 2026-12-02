import { governanceApi, type GovernanceKind, type GovernanceChange } from '../api/project-governance'
import type { Viewer } from '../api/contracts'
import { withSession } from './session'

export function projectViewerAccessKey(viewer: Viewer | null) {
  return viewer && JSON.stringify([viewer.employeeId, [...viewer.permissions].sort(), [...viewer.globalPermissions].sort()])
}

export const governanceActions = {
  read: (projectId: string) => withSession(() => governanceApi.read(projectId)),
  save: (projectId: string, itemId: string, input: GovernanceChange) => withSession(() => governanceApi.save(projectId, itemId, input)),
}

export const governanceKinds: Record<GovernanceKind, string> = {
  RISK: '风险', ISSUE: '问题', CHANGE: '变更申请', DELIVERABLE: '交付物', REVIEW: '评审与验收',
  COMMUNICATION: '沟通记录', TASK: '工作任务',
}
export const governanceSections: Record<string, {title: string; kinds: GovernanceKind[]}> = {
  risks: {title: '风险与问题', kinds: ['RISK', 'ISSUE']},
  changes: {title: '变更管理', kinds: ['CHANGE']},
  deliverables: {title: '交付物', kinds: ['DELIVERABLE']},
  reviews: {title: '评审与验收', kinds: ['REVIEW']},
  communications: {title: '沟通记录', kinds: ['COMMUNICATION']},
  tasks: {title: '工作任务', kinds: ['TASK']},
}
const riskFlow = { OPEN: ['IN_PROGRESS'], IN_PROGRESS: ['RESOLVED'], RESOLVED: ['CLOSED'] }
const flows: Record<GovernanceKind, Record<string, string[]>> = {
  RISK: riskFlow, ISSUE: riskFlow,
  CHANGE: { PROPOSED: ['IN_REVIEW'], IN_REVIEW: ['APPROVED', 'REJECTED'], APPROVED: ['IMPLEMENTED'] },
  DELIVERABLE: { DRAFT: ['SUBMITTED'], SUBMITTED: ['ACCEPTED', 'RETURNED'], RETURNED: ['DRAFT'] },
  REVIEW: { PENDING: ['IN_REVIEW'], IN_REVIEW: ['PASSED', 'RETURNED'], RETURNED: ['IN_REVIEW'] },
  COMMUNICATION: { PLANNED: ['RECORDED'], RECORDED: ['CLOSED'] },
  TASK: { TODO: ['IN_PROGRESS'], IN_PROGRESS: ['DONE', 'BLOCKED'], BLOCKED: ['IN_PROGRESS'] },
}
export const initialStatus: Record<GovernanceKind, string> = {
  RISK: 'OPEN', ISSUE: 'OPEN', CHANGE: 'PROPOSED', DELIVERABLE: 'DRAFT', REVIEW: 'PENDING', COMMUNICATION: 'PLANNED', TASK: 'TODO',
}
export const nextStatuses = (kind: GovernanceKind, status: string) => flows[kind][status] ?? []
const statusNames: Record<string, string> = {
  OPEN: '待处理', IN_PROGRESS: '处理中', RESOLVED: '已解决', CLOSED: '已关闭',
  PROPOSED: '已提出', IN_REVIEW: '评审中', APPROVED: '已批准', REJECTED: '未批准', IMPLEMENTED: '已实施',
  DRAFT: '草稿', SUBMITTED: '已提交', ACCEPTED: '已验收', RETURNED: '已退回', PENDING: '待评审', PASSED: '已通过',
  PLANNED: '已计划', RECORDED: '已记录', TODO: '待开始', BLOCKED: '受阻', DONE: '已完成',
}
export const governanceStatus = (status: string) => statusNames[status] || status
export const governanceTaskLocation = (projectId: string, itemId: string) =>
  ({name:'project-detail', params:{id:projectId}, query:{step:'work', task:itemId}})
const roleNames: Record<string, string> = {
  PROJECT_OWNER: '项目负责人', STAGE_OWNER: '阶段负责人', TASK_OWNER: '任务负责人', ITEM_OWNER: '事项负责人',
}
export const governanceRole = (role: string) => roleNames[role] || role
