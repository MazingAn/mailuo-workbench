import type { ComputedRef, InjectionKey, Ref } from 'vue'
import type { RouteLocationRaw } from 'vue-router'
import type { ResourceRef } from '../api/resources'
import type { ChatAttachment } from '../api/chat-attachments'

export interface BlockedChatDraft {
  employeeId: string
  previousTurnId?: string
  text: string
  attachments: ChatAttachment[]
  references: ResourceRef[]
  shareProject: string
}

export interface WorkspaceSlots {
  actions: Ref<HTMLElement | undefined>
  originalVisible: Ref<boolean>
  originalOverlay: Ref<boolean>
  newConversation: Ref<number>
  navigationLinks: ComputedRef<{ label: string; to: RouteLocationRaw }[]>
  blockedChatDrafts: Map<string, BlockedChatDraft>
}

export const workspaceSlotsKey: InjectionKey<WorkspaceSlots> = Symbol('workspace-slots')
