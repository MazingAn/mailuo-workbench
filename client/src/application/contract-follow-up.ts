import { followUpApi, type FollowUpPlan } from '../api/contract-follow-up'
import { isAcceptanceNode } from './contract-intake'
import { withSession } from './session'

export const loadFollowUp = (contractId: string) => withSession(() => followUpApi.read(contractId))
export const loadTaskFollowUp = (taskId: string) => withSession(() => followUpApi.byTask(taskId))
export const updateFollowUpDate = (contractId: string, nodeId: string, planned: boolean, date: string, evidence: string) =>
  withSession(() => followUpApi.saveDate(contractId, nodeId, planned, date, evidence))
export const loadMyTasks = () => withSession(followUpApi.myTasks)
export const askFollowUp = (...args:Parameters<typeof followUpApi.ask>) => withSession(() => followUpApi.ask(...args))
export const loadFollowUpChat = (id: string) => withSession(() => followUpApi.history(id))

export function isRecordedAcceptance(plan: FollowUpPlan | undefined, nodeId: string | undefined) {
  return !!nodeId && !!plan?.nodes.some(node => node.id === nodeId && node.kind === 'DELIVERY' && node.actualOn && isAcceptanceNode(node.label))
}
