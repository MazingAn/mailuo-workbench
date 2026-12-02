export function mergedStageRecord(existing: string | null, suggestion: string | null) {
  if (!suggestion) return ''
  const previous = existing ?? ''
  const sourceLabels = /^(?:(?:经办人原话(?:（待核对）)?|经办人前次反馈|未保存草稿|阶段记录|《[^》\n]+》(?:（来件原记）)?)[：:]\s*)+/u
  const sentences = (line: string) => line.trim().replace(sourceLabels, '').match(/[^。！？!?]+[。！？!?]*/gu) ?? []
  const sentenceKey = (sentence: string) => sentence.trim().replace(/[。！？!?]+$/u, '').trim()
  const known = new Set(previous.split(/\r?\n/u).flatMap(sentences).map(sentenceKey))
  const additions: string[] = []
  for (const row of suggestion.split(/\r?\n/u)) {
    const fresh: string[] = []
    for (const sentence of sentences(row)) {
      const key = sentenceKey(sentence)
      if (!key || known.has(key)) continue
      known.add(key)
      fresh.push(sentence)
    }
    const label = row.trim().match(sourceLabels)?.[0] ?? ''
    if (fresh.length) additions.push(label + fresh.join('').trim())
  }
  return [previous, ...additions].filter(Boolean).join('\n')
}
