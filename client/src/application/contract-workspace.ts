import { shallowRef } from 'vue'
import type { LocationQuery, LocationQueryRaw } from 'vue-router'
import { viewer } from './session'

export type ContractPresentation = 'agent' | 'ledger'
const last = shallowRef<{ owner: string; query: LocationQueryRaw }>()
export function contractLocation(view: ContractPresentation, query?: LocationQuery | LocationQueryRaw) {
  const context = last.value
  const remembered = context && context.owner === viewer.value?.employeeId ? context.query : {}
  const source = query ?? remembered
  if (view === 'agent') {
    return { name: 'contract-conversation', params: { draftId: String(source.draft ?? source.contract ?? '') },
      query: { ...source, view: undefined, draft: undefined, scope: undefined, detail: undefined } }
  }
  return { name: 'contract-intake', query: { ...source, view: 'ledger' } }
}
export function rememberContract(query: LocationQuery) {
  if (viewer.value) last.value = { owner: viewer.value.employeeId, query: { ...query } }
}
export function contractMode(query: LocationQuery): ContractPresentation { return query.view === 'agent' ? 'agent' : 'ledger' }
