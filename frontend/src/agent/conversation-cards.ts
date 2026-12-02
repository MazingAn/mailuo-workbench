import type { Component } from 'vue'

export type CardSlot = 'reply' | 'tools'
export interface ConversationCard {
  version: 1
  type: string
  slot: CardSlot
  payload?: unknown
}
export interface CardView {
  title: string
  component: Component
  props: Record<string, unknown>
}
export type CardPlugins<C> = ReadonlyMap<string, (payload: unknown, context: C, slot: CardSlot) => CardView | undefined>

// Only an installed plugin can select a component, its props and its event handlers.
export function resolveCards<C>(items: unknown, slot: CardSlot, plugins: CardPlugins<C>, context: C): CardView[] {
  if (!Array.isArray(items)) return []
  return items.slice(0, 12).flatMap(card => {
    if (card?.version !== 1 || card.slot !== slot || typeof card.type !== 'string') return []
    const view = plugins.get(card.type)?.(card.payload, context, slot)
    return view ? [view] : []
  })
}
