import type { ContractDraftChange, ContractDraftField, ContractReviewSection, IntakeClause } from '../api/contract-intake'
import type { ContractReview } from './contract-intake'

export const contractReviewSections: Record<ContractReviewSection, string> = {
  identity: '合同信息', customer: '关联客户', technical: '技术条款与交货周期', payments: '付款安排',
  milestones: '时间节点', fulfillment: '履约状态',
}

const labels: Record<ContractDraftField, string> = {
  number: '合同编号', title: '合同标题', partyA: '甲方', partyB: '乙方', signedOn: '签订日期',
  amount: '合同金额', currency: '币种', summary: '主要事项', technicalExcerpt: '技术条款', deliveryCycle: '交货周期',
}

export function contractChangeLabel(change: ContractDraftChange) {
  return change.group ? change.label + (change.field === 'due' ? ' · 约定期限' : ' · 名称') : labels[change.field]
}

export function contractChangeSection(change: ContractDraftChange): ContractReviewSection {
  if (change.group) return change.group
  if (change.field === 'technicalExcerpt' || change.field === 'deliveryCycle') return 'technical'
  return 'identity'
}

export function contractRowConfirmation(group: 'payments' | 'milestones', row: IntakeClause) {
  return JSON.stringify([group, row.text, row.source, row.due, row.plannedOn, row.actualOn, row.actualSource,
    row.extensionMonths, row.expectedOn])
}

function scalarValue(review: ContractReview, field: ContractDraftField) {
  switch (field) {
    case 'number': case 'title': case 'partyA': case 'partyB': return review[field] || null
    case 'signedOn': return review.lifecycle.signedOn
    default: return review.content[field]
  }
}

export function inspectContractChanges(review: ContractReview, changes: ContractDraftChange[]) {
  if (!changes.length) return 'unchanged'
  let unmodified = 0
  let applied = 0
  for (const change of changes) {
    let value
    if (change.group) {
      const row = review.content[change.group][change.row - 1]
      if (!row) return 'conflict'
      const rowChanges = changes.filter(item => item.group === change.group && item.row === change.row)
      const nextLabel = rowChanges.find(item => item.field === 'text')?.after ?? change.label
      const nextDue = rowChanges.find(item => item.field === 'due')?.after ?? change.originalDue
      const untouched = row.text === change.label && (row.due || null) === change.originalDue
        && (row.source || null) === change.originalSource
      const updated = row.text === nextLabel && (row.due || null) === nextDue && !row.source
      if (!untouched && !updated) return 'conflict'
      value = row[change.field] || null
    } else value = scalarValue(review, change.field) ?? null
    if (value === change.before) unmodified++
    else if (value === change.after) applied++
    else return 'conflict'
  }
  return unmodified === changes.length ? 'ready' : applied === changes.length ? 'applied' : 'conflict'
}

export function applyContractChanges(review: ContractReview, changes: ContractDraftChange[]) {
  if (inspectContractChanges(review, changes) !== 'ready') return null
  const next: ContractReview = { ...review, lifecycle: { ...review.lifecycle }, content: { ...review.content,
    payments: [...review.content.payments], milestones: [...review.content.milestones] } }
  const edited = new Set<string>()
  let recalculate = false
  let needsCustomerReview = false
  for (const change of changes) {
    const { after } = change
    if (change.group) {
      const index = change.row - 1
      const existing = review.content[change.group][index]
      edited.add(contractRowConfirmation(change.group, existing))
      next.content[change.group][index] = { ...next.content[change.group][index], [change.field]: after,
        source: null, plannedOn: null, expectedOn: null }
      recalculate = true
      continue
    }
    const { field } = change
    edited.add(field === 'currency' ? 'amount' : field)
    switch (field) {
      case 'number':
        next.number = after
        next.noNumber = false
        break
      case 'title':
        next.title = after
        break
      case 'partyA': case 'partyB':
        next[field] = after
        needsCustomerReview = true
        break
      case 'signedOn':
        next.lifecycle.signedOn = after
        next.signedSource = null
        recalculate = true
        break
      default:
        next.content[field] = after
        if (field === 'amount' || field === 'currency') next.content.amountSource = null
        if (field === 'technicalExcerpt') next.content.technicalSource = null
    }
  }
  next.confirmedFields = review.confirmedFields.filter(field => !edited.has(field))
  next.evidence = review.evidence.filter(item => !edited.has(item.field) && !(item.field === '主要事项' && edited.has('summary')))
  return { review: next, recalculate, needsCustomerReview }
}
