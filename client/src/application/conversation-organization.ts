import { computed, ref, shallowRef, watch } from 'vue'
import { conversationOrganizationApi, type ConversationKind, type OrganizationEntry, type OrganizationChange, type HistoryFilter } from '../api/conversation-organization'
import { viewer, withSession } from './session'

const entries = shallowRef<Record<string, OrganizationEntry>>({})
let recovery: Promise<unknown> | undefined
export const organizationRevision = computed(() => entries.value)
export const recentConversationRevision = ref(0)
export function refreshRecentConversations() { recentConversationRevision.value++ }
watch(viewer, () => { entries.value = {}; recovery = undefined })
export function recoverLocalConversations() {
  return recovery ??= withSession(conversationOrganizationApi.recoverLocal).catch(failure => { recovery = undefined; throw failure })
}
export const conversationKey = (kind: ConversationKind, id: string) => kind + ':' + id
export const organizationFor = (kind: ConversationKind, id: string) => entries.value[conversationKey(kind, id)]
export const activeConversation = (kind: ConversationKind, id: string) => (organizationFor(kind, id)?.state ?? 'ACTIVE') === 'ACTIVE'

export async function refreshConversationOrganization() {
  const account = viewer.value
  const updated: Record<string, OrganizationEntry> = {}
  for (let offset = 0;; offset += 100) {
    const page = await withSession(() => conversationOrganizationApi.list(offset))
    page.forEach(entry => { updated[conversationKey(entry.kind, entry.subjectId)] = entry })
    if (page.length < 100) break
  }
  if (viewer.value === account) entries.value = updated
}
export const readConversationOrganization = (kind: ConversationKind, id: string) =>
  withSession(() => conversationOrganizationApi.read(kind, id))
function remember(entry: OrganizationEntry) {
  const updated = { ...entries.value }
  if (entry.kind === 'CONTRACT_FOLLOW_UP') delete updated[conversationKey('CONTRACT_DRAFT', entry.subjectId)]
  updated[conversationKey(entry.kind, entry.subjectId)] = entry
  entries.value = updated
}
export async function startConversation(kind: ConversationKind, id: string) {
  const entry = await withSession(() => conversationOrganizationApi.start(kind, id))
  remember(entry)
  return entry
}
export const startContractConversation = (id: string) => startConversation('CONTRACT_DRAFT', id)
export async function recordConversationActivity(kind: ConversationKind, id: string) {
  const entry = await withSession(() => conversationOrganizationApi.activity(kind, id))
  remember(entry)
}
export async function saveConversationOrganization(kind: ConversationKind, id: string, input: OrganizationChange) {
  const entry = await withSession(() => conversationOrganizationApi.save(kind, id, input))
  remember(entry)
  return entry
}
export const loadConversationHistory = (filter: HistoryFilter) => withSession(() => conversationOrganizationApi.history(filter))
