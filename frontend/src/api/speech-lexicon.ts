import { command } from './workstation'

export interface SpeechTerm {
  id: string; text: string; aliases: string[]; pronunciations: string[]
  kind: 'EMPLOYEE' | 'CUSTOMER_PERSON' | 'CUSTOMER_COMPANY' | 'INDUSTRY' | 'PERSONAL'
  source: string; entityId: string | null; organizationId: string | null; version: number
}
export interface LexiconQuery { text: string; relatedTermIds?: string[]; contextKey?: string; limit?: number; includeHints?:boolean }
export interface SpeechCandidate { term: SpeechTerm; matchKind: 'EXACT' | 'ALIAS' | 'HOMOPHONE' | 'NEAR_PHONETIC' | 'PARTIAL' | 'CONTEXT' | 'RECENT' | 'LEARNED'; score: number; requiresConfirmation: boolean }
export interface SpeechContextPack { cursor: string | null; enterpriseLeaseValid: boolean; words: string[]; candidates: SpeechCandidate[] }
export interface SpeechFeedback { eventId: string; termId: string; before: string; after: string; action: 'CONFIRMED' | 'CORRECTED'; contextKey?: string }
export const speechLexiconApi = {
  sync: () => command<{ cursor: string; reset: boolean; upserts: number; deletions: number; leaseExpiresAt: string }>('sync_speech_lexicon'),
  query: (input: LexiconQuery) => command<SpeechContextPack>('query_speech_lexicon', { input }),
  savePersonal: (term: SpeechTerm) => command<void>('save_personal_speech_term', { term }),
  feedback: (input: SpeechFeedback) => command<boolean>('record_speech_lexicon_feedback', { input }),
  undo: (eventId: string) => command<boolean>('undo_speech_lexicon_feedback', { eventId }),
  removePersonal: (id: string) => command<boolean>('remove_personal_speech_term', { id }),
  resetLearning: () => command<void>('reset_personal_speech_learning'),
}
