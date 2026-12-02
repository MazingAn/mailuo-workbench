import type { Viewer } from '../api/contracts'
import { projectsApi, type ProjectSummary } from '../api/projects'
import { withSession } from './session'

export const projectStatusLabels = { DRAFT: '待启用', ACTIVE: '进行中', ARCHIVED: '已归档' }
export function projectFileIssue(file: File) {
  if (!file.size) return '这份文件是空的，请重新选择原件'
  if (file.size > 20 * 1024 * 1024) return '文件超过 20 MB，请选择较小的原件'
  return ''
}
export const canReadProjects = (account: Viewer) => account.permissions.includes('projects.read')
export const canManageProjects = (account: Viewer) => account.permissions.includes('projects.manage')
export const projectActions = {
  intakeScope: () => withSession(projectsApi.intakeScope),
  interpret: (...args: Parameters<typeof projectsApi.interpret>) => withSession(() => projectsApi.interpret(...args)),
  templates: () => withSession(projectsApi.templates),
  context: () => withSession(projectsApi.context),
  owners: (organizationId: string, query = '') => withSession(() => projectsApi.owners(organizationId, query)),
  get: (id: string) => withSession(() => projectsApi.get(id)),
  save: (...args: Parameters<typeof projectsApi.save>) => withSession(() => projectsApi.save(...args)),
  candidates: (...args: Parameters<typeof projectsApi.candidates>) => withSession(() => projectsApi.candidates(...args)),
  confirm: (...args: Parameters<typeof projectsApi.confirm>) => withSession(() => projectsApi.confirm(...args)),
  unlink: (...args: Parameters<typeof projectsApi.unlink>) => withSession(() => projectsApi.unlink(...args)),
  archiveTargets: (contractId: string) => withSession(() => projectsApi.archiveTargets(contractId)),
  contractProgress: (contractId: string) => withSession(() => projectsApi.contractProgress(contractId)),
  knowledge: (id: string, contractId?: string) => withSession(() => projectsApi.knowledge(id, contractId)),
  execution: (id: string) => withSession(() => projectsApi.execution(id)),
  confirmStageNote: (...args: Parameters<typeof projectsApi.confirmStageNote>) => withSession(() => projectsApi.confirmStageNote(...args)),
  stageNoteReceipt: (...args: Parameters<typeof projectsApi.stageNoteReceipt>) => withSession(() => projectsApi.stageNoteReceipt(...args)),
  stageTopic: (...args: Parameters<typeof projectsApi.stageTopic>) => withSession(() => projectsApi.stageTopic(...args)),
  askStageTopic: (...args: Parameters<typeof projectsApi.askStageTopic>) => withSession(() => projectsApi.askStageTopic(...args)),
  coachStage: (...args: Parameters<typeof projectsApi.coachStage>) => withSession(() => projectsApi.coachStage(...args)),
  saveExecution: (...args: Parameters<typeof projectsApi.saveExecution>) => withSession(() => projectsApi.saveExecution(...args)),
  materials: (id:string)=>withSession(()=>projectsApi.materials(id)),
  material: (id: string, documentId: string) => withSession(() => projectsApi.material(id, documentId)),
  review: (id:string)=>withSession(()=>projectsApi.review(id)),
  saveReview: (...args:Parameters<typeof projectsApi.saveReview>)=>withSession(()=>projectsApi.saveReview(...args)),
  downloadMaterial: (...args:Parameters<typeof projectsApi.downloadMaterial>)=>withSession(()=>projectsApi.downloadMaterial(...args)),
  uploadMaterial: (...args:Parameters<typeof projectsApi.uploadMaterial>)=>withSession(()=>{
    const issue = projectFileIssue(args[1])
    if (issue) throw new Error(issue)
    return projectsApi.uploadMaterial(...args)
  }),
}
export async function loadProjects() {
  const result: ProjectSummary[] = []
  let offset = 0
  for (;;) {
    const page = await withSession(() => projectsApi.list(offset))
    result.push(...page.items)
    if (!page.hasMore) return result
    if (page.nextOffset <= offset) throw new Error('项目分页未向后推进，请刷新')
    offset = page.nextOffset
  }
}
