import { command } from './workstation'
import type { Page } from './projects'

export type ConversationKind = 'GENERAL' | 'CONTRACT_DRAFT' | 'CONTRACT_FOLLOW_UP'
export type ConversationState = 'ACTIVE' | 'ARCHIVED' | 'DELETED'
export interface OrganizationEntry { kind: ConversationKind; subjectId: string; version: number; category: string | null; projectId: string | null; state: ConversationState; updatedAt: string | null; conversationStarted?: boolean }
export interface OrganizationChange { version: number; category: string | null; projectId: string | null; state: ConversationState }
export interface HistoryItem { subject: { kind: ConversationKind; id: string; title: string; detail: string; updatedAt: string | null }; organization: OrganizationEntry }
export interface HistoryFilter { kind?: ConversationKind; state?: ConversationState; category?: string; projectId?: string; query?: string; offset?: number }
export interface HistoryPage extends Page<HistoryItem> { total: number; categories: string[] }
const request = <T>(operation: string, args: Record<string, unknown> = {}) => command<T>('conversation_organization_request', { request: { operation, ...args } })
export const conversationOrganizationApi = {
  recoverLocal: () => request<{ recovered: number }>('recover-local'),
  list: (offset = 0) => request<OrganizationEntry[]>('list', { offset }),
  read: (kind: ConversationKind, id: string) => request<OrganizationEntry>('read', { kind, id }),
  start: (kind: ConversationKind, id: string) => request<OrganizationEntry>('start', { kind, id }),
  activity: (kind: ConversationKind, id: string) => request<OrganizationEntry>('activity', { kind, id }),
  save: (kind: ConversationKind, id: string, input: OrganizationChange) => request<OrganizationEntry>('save', { kind, id, input }),
  history: (filter: HistoryFilter) => request<HistoryPage>('history', { ...filter }),
}
