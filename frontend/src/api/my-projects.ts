import type { ExecutionState, ProjectStatus } from './projects'
import { command } from './workstation'
import type { AssignedGovernanceTask } from './project-governance'

export type MyProjectRole = 'PROJECT_OWNER' | 'STAGE_OWNER' | 'TASK_OWNER'
export type TeamTaskState = 'IN_PROGRESS' | 'IN_REVIEW' | 'RETURNED' | 'PASSED'
export interface TeamTask { title: string; ownerName: string; state: TeamTaskState; mine: boolean }
export interface MyProjectItem {
  id: string
  name: string
  status: ProjectStatus
  roles: MyProjectRole[]
  stagePercent: number | null
  currentStage: string | null
  myStages: {title: string; state: ExecutionState}[]
  teamTasks: TeamTask[]
  governanceTasks?: AssignedGovernanceTask[]
}
export interface MyProjectPage { items: MyProjectItem[]; nextAfter: string | null }

export function readMyProjects(after: string | null) {
  return command<MyProjectPage>('project_request', { request: { operation: 'mine', after } })
}
