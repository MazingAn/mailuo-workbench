import { command } from './workstation'
import {replyCommand,type ReplyEvent} from './reply-stream'
import type { PendingQuestion } from './pending-input'
import type { ResourceRef } from './resources'

export interface FollowUpNode {
  id: string
  version?: number
  kind: 'PAYMENT' | 'DELIVERY' | 'CLOSURE' | 'STATUS'
  state: 'UPCOMING' | 'DUE' | 'OVERDUE' | 'DATE_NEEDED' | 'RECORDED' | 'LATE' | 'EVIDENCE_NEEDED' | 'CLOSED' | 'STOPPED'
  label: string
  plannedOn: string | null
  actualOn: string | null
  source: string | null
  actualSource: string | null
  taskId: string | null
  assigneeStatus: 'UNASSIGNED' | null
  canEditActual: boolean
  dueRule: string | null
  agreedOn?: string | null
  expectedOn?: string | null
  prerequisiteNodeId?: string | null
  deadlineChange?: {
    originalOn: string | null
    recalculatedOn: string
    acceptanceOn: string
    acceptanceEvidence: string | null
    clauseSource: string | null
  } | null
}
export interface FollowUpPlan {
  contractId: string
  number: string
  title: string
  nodes: FollowUpNode[]
  canEditPlans: boolean
  referenceOn?: string | null
  contract?: {
    amount: string | null; currency: string | null; amountSource: string | null
    summary: string | null; technicalExcerpt: string | null; technicalSource: string | null
    deliveryCycle: string | null; signedOn: string | null; fulfillmentStatus: string
    partyA: string | null; partyB: string | null; ourSide: string | null; revision: number
  } | null
}

import type { WorkTask } from './work-tasks'
export type { WorkTask } from './work-tasks'
export interface FollowUpActualAction { type: 'record_actual'; nodeId: string; label: string; date: string | null; evidence: string }
export interface FollowUpMessage { cards?: unknown; pendingQuestion?: PendingQuestion | null; question: string; answer: string; recordedAt: string | null; references?:ResourceRef[]; actions?: FollowUpActualAction[] | null }

export const followUpApi = {
  read: (id: string) => command<FollowUpPlan>('read_contract_follow_up', { id }),
  byTask: (taskId: string) => command<FollowUpPlan>('read_follow_up_for_task', { taskId }),
  saveDate: (id: string, nodeId: string, planned: boolean, date: string, evidence: string,
    expectedVersion?: number, requestId?: string) =>
    command<FollowUpPlan>('save_follow_up_date', { id, nodeId, planned, date, evidence, expectedVersion, requestId }),
  myTasks: () => command<{ active: WorkTask[]; history: WorkTask[] }>('read_my_work_tasks'),
  ask: (id: string, question: string, references:ResourceRef[]=[],progress?:(event:ReplyEvent)=>void,expectedQuestionId?:string) =>
    replyCommand<{ cards?: unknown; pendingQuestion?: PendingQuestion | null; text: string; modelName: string;references?:ResourceRef[]; actions?: FollowUpActualAction[] | null }>('ask_contract_follow_up', { id, question,references,expectedQuestionId },progress),
  history: (id: string) => command<FollowUpMessage[]>('read_contract_follow_up_questions', { id }),
}
