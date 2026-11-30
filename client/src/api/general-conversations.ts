import { command } from './workstation'
import type { ResourceRef } from './resources'
import {replyCommand,type ReplyEvent} from './reply-stream'
import type { WorkstationProjection } from './pending-input'

export interface ConversationSummary { id: string; title: string; createdAt: string; updatedAt: string }
import type { ActionDraft } from './chat-actions'
export interface GeneralReply { actionDraft?:ActionDraft | null; response: string; modelId: string; references?:ResourceRef[] }
export type GeneralAskResult = GeneralReply | { response:string; committedTurn: GeneralTurn }
export interface NewGeneralTurn extends GeneralReply { id: string; prompt: string; shareProjectId?:string }
export interface GeneralTurn extends Omit<NewGeneralTurn,'modelId'> { createdAt: string; modelId: string | null; parts?: GeneralTurn[]; projection?: WorkstationProjection; projectionUnavailable?: boolean; sessionEvents?: readonly unknown[] }
export interface GeneralConversation extends ConversationSummary { turns: GeneralTurn[]; hiddenTurns?:number }

export const generalConversations = {
  list: () => command<ConversationSummary[]>('list_general_conversations'),
  create: (title: string) => command<GeneralConversation>('create_general_conversation', { title }),
  read: (id: string) => command<GeneralConversation>('read_general_conversation', { id }),
  pending: (id: string) => command<WorkstationProjection | null>('read_general_pending_input', {id}),
  ask: (id: string, prompt: string, references:ResourceRef[]=[],progress?:(event:ReplyEvent)=>void,stage?:string,expectedPreviousTurnId?:string,hasExplicitReferences=references.length>0) => replyCommand<GeneralAskResult>('ask_general_conversation', { id, prompt, references, stage, expectedPreviousTurnId, hasExplicitReferences, today:new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(new Date()) },progress),
  append: (id: string, turn: NewGeneralTurn) => command<GeneralTurn>('append_general_turn', { id, turn }),
}
