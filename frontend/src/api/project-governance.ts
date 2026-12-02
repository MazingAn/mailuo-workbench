import { command } from './workstation'

export type GovernanceKind = 'RISK' | 'ISSUE' | 'CHANGE' | 'DELIVERABLE' | 'REVIEW' | 'COMMUNICATION' | 'TASK'
export interface GovernanceFields {
  kind: GovernanceKind
  title: string
  description: string | null
  status: string
  ownerId: string
  dueOn: string | null
  stageId: string | null
  materialIds: string[]
  materialRequired: boolean
}
export interface GovernanceEvent {
  version: number
  status: string
  actorId: string
  at: string
  note: string | null
  title: string
  stageId: string | null
  materialIds: string[]
}
export interface GovernanceItem extends GovernanceFields {
  canHandle: boolean
  id: string
  projectId: string
  version: number
  history: GovernanceEvent[]
}
export interface GovernanceChange extends GovernanceFields {
  version: number
  requestId: string
  note: string | null
}
export interface GovernanceMember { id: string; name: string; roles: string[] }
export interface AssignedGovernanceTask {
  itemId: string; projectId: string; projectName: string; title: string; ownerId: string
  status: 'TODO' | 'IN_PROGRESS' | 'BLOCKED' | 'DONE'; dueOn: string | null; version: number
  createdBy: string; createdAt: string; updatedAt: string; projectArchived: boolean
}
export interface GovernanceView { items: GovernanceItem[]; members: GovernanceMember[]; canManage: boolean }

export const governanceApi = {
  read: (id: string) => command<GovernanceView>('project_request', {request: {operation: 'governance', id}}),
  save: (id: string, itemId: string, input: GovernanceChange) =>
    command<GovernanceItem>('project_request', {request: {operation: 'save-governance-item', id, itemId, input}}),
}
