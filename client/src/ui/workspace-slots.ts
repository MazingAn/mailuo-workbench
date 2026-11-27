import type { InjectionKey, Ref } from 'vue'

export interface WorkspaceSlots {
  actions: Ref<HTMLElement | undefined>
  originalVisible: Ref<boolean>
  originalOverlay: Ref<boolean>
  newConversation: Ref<number>
}

export const workspaceSlotsKey: InjectionKey<WorkspaceSlots> = Symbol('workspace-slots')
