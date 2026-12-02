import { command } from './workstation'
export type WorkKind = 'HOURS' | 'GROWTH' | 'OBJECTIVE' | 'REPORT'
export interface KeyResult { title: string; progress: number }
export interface WorkEntry {
  id: string; version: number; kind: WorkKind; day: string; title: string; body: string
  minutes: number | null; projectId: string | null; results: KeyResult[]
}
export interface WorkWeek { start: string; end: string; hours: WorkEntry[]; growth: WorkEntry[]; objectives: WorkEntry[]; report: WorkEntry | null }
function request<T>(operation: string, input: unknown, id?: string) {
  return command<T>('project_request', { request: { operation, id, input } })
}
export const workRecordsApi = {
  week: (day: string) => request<WorkWeek>('work-record-week', { day }),
  draft: (day: string) => request<{ body: string }>('work-record-draft', { day }),
  save: (entry: WorkEntry) => {
    const { id, ...input } = entry
    return request<WorkEntry>('work-record-save', input, id)
  },
}
