import { command } from './workstation'

export type FeedbackCategory = 'WORK' | 'PERSONAL' | 'HOSPITALITY'
export type FeedbackSource = 'FIRSTHAND' | 'CUSTOMER_STATED' | 'REPORTED'
export type FeedbackSelections = Record<string, string[]>

export interface FeedbackDimension {
  category: FeedbackCategory
  code: string
  label: string
  prompt: string
  maxChoices: number
  options: { code: string; label: string }[]
}

export interface FeedbackDraft {
  id: string
  version: number
  category: FeedbackCategory
  source: FeedbackSource
  observedOn: string | null
  observation: string
  guidance: string | null
  selections: FeedbackSelections
}

export interface FeedbackEntry extends FeedbackDraft {
  authorId: string
  authorName: string
  createdAt: string
  updatedAt: string
}

export interface FeedbackPage {
  items: FeedbackEntry[]
  hasMore: boolean
}

export const feedbackApi = {
  list: (personId: string, category: FeedbackCategory | null, offset: number, limit: number) =>
    command<FeedbackPage>('read_customer_feedback', { personId, category, offset, limit }),
  dimensions: (personId: string) =>
    command<FeedbackDimension[]>('read_customer_feedback_dimensions', { personId }),
}
