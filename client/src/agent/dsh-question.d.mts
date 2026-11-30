import type { PendingQuestion } from '../api/pending-input'
export function mountQuestion(element: HTMLElement, sessionId: string, question: PendingQuestion,
  submit: (value: string, expectedId?: string) => Promise<void>, hide: () => void): () => void
