import { command } from './workstation'
import type { ResourceRef } from './resources'
import {replyCommand,type ReplyEvent} from './reply-stream'

export interface ConversationSummary { id: string; title: string; createdAt: string; updatedAt: string }
import type { ActionDraft } from './chat-actions'
export interface GeneralReply { actionDraft?:ActionDraft | null; response: string; modelId: string; references?:ResourceRef[] }
export type GeneralAskResult = GeneralReply | { response:string; committedTurn: GeneralTurn }
export interface NewGeneralTurn extends GeneralReply { id: string; prompt: string; shareProjectId?:string }
export interface GeneralTurn extends Omit<NewGeneralTurn,'modelId'> { createdAt: string; modelId: string | null; parts?: GeneralTurn[] }
export interface GeneralConversation extends ConversationSummary { turns: GeneralTurn[]; hiddenTurns?:number }

export const generalConversations = {
  list: () => command<ConversationSummary[]>('list_general_conversations'),
  create: (title: string) => command<GeneralConversation>('create_general_conversation', { title }),
  read: (id: string) => command<GeneralConversation>('read_general_conversation', { id }),
  ask: (id: string, prompt: string, references:ResourceRef[]=[],progress?:(event:ReplyEvent)=>void,stage?:string) => replyCommand<GeneralAskResult>('ask_general_conversation', { id, prompt, references, stage, today:new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(new Date()) },progress),
  append: (id: string, turn: NewGeneralTurn) => command<GeneralTurn>('append_general_turn', { id, turn }),
}
