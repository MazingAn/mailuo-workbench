import { feedbackApi } from '../api/customer-feedback'
import type { FeedbackCategory, FeedbackDimension, FeedbackSelections, FeedbackSource } from '../api/customer-feedback'
import { withSession } from './session'

export const feedbackCategories: Record<FeedbackCategory, string> = {
  WORK: '工作',
  PERSONAL: '生活',
  HOSPITALITY: '接待',
}

export const feedbackSources: Record<FeedbackSource, string> = {
  FIRSTHAND: '本人观察',
  CUSTOMER_STATED: '当事人告知',
  REPORTED: '他人转述',
}

export const loadCustomerFeedback = (id: string, category: FeedbackCategory | null, offset: number, limit: number) =>
  withSession(() => feedbackApi.list(id, category, offset, limit))
export const loadFeedbackDimensions = (id: string) => withSession(() => feedbackApi.dimensions(id))

export function describeFeedbackSelections(dimensions: FeedbackDimension[], selections: FeedbackSelections) {
  return dimensions.flatMap(({ code, label, options }) => selections[code]?.length
    ? [{ code, label, options: options.filter(option => selections[code].includes(option.code)).map(option => option.label) }]
    : [])
}

export function isFeedbackCategory(value: unknown): value is FeedbackCategory {
  return typeof value === 'string' && Object.hasOwn(feedbackCategories, value)
}

