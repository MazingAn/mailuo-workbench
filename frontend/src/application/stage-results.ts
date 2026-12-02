import type { DesignDocument, DesignTask } from '../api/project-design'
import type { ExecutionStep, ProjectMaterial } from '../api/projects'

export type ResultKind = 'requirements' | 'solution' | 'iteration'

export function stageResultKind(templateId: string, step: Pick<ExecutionStep, 'id'>): ResultKind | undefined {
  if (!['software-development','platform-delivery'].includes(templateId)) return
  const byStage: Record<string, ResultKind> = { 'phase-1': 'requirements', 'phase-2': 'solution', 'phase-3': 'iteration' }
  return byStage[step.id]
}

type SourceType = 'material' | 'design'
export interface StageDocument {
  type: SourceType
  id: string
  title: string
  version: number
  body: string
  section: string
  labels: string
  note: string | null
}

export function materialDocument(doc: ProjectMaterial): StageDocument {
  return { type: 'material', id: doc.id, version: doc.version, title: doc.title, body: doc.excerpt || '',
    section: doc.section, labels: [doc.title, doc.filename, ...doc.tags].join(' '), note: doc.extractionNote }
}
export function designDocument(doc: DesignDocument): StageDocument {
  return { type: 'design', id: 'design', version: doc.version, title: doc.title, body: doc.body,
    section: '', labels: doc.title, note: null }
}

export interface SourcePassage { start: number; text: string; heading: string; headingOnly: boolean }

// Keep original UTF-16 offsets, including CRLF and repeated text, for exact provenance on reopening.
export function sourcePassages(body: string): SourcePassage[] {
  const result: SourcePassage[] = []
  const headings: string[] = []
  let fence = '', blockStart = 0
  const add = (start: number, text: string, headingOnly = false) =>
    result.push({ start, text, heading: headings.filter(Boolean).join(' / '), headingOnly })
  for (const match of body.matchAll(/[^\r\n]+/g)) {
    const line = match[0], clean = line.trim(), start = match.index!
    if (!clean) continue
    if (fence) {
      if (clean.startsWith(fence) && [...clean].every(c => c === fence[0])) {
        add(blockStart, body.slice(blockStart, start + line.length))
        fence = ''
      }
      continue
    }
    const opening = clean.match(/^(~{3,}|`{3,})/)
    if (opening) { fence = opening[1]; blockStart = start; continue }
    const title = clean.match(/^(#{1,6})\s+(.+)$/)
    if (title) {
      headings.length = title[1].length - 1
      headings.push(title[2])
    }
    add(start, line, !!title || /^\[第\d+页\]$/.test(clean))
  }
  if (fence) add(blockStart, body.slice(blockStart))
  return result
}

const requirements = /需求|调研|访谈|用户故事|业务场景|功能范围|requirements?|user stor(?:y|ies)/i
const solution = /方案|原型|架构|交互设计|技术设计|概要设计|详细设计|解决方案|prototype|architecture|solution/i
function matchesStage(label: string, kind: 'requirements' | 'solution') {
  return (kind === 'requirements' ? requirements : solution).test(label)
}

export function relatedPassages(source: StageDocument, kind: 'requirements' | 'solution') {
  if (source.section === 'contracts') return []
  const other = kind === 'requirements' ? 'solution' : 'requirements'
  const named = matchesStage(source.labels, kind)
  const defaultKind = source.type === 'design' ? 'solution' : source.section === 'requirements' ? 'requirements' : undefined
  return sourcePassages(source.body).filter(passage => {
    if (passage.headingOnly) return false
    const headings = passage.heading.split(' / ').reverse()
    for (const title of headings) {
      if (matchesStage(title, kind)) return true
      if (matchesStage(title, other)) return false
    }
    if (matchesStage(passage.text, kind)) return true
    return named || (!matchesStage(source.labels, other) && defaultKind === kind)
  })
}

export function taskProgress(tasks: DesignTask[], employeeId: string) {
  const counts = { IN_PROGRESS: 0, IN_REVIEW: 0, RETURNED: 0, PASSED: 0 }
  for (const task of tasks) counts[task.status]++
  return { counts, total: tasks.length, mine: tasks.filter(task => task.ownerId === employeeId) }
}

/** An archived extract can lose leading whitespace or a BOM during extraction. Never guess between duplicate matches. */
export function originalOffset(body: string, excerpt: string, passage: SourcePassage): number | undefined {
  if (excerpt.slice(passage.start, passage.start + passage.text.length) !== passage.text) return
  const strippedBom = excerpt.startsWith('\uFEFF') && !body.startsWith('\uFEFF') ? 1 : 0
  const needle = excerpt.slice(strippedBom)
  if (!needle) return
  const index = body.indexOf(needle)
  if (index < 0) return
  if (body.slice(0,index).trim() && body.indexOf(needle, index + 1) >= 0) return
  const offset = index + passage.start - strippedBom
  if (offset >= 0 && body.startsWith(passage.text, offset)) return offset
}

// Limit rendering for 20 MB originals without splitting the selected passage or discarding surrounding pages.
export function readingPage(body: string, offset: number, length: number, page: number) {
  const pageSize = 12000
  const targetPage = Math.max(0, Math.floor(offset / pageSize))
  const spill = Math.max(0, offset + length - (targetPage + 1) * pageSize)
  const pages = Math.max(1, Math.ceil((body.length - spill) / pageSize))
  const active = Math.min(Math.max(0, page), pages - 1)
  function boundary(index: number) {
    const end = Math.min(body.length, index * pageSize + (index > targetPage ? spill : 0))
    return /[\uD800-\uDBFF]/.test(body.charAt(end - 1)) && /[\uDC00-\uDFFF]/.test(body.charAt(end)) ? end + 1 : end
  }
  const start = boundary(active), end = boundary(active + 1)
  if (active === targetPage && offset >= 0) {
    return { before: body.slice(start,offset), selected:body.slice(offset,offset+length),
      after:body.slice(offset+length,end), pages, active, targetPage }
  }
  return { before: body.slice(start,end), selected:'', after:'', pages, active, targetPage }
}
