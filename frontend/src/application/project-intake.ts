import type { ProjectInput, ProjectTemplate } from '../api/projects'
import { projectActions } from './projects'
import { previewChatAttachment } from '../api/chat-attachments'
import { viewer, withSession } from './session'

export interface SourceFile { key: string; file: File }
export interface IntakeDraft {
  id: string
  revision: number
  organization: string
  template: string
  note: string
  files: SourceFile[]
  noteKey: string
  plan?: ProjectInput
  warnings: string[]
  projectSaved?: boolean
  archived: string[]
}

export function blankIntake(organization: string): IntakeDraft {
  return { id: crypto.randomUUID(), revision: 0, organization, template: 'general', note: '',
    files: [], noteKey: crypto.randomUUID(), warnings: [], archived: [] }
}

async function database(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const open = indexedDB.open('mailuo-project-intake', 1)
    open.onupgradeneeded = () => open.result.createObjectStore('drafts')
    open.onsuccess = () => resolve(open.result)
    open.onerror = () => reject(open.error)
  })
}

export async function readIntake(scope: string): Promise<IntakeDraft | undefined> {
  const db = await database()
  try {
    return await new Promise<IntakeDraft | undefined>((resolve, reject) => {
      const read = db.transaction('drafts').objectStore('drafts').get(scope)
      read.onsuccess = () => resolve(read.result)
      read.onerror = () => reject(read.error)
    })
  } finally { db.close() }
}

// Compare the revision inside the same read-write transaction, including when clearing a completed import.
export async function writeIntake(scope: string, draft: IntakeDraft, remove = false) {
  const db = await database()
  try {
    await new Promise<void>((resolve, reject) => {
      const tx = db.transaction('drafts', 'readwrite', {durability:'strict'})
      const store = tx.objectStore('drafts'), read = store.get(scope)
      read.onsuccess = () => {
        const old: IntakeDraft | undefined = read.result
        if (old ? old.id !== draft.id || old.revision !== draft.revision : draft.revision !== 0) {
          tx.abort()
          reject(new Error('另一窗口已更新这份录入，请重新打开新建项目'))
          return
        }
        if (remove) store.delete(scope)
        else store.put({...draft, revision:draft.revision + 1}, scope)
      }
      tx.oncomplete = () => resolve()
      tx.onabort = () => reject(tx.error || new Error('本机未能保存，请检查可用空间'))
      tx.onerror = () => reject(tx.error)
    })
  } finally { db.close() }
}

export function sourceChunks(text: string): string[] {
  const chunks: string[] = []
  for (let start = 0; start < text.length;) {
    let end = Math.min(start + 9000, text.length)
    if (end < text.length) {
      const newline = text.lastIndexOf('\n', end)
      if (newline > start + 4500) end = newline + 1
    }
    chunks.push(text.slice(start, end))
    start = end
  }
  return chunks
}

function object(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string,unknown> : {}
}

export async function readProjectSource(file:File) {
  if (!/\.xlsx$/i.test(file.name)) return withSession(()=>previewChatAttachment(file,true))
  const {openBankWorkbook}=await import('./bank-xlsx')
  const book=openBankWorkbook(await file.arrayBuffer())
  const lines:string[]=[]
  let length=0, truncated=false, incomplete=false
  for (const sheet of book.sheets) {
    lines.push('['+sheet+']')
    for (const row of book.readSheet(sheet)) {
      if (row.cells.some(cell=>cell?.issue)) incomplete=true
      const cells=row.cells.map(cell=>cell?.issue ? '' : cell?.text || '')
      const line=cells.join(cells.length===2?'：':'\t')
      if (length+line.length>12000) {truncated=true;break}
      length+=line.length+1;lines.push(line)
    }
    if (truncated) break
  }
  return {filename:file.name,text:lines.join('\n'),truncated:truncated || incomplete}
}

export async function prepareProject(draft: IntakeDraft, template: ProjectTemplate, owner: string,
    sources: string[], warnings: Set<string>) {
  const all = [{code:'name',label:'项目名称',kind:'TEXT',options:[] as string[]}, ...template.fields]
  const inferred = new Map<string,Set<string>>(), explicit = new Map<string,Set<string>>()
  const fields = Object.fromEntries(template.fields.map(f => [f.code,f.label]))
  function collect(code: string, raw: unknown, source: string, labelled=false) {
    const field = all.find(f => f.code === code)
    if (!field || typeof raw !== 'string') return
    let value = raw.trim()
    if (!value || !source.includes(value) || value.length > (code === 'name' ? 200 : field.kind === 'TEXTAREA' ? 12000 : 1000)) return
    if (field.kind === 'DATE') {
      const m = value.match(/^(\d{4})[-年/.](\d{1,2})[-月/.](\d{1,2})[日号]?$/)
      if (!m) return
      value = [m[1],m[2].padStart(2,'0'),m[3].padStart(2,'0')].join('-')
      const date = new Date(value+'T00:00:00Z')
      if (!Number.isFinite(+date) || date.toISOString().slice(0,10) !== value) return
    }
    if (field.kind === 'SELECT' && !field.options.includes(value)) return
    if (field.kind === 'DECIMAL' && (!/^\d{1,24}(\.\d{1,6})?$/.test(value) || value.replace('.','').length > 24)) return
    const found = labelled ? explicit : inferred
    const bucket = found.get(code) || new Set<string>()
    bucket.add(value); found.set(code,bucket)
  }
  let modelAvailable = true
  for (const source of sources.flatMap(sourceChunks)) {
    const labelled = new Set<string>()
    for (const line of source.split(/\r?\n/)) {
      const pair = line.match(/^\s*(?:[-*#]+\s*)?([^：:]{1,40})[：:]\s*(.+)$/)
      const field = pair && all.find(f=>f.label === pair[1].trim())
      if (field && pair) { collect(field.code,pair[2],source,true); labelled.add(field.code) }
    }
    if (viewer.value?.employeeId !== owner) throw new Error('登录会话已切换')
    if (!modelAvailable || !source.trim()) continue
    try {
      const reply = object(await projectActions.interpret({purpose:'fields',text:source,fields}))
      if (!labelled.has('name')) collect('name',reply.name,source)
      for (const [key,value] of Object.entries(object(reply.values))) if (!labelled.has(key)) collect(key,value,source)
    } catch (e) {
      modelAvailable = false
      warnings.add('模型提取未完成，已按原文字段建档。'+(e instanceof Error ? e.message : '可在项目资料中继续补充。'))
    }
  }
  const values: Record<string,string> = {}
  for (const [code,bucket] of new Map([...inferred,...explicit])) {
    if (bucket.size === 1) values[code] = [...bucket][0]
    else warnings.add((all.find(f=>f.code===code)?.label || code)+'有不同说法，待核对')
  }
  const name = values.name || draft.files[0]?.file.name.replace(/\.[^.]+$/,'') || draft.note.split(/[。\n]/)[0] || '待核对项目'
  delete values.name
  if (values.startOn && values.endOn && values.startOn > values.endOn) {
    delete values.startOn; delete values.endOn; warnings.add('起止日期顺序不一致，待核对')
  }
  return {version:0, name:name.trim().slice(0,200) || '待核对项目', organizationId:draft.organization, ownerId:owner,
    customerId:null, templateId:template.id, templateVersion:template.version, status:'DRAFT', values, required:{}, customFields:[]} satisfies ProjectInput
}

export async function designPackages(body: string) {
  const owner=viewer.value?.employeeId
  const rows: string[] = []
  for (const text of sourceChunks(body)) {
    if (!owner || viewer.value?.employeeId !== owner) throw new Error('登录会话已切换')
    const segments=(text.match(/[^。！？；\n]+[。！？；]?/g) || []).map(s=>s.trim()).filter(Boolean)
    const response = object(await projectActions.interpret({purpose:'tasks',text,segments}))
    const citation=(ids:unknown):string=>{
      if (!Array.isArray(ids) || !ids.length || ids.length>8) return ''
      const values=ids.map(id=>Number.isInteger(id) && id>=1 && id<=segments.length ? segments[id-1] : '')
      return values.every(Boolean) ? [...new Set(values)].join(' ') : ''
    }
    if (!Array.isArray(response.tasks)) continue
    for (const item of response.tasks.map(object)) {
      const {title} = item
      if (!Array.isArray(item.evidence)) continue
      const evidence=item.evidence.map(object)
      const forRole=(role:string)=>evidence.filter(source=>source.role===role).map(source=>source.id)
      const guidance=citation(forRole('step')), criterion=citation(forRole('check'))
      if (typeof title !== 'string' || !title.trim() || title.length > 160 || /[\r\n]/.test(title) ||
          !guidance || guidance.length>3000 || !criterion || criterion.length>3000) continue
      const block = '## 交付项：'+title.trim()+'\n实施：'+guidance.replace(/\s+/g,' ')+'\n验证：'+criterion.replace(/\s+/g,' ')
      if (!rows.includes(block)) rows.push(block)
    }
  }
  return rows
}
