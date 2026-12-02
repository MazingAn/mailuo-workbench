import type { GovernanceItem } from '../api/project-governance'
import type { ExecutionStep } from '../api/projects'

export function stagePercent(step: Pick<ExecutionStep, 'state'|'progressPercent'>) {
  if (step.state === 'DONE') return 100
  if (step.state === 'TODO') return 0
  if (step.state === 'SKIPPED') return null
  const value = step.progressPercent
  return typeof value === 'number' && Number.isInteger(value) && value >= 0 && value < 100 ? value : null
}

export function stageFacts(items: GovernanceItem[], stageId: string) {
  const current = items.filter(item => item.stageId === stageId)
  // Events keep their own stage, title and evidence even when the item is moved.
  const timeline = items.flatMap(item => item.history
    .filter(event => event.stageId === stageId)
    .map(event => ({ itemId:item.id, kind:item.kind, event })))
    .sort((a,b) => Date.parse(b.event.at) - Date.parse(a.event.at) || b.event.version - a.event.version)
  return { current, timeline, missing:current.filter(item => item.kind === 'DELIVERABLE' && item.materialRequired && (!item.materialIds.length || item.status === 'RETURNED')) }
}
