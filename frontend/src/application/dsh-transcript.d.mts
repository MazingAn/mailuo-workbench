export function projectTranscript<T>(turns: readonly T[], promptOf: (turn: T) => string, answerOf: (turn: T) => string, eventsOf?: (turn: T) => readonly unknown[] | undefined):
  {source: T; prompt: string; answer: string}[]
export function createReplyProjection(): {delta(text: string): string; complete(text: string): string}
