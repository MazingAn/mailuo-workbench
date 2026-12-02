import { command } from './workstation'
import type { AssignedGovernanceTask } from './project-governance'

export type Filing = 'INBOX' | 'ARCHIVED' | 'DELETED'
export type TaskStatus = 'IN_PROGRESS' | 'COMPLETED' | 'EXPIRED'
export type TaskOperation = 'complete'|'expire'|'archive'|'delete'|'restore'|'reopen'
export interface WorkTask {
  id:string
  title:string
  ownerId:string
  creatorId:string
  status:TaskStatus
  filing?:Filing
  sopId?:string|null
  projectId?:string|null
  createdAt:string
  updatedAt:string
  dueAt:string|null
  completedAt:string|null
  canReopen?:boolean
  version:number
  governance?: AssignedGovernanceTask
}
export interface ContractTaskSummary {taskId:string;contractTitle:string;nodeLabel:string;plannedOn:string|null}
export interface InterviewTaskSource {taskId:string;customerId:string;interviewId:string;customerName:string;subject:string}
export const workTaskApi={
  mine:()=>command<{active:WorkTask[];history:WorkTask[];governanceTasks?:AssignedGovernanceTask[]}>('read_my_work_tasks'),
  detail:(id:string)=>command<WorkTask>('read_work_task',{id}),
  change:(operation:TaskOperation,id:string,version:number)=>command<WorkTask>('change_work_task',{operation,id,version}),
  interviews:(taskIds:string[])=>command<InterviewTaskSource[]>('read_interview_task_sources',{taskIds}),
  contractSummaries:(taskIds:string[])=>command<ContractTaskSummary[]>('read_contract_task_summaries',{taskIds}),
}
