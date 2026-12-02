import type { ExecutionStep, ExecutionView } from '../api/projects'

export function projectMilestone(plan: ExecutionView) {
  const steps = plan.plan.steps
  const active = steps.filter(step => step.state === 'IN_PROGRESS' || step.state === 'BLOCKED')
  const next = steps.find(step => step.id === plan.nextStepId)
  const first = active[0] ?? next
  const label = first && !active.length ? '下一阶段' : '当前阶段'
  const describe = (step: ExecutionStep) => `${step.title}（第 ${steps.indexOf(step) + 1} / ${steps.length} 阶段）`
  const phases = active.length ? active : first ? [first] : []
  const text = phases.length ? phases.map(describe).join('、') : steps.length ? '全部阶段已结束' : '尚未制定阶段'
  return { label, text, defaultId: first?.id ?? steps.at(-1)?.id }
}
