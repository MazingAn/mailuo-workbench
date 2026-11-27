import type { ContractOcrPage } from '../../api/contract-intake'
interface TextRun { str: string; transform: number[]; width: number; height: number }
export interface EvidenceBox { left: number; top: number; width: number; height: number; clipPath?: string }
const normalize = (value: string) => value.replace(/[^\p{L}\p{N}]/gu, '').toLocaleLowerCase('zh-CN')

/** Highlight only a full, normalized quote match on this page; never guess a scanned region. */
export function locatePdfEvidence(items: unknown[], quote: string,
  rectangle: (coordinates: number[]) => number[]): EvidenceBox[] {
  const needle = normalize(quote)
  if (needle.length < 8) return []
  let joined = ''
  const runs: { run: TextRun; start: number; end: number }[] = []
  for (const candidate of items) {
    if (!candidate || typeof candidate !== 'object' || !('str' in candidate) || !('transform' in candidate)) continue
    const run = candidate as TextRun
    const text = normalize(run.str)
    const start = joined.length
    joined += text
    runs.push({ run, start, end: joined.length })
  }
  const start = joined.indexOf(needle)
  if (start < 0) return []
  const end = start + needle.length
  return runs.filter(run => run.end > start && run.start < end && run.end > run.start).map(({ run, start: from, end: to }) => {
    const left = run.transform[4] + run.width * Math.max(0, start - from) / (to - from)
    const right = run.transform[4] + run.width * Math.min(to - from, end - from) / (to - from)
    const height = Math.abs(run.height || run.transform[3])
    const [x1, y1, x2, y2] = rectangle([left, run.transform[5] - height * .2, right, run.transform[5] + height])
    return { left: Math.min(x1, x2), top: Math.min(y1, y2), width: Math.abs(x2 - x1), height: Math.abs(y2 - y1) }
  })
}

/** Use only OCR regions whose complete text matches the citation, never estimated page positions. */
export function locateOcrEvidence(page: ContractOcrPage, quote: string, width: number, height: number): EvidenceBox[] {
  const needle = normalize(quote)
  if (needle.length < 4 || !page.width || !page.height || width <= 0 || height <= 0) return []
  let joined = ''
  const runs = page.regions.map(region => {
    const start = joined.length; joined += normalize(region.text)
    return { region, start, end: joined.length }
  })
  const start = joined.indexOf(needle)
  // Repeated passages cannot be located unambiguously from a quote alone.
  if (start < 0 || joined.indexOf(needle, start + 1) >= 0) return []
  const end = start + needle.length
  return runs.filter(run => run.end > start && run.start < end && run.end > run.start).flatMap(({ region }) =>
    region.polygons.flatMap(polygon => {
      if (polygon.length !== 4 || polygon.some(point => point.length !== 2 || point.some(value => !Number.isFinite(value) || value < 0 || value > 1))) return []
      const xs = polygon.map(point => point[0]! * width), ys = polygon.map(point => point[1]! * height)
      const left = Math.min(...xs), top = Math.min(...ys), w = Math.max(...xs) - left, h = Math.max(...ys) - top
      if (!w || !h) return []
      return [{ left, top, width: w, height: h, clipPath: 'polygon(' + xs.map((x, i) => `${(x - left) / w * 100}% ${(ys[i]! - top) / h * 100}%`).join(',') + ')' }]
    }))
}
