import { withSession } from './session'
import { projectActions } from './projects'
import { contractProjectApi, interviewRequest, type FixedActionDraft, type ActionReceipt, type ContractProjectReceipt, type ContractProjectConfirmation } from '../api/chat-actions'
const crm=(...args:Parameters<typeof interviewRequest>)=>withSession(()=>interviewRequest(...args))

function checkContractProjectReceipt(receipt: ContractProjectReceipt, contractId: string) {
  if (receipt?.contractId !== contractId || !receipt.projectId || !receipt.projectName || !['CREATE','LINK'].includes(receipt.mode))
    throw new Error('工作站返回的项目关联回执与当前合同不符，请重新核对。')
  return receipt
}
export async function reviewContractProject(conversationId: string, turnId: string, contractId: string) {
  const item = await withSession(() => contractProjectApi.review(conversationId, turnId))
  if (item.contractId !== contractId) throw new Error('工作站返回的合同与当前办理卡不符，请重新核对。')
  if (item.receipt) checkContractProjectReceipt(item.receipt, contractId)
  return item
}
export async function confirmContractProject(conversationId: string, turnId: string, contractId: string, input: ContractProjectConfirmation) {
  const receipt = await withSession(() => contractProjectApi.confirm(conversationId, turnId, input))
  checkContractProjectReceipt(receipt, contractId)
  if (receipt.mode !== input.mode || input.mode === 'LINK' && receipt.projectId !== input.projectId)
    throw new Error('本轮办理目标已变化，请重新核对工作站回执。')
  return receipt
}

export async function businessReceipt(draft:FixedActionDraft,requestId:string,confirm=false):Promise<ActionReceipt|null>{
  if(draft.kind==='PROJECT_NOTE'){
    const {projectId,stepId,version,note}=draft.fields
    const result=confirm ? await projectActions.confirmStageNote(projectId,stepId,{requestId,version:Number(version),note})
      : await projectActions.stageNoteReceipt(projectId,stepId,requestId)
    if(result && result.requestId===requestId && result.projectId===projectId && result.stepId===stepId)
      return {kind:draft.kind,result}
    if(result || confirm) throw new Error('工作站没有返回匹配的阶段备注回执，请重新核对。')
    return null
  }
  const f=draft.fields
  const result=confirm ? await crm('confirm-interview',f.customerId,{input:{requestId,companyId:f.companyId,subject:f.subject,outcome:f.outcome,
    nextStep:f.taskTitle,contactName:f.contactName,contactNotes:f.contactNotes,contactPhone:f.contactPhone,contactEmail:f.contactEmail,taskTitle:f.taskTitle,dueAt:f.dueAt}})
    : await crm('interview-receipt',f.customerId,{itemId:requestId})
  if(result && result.customerId===f.customerId && result.interviewId && result.contactId && result.taskId &&
      Date.parse(result.dueAt)===Date.parse(f.dueAt)) return {kind:draft.kind,result}
  if(result || confirm) throw new Error('工作站没有返回匹配的访谈、联系人和待办回执，请重新核对。')
  return null
}
