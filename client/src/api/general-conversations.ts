import { command } from './workstation'
import type { ResourceRef } from './resources'
import {replyCommand,type ReplyEvent} from './reply-stream'

export interface ConversationSummary { id: string; title: string; createdAt: string; updatedAt: string }
export interface GeneralReply { response: string; modelId: string; references?:ResourceRef[] }
export type GeneralAskResult = GeneralReply | { response:string; committedTurn: GeneralTurn }
export interface NewGeneralTurn extends GeneralReply { id: string; prompt: string; shareProjectId?:string }
export interface GeneralTurn extends Omit<NewGeneralTurn,'modelId'> { createdAt: string; modelId: string | null }
export interface GeneralConversation extends ConversationSummary { turns: GeneralTurn[]; hiddenTurns?:number }

export const generalConversations = {
  list: () => command<ConversationSummary[]>('list_general_conversations'),
  create: (title: string) => command<GeneralConversation>('create_general_conversation', { title }),
  read: (id: string) => command<GeneralConversation>('read_general_conversation', { id }),
  ask: (id: string, prompt: string, references:ResourceRef[]=[],progress?:(event:ReplyEvent)=>void) => replyCommand<GeneralAskResult>('ask_general_conversation', { id, prompt, references },progress),
  append: (id: string, turn: NewGeneralTurn) => command<GeneralTurn>('append_general_turn', { id, turn }),
}
