import { command } from './workstation'
import { intakeApi } from './contract-intake'

export type FieldKind = 'TEXT' | 'TEXTAREA' | 'DATE' | 'DECIMAL' | 'SELECT'
export type ProjectStatus = 'DRAFT' | 'ACTIVE' | 'ARCHIVED'
export interface ProjectField { code: string; label: string; group: string; kind: FieldKind; required: boolean; guidance: string | null; options: string[] }
export interface KnowledgeSection { code: string; name: string; guidance: string }
export interface ProjectTemplate { id: string; version: number; name: string; description: string; fields: ProjectField[]; phases: string[]; knowledgeSections: KnowledgeSection[] }
export interface ProjectInput {
  version: number; name: string; organizationId: string; ownerId: string; customerId: string | null
  templateId: string; templateVersion: number; status: ProjectStatus; values: Record<string, string>
  required: Record<string, boolean>; customFields: ProjectField[]
}
export interface ProjectSummary { id: string; version: number; name: string; organizationId: string; ownerId: string; templateId: string; status: ProjectStatus; updatedAt: string }
export interface ContractLink { contractId: string; revision: number; role: string; note: string | null; confirmedBy: string; confirmedAt: string }
export interface ProjectRecord { id: string; version: number; information: ProjectInput; template: ProjectTemplate; contracts: ContractLink[] }
export interface ProjectView { project: ProjectRecord; missingRequired: string[] }
export interface Page<T> { items: T[]; nextOffset: number; hasMore: boolean }
export interface ProjectContext { organizations: { id: string; name: string; canManage: boolean }[] }
export interface PersonOption { id: string; name: string }
export interface ContractCandidate { contractId: string; number: string; title: string; customerId: string; revision: number; score: number; reasons: string[] }
export interface KnowledgeSpace { id: string; projectId: string; version: number; sections: KnowledgeSection[] }
export type ExecutionState = 'TODO' | 'IN_PROGRESS' | 'BLOCKED' | 'DONE' | 'SKIPPED'
export interface ExecutionStep { id: string; title: string; guidance: string | null; state: ExecutionState; ownerId: string; plannedOn: string | null; completedOn: string | null; evidence: string | null; note: string | null }
export interface ExecutionView { plan: { projectId: string; version: number; historical: boolean; steps: ExecutionStep[] }; state: string; progress: number; nextStepId: string | null; canManage: boolean }
export interface ProjectMaterial { id:string;projectId:string;version:number;filename:string;title:string;section:string;summary:string|null;excerpt:string;tags:string[];extractionNote:string|null;uploadedBy:string;uploadedAt:string }
export interface ProjectReviewInput { version:number;expected:string|null;actual:string|null;causes:string|null;lessons:string|null;actions:string|null;documentIds:string[];published:boolean }
export interface ProjectReview extends ProjectReviewInput { projectId:string;updatedBy:string|null;updatedAt:string|null }

const request = <T>(operation: string, args: Record<string, unknown> = {}) => command<T>('project_request', { request: { operation, ...args } })
export const projectsApi = {
  templates: () => request<ProjectTemplate[]>('templates'),
  context: () => request<ProjectContext>('context'),
  owners: (organizationId: string, query = '') => request<PersonOption[]>('owners', { organizationId, query }),
  list: (offset = 0) => request<Page<ProjectSummary>>('list', { offset }),
  get: (id: string) => request<ProjectView>('get', { id }),
  save: (id: string, input: ProjectInput) => request<ProjectView>('save', { id, input }),
  candidates: (id: string, offset = 0) => request<Page<ContractCandidate>>('candidates', { id, offset }),
  confirm: (id: string, contractId: string, input: { version: number; contractRevision: number; role: string; note: string | null; confirmed: boolean }) =>
    request<ProjectView>('confirm', { id, contractId, input }),
  unlink: (id: string, contractId: string, version: number) => request<ProjectView>('unlink', { id, contractId, version }),
  knowledge: (id: string) => request<KnowledgeSpace>('knowledge', { id }),
  execution: (id: string) => request<ExecutionView>('execution', { id }),
  saveExecution: (id: string, input: Pick<ExecutionView['plan'],'version'|'historical'|'steps'>) => request<ExecutionView>('save-execution', { id, input }),
  materials: (id:string)=>request<ProjectMaterial[]>('materials',{id}),
  review: (id:string)=>request<ProjectReview>('review',{id}),
  saveReview: (id:string,input:ProjectReviewInput)=>request<ProjectReview>('save-review',{id,input}),
  downloadMaterial: (id:string,documentId:string)=>command<ArrayBuffer>('read_project_material_file',{id,documentId}),
  uploadMaterial: async(id:string,file:File,input:{title:string;section:string;summary:string|null;tags:string[]})=>{
    const attachmentId=crypto.randomUUID()
    try{await intakeApi.openAttachment(attachmentId);for(let offset=0;offset<file.size;offset+=512*1024)await intakeApi.appendAttachment(attachmentId,await file.slice(offset,offset+512*1024).arrayBuffer());return await command<ProjectMaterial>('upload_project_material',{id,attachmentId,input:{...input,filename:file.name}})}finally{await intakeApi.closeAttachment(attachmentId).catch(()=>{})}
  },
}
