import { followUpApi, type FollowUpNode, type FollowUpPlan } from '../api/contract-follow-up'
import { isAcceptanceNode } from './contract-intake'
import { withSession } from './session'

export const loadFollowUp = (contractId: string) => withSession(() => followUpApi.read(contractId))
export const loadTaskFollowUp = (taskId: string) => withSession(() => followUpApi.byTask(taskId))
/** 一次打开的表单保留首次确认的请求号。输入或所选节点改变后属新的确认。 */
export function createFollowUpDateSubmission() {
  let previous: { content: string; id: string } | undefined
  return (contractId: string, node: FollowUpNode, planned: boolean, date: string, evidence: string) => {
    const content = JSON.stringify([contractId, node.id, node.version, planned, date, evidence])
    if (previous?.content !== content) previous = { content, id: crypto.randomUUID() }
    const requestId = node.version === undefined ? undefined : previous.id
    return withSession(() => followUpApi.saveDate(contractId, node.id, planned, date, evidence, node.version, requestId))
  }
}
export const loadMyTasks = () => withSession(followUpApi.myTasks)
export const askFollowUp = (...args:Parameters<typeof followUpApi.ask>) => withSession(() => followUpApi.ask(...args))
export const loadFollowUpChat = (id: string) => withSession(() => followUpApi.history(id))

export function isRecordedAcceptance(plan: FollowUpPlan | undefined, nodeId: string | undefined) {
  return !!nodeId && !!plan?.nodes.some(node => node.id === nodeId && node.kind === 'DELIVERY' && node.actualOn && isAcceptanceNode(node.label))
}
