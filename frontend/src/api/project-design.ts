import { command } from './workstation'
import type { PersonOption } from './projects'

export type DesignMode = 'architect' | 'developer'
export interface DesignTurn { id:string; section:string; question:string; answer:string; insertText:string }
export interface DesignDocument { version: number; title: string; body: string; authorId: string; updatedAt: string }
export interface WorkProposal {
  sourceKey: string; sourceTitle: string; sourceText: string; title: string; guidance: string; criterion: string; existingTaskId: string | null
  parentTaskId?: string | null
}
export interface Breakdown { documentVersion: number; method: string; items: WorkProposal[]; issues: string[] }
export interface WorkConfirmation {
  documentVersion: number; sourceKey: string; title: string; guidance: string; criterion: string; ownerId: string
  parentTaskId?: string
}
export interface DesignTask {
  id: string; projectId: string; documentVersion: number; documentTitle: string; sourceKey: string
  parentTaskId?: string | null; parentDocumentVersion?: number | null
  sourceTitle: string; sourceText: string; title: string; guidance: string; criterion: string; ownerId: string
  status: 'IN_PROGRESS'|'IN_REVIEW'|'RETURNED'|'PASSED'; version: number; canSubmit: boolean; canReview: boolean
  history: { action: 'CONFIRMED'|'SUBMITTED'|'RETURNED'|'PASSED'; actorId: string; at: string; text: string }[]
}
export interface DesignView { document: DesignDocument | null; canManage: boolean; participantChoices: PersonOption[]; tasks: DesignTask[] }
export const designRequest = <T>(operation: string, id: string, args: Record<string,unknown> = {}) =>
  command<T>('project_request', { request: { operation, id, ...args } })

