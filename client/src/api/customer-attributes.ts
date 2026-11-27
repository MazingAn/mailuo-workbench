import type { FeedbackCategory, FeedbackDimension, FeedbackSelections, FeedbackSource } from './customer-feedback'
import { command } from './workstation'

export interface CustomerAttributeSection {
  selections: FeedbackSelections
  source: FeedbackSource
  observedOn: string | null
  observation: string | null
  guidance: string | null
}

export interface CustomerAttributeDraft {
  version: number
  sections: Partial<Record<FeedbackCategory, CustomerAttributeSection>>
}

export interface CustomerAttributeProfile extends CustomerAttributeDraft {
  personId: string
  updatedById: string | null
  updatedByName: string | null
  updatedAt: string | null
}

export interface CustomerAttributeView {
  profile: CustomerAttributeProfile
  dimensions: FeedbackDimension[]
}

export const customerAttributesApi = {
  read: (personId: string) => command<CustomerAttributeView>('read_customer_attributes', { personId }),
  save: (personId: string, draft: CustomerAttributeDraft) =>
    command<CustomerAttributeProfile>('save_customer_attributes', { personId, draft }),
}
