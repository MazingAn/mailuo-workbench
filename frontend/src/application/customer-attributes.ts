import { customerAttributesApi } from '../api/customer-attributes'
import type { CustomerAttributeDraft } from '../api/customer-attributes'
import { calendarDateWithPrecision } from './appointment-time'
import { feedbackCategories, isFeedbackCategory } from './customer-feedback'
import { withSession } from './session'

export const loadCustomerAttributes = (id: string) => withSession(() => customerAttributesApi.read(id))

export async function saveCustomerAttributes(id: string, draft: CustomerAttributeDraft) {
  const sections = { ...draft.sections }
  for (const [category, section] of Object.entries(sections)) {
    if (isFeedbackCategory(category) && section)
      sections[category] = {
        ...section,
        observedOn: calendarDateWithPrecision(section.observedOn ?? '', feedbackCategories[category] + ' · 确认日期'),
      }
  }
  return withSession(() => customerAttributesApi.save(id, { ...draft, sections }))
}
