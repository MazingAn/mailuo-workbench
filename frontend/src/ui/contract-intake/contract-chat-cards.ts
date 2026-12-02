import type { CardSlot, CardView, ConversationCard } from '../../agent/conversation-cards'
import type { FollowUpActualAction, FollowUpMessage } from '../../api/contract-follow-up'
import ContractChatActualForm from './ContractChatActualForm.vue'
import ContractPrioritiesCard from './ContractPrioritiesCard.vue'

export const priorityTool: ConversationCard = { version:1, type:'contract.priorities', slot:'tools' }
export const actualTool: ConversationCard = { version:1, type:'contract.actual', slot:'tools' }
export function replyCards(message: FollowUpMessage): unknown {
  return message.cards ?? message.actions?.map(payload=>({version:1,type:'contract.actual',slot:'reply',payload}))
}
function isProposal(value: unknown): value is FollowUpActualAction {
  if (!value || typeof value !== 'object') return false
  const a=value as Partial<FollowUpActualAction>
  return a.type==='record_actual' && typeof a.nodeId==='string' && !!a.nodeId && typeof a.label==='string'
    && typeof a.evidence==='string' && (a.date===null || typeof a.date==='string' && /^\d{4}-\d{2}-\d{2}$/.test(a.date))
}
export const contractCardPlugins = new Map<string, (payload: unknown, contractId: string, slot: CardSlot) => CardView | undefined>([
  ['contract.priorities', (_payload,contractId) => ({
    title:'履约待跟进', component:ContractPrioritiesCard, props:{contractId},
  })],
  ['contract.actual', (payload,contractId,slot) => {
    if (slot==='tools' && payload===undefined)
      return {title:'修改履约记录',component:ContractChatActualForm,props:{contractId}}
    if (!isProposal(payload) || slot!=='reply') return
    return {title:'核对'+payload.label+' · '+(payload.date || '选择日期'), component:ContractChatActualForm,
      props:{contractId,nodeId:payload.nodeId,proposal:payload}}
  }],
])
