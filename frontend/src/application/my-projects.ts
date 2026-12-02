import { readMyProjects, type MyProjectRole, type TeamTaskState } from '../api/my-projects'
import { withSession } from './session'
import type { ExecutionState } from '../api/projects'

export function loadMyProjects(after: string | null = null) {
  return withSession(() => readMyProjects(after))
}
export const myProjectRoleLabels: Record<MyProjectRole, string> = {
  PROJECT_OWNER: '项目负责人', STAGE_OWNER: '阶段负责人', TASK_OWNER: '任务经办人',
}
export const teamTaskStateLabels: Record<TeamTaskState, string> = {
  IN_PROGRESS: '进行中', IN_REVIEW: '待核查', RETURNED: '已退回', PASSED: '已通过',
}
export const myStageStateLabels: Record<ExecutionState, string> = {
  TODO: '待开始', IN_PROGRESS: '进行中', BLOCKED: '受阻', DONE: '已完成', SKIPPED: '已跳过',
}
