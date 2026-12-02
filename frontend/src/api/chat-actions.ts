import { command } from './workstation'
import type { StageNoteReceipt } from './projects'

interface InterviewFields {
  customerId:string; customerName:string; companyId:string; companyName:string
  contactName:string; contactNotes:string; contactPhone?:string; contactEmail?:string; subject:string; outcome:string; taskTitle:string; dueAt:string
}
interface NoteFields {projectId:string; projectName:string; stepId:string; stageTitle:string; version:string; note:string}
export type ContractProjectDraft = {kind:'CONTRACT_PROJECT';fields:{contractId:string;contractTitle:string}}
export type OfficeChatDraft = {kind:'OFFICE_REQUEST';fields:{source:string}}
export type FixedActionDraft = {kind:'CRM_INTERVIEW';fields:InterviewFields} | {kind:'PROJECT_NOTE';fields:NoteFields}
export type ActionDraft = FixedActionDraft | ContractProjectDraft | OfficeChatDraft
interface InterviewReceipt {customerId:string; interviewId:string; contactId:string; taskId:string; dueAt:string}
export type ActionReceipt = {kind:'CRM_INTERVIEW';result:InterviewReceipt} | {kind:'PROJECT_NOTE';result:StageNoteReceipt}

export interface ContractProjectCandidate {
  projectId: string; projectName: string; projectVersion: number
  ownerName: string; organizationName: string; reasons: string[]; alreadyLinked: boolean; canManage: boolean
}
export interface ContractProjectReceipt {
  contractId: string; projectId: string; projectName: string; mode: 'LINK' | 'CREATE'
}
export interface ContractProjectReview {
  contractId: string; contractTitle: string; contractNumber: string; contractRevision: number
  suggestedName: string; ownerName: string; customerName: string | null; templateName: string
  organizations: {id: string; name: string}[]; candidates: ContractProjectCandidate[]
  receipt: ContractProjectReceipt | null
}
export type ContractProjectConfirmation = {confirmed: true; contractRevision: number} & (
  {mode: 'LINK'; projectId: string; projectVersion: number} |
  {mode: 'CREATE'; projectName: string; organizationId: string}
)

export const contractProjectApi = {
  review: (conversationId: string, requestId: string) => command<ContractProjectReview>('project_request', {
    request: {operation: 'contract-project-review', conversationId, requestId},
  }),
  confirm: (conversationId: string, requestId: string, input: ContractProjectConfirmation) =>
    command<ContractProjectReceipt>('project_request', {request: {operation: 'confirm-contract-project', conversationId, requestId, input}}),
}

export const interviewRequest = (operation:string,id:string,extra:Record<string,unknown>) =>
  command<InterviewReceipt|null>('customer_relationship_request',{request:{operation,id,...extra}})
