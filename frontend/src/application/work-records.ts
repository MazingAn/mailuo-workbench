import { workRecordsApi, type WorkEntry } from '../api/work-records'
import { withSession } from './session'

export const workRecords = {
  week: (day: string) => withSession(() => workRecordsApi.week(day)),
  draft: (day: string) => withSession(() => workRecordsApi.draft(day)),
  save: (entry: WorkEntry) => withSession(() => workRecordsApi.save(entry)),
}
export function durationLabel(minutes: number) {
  const hours = Math.floor(minutes / 60), rest = minutes % 60
  return [hours ? hours + ' 小时' : '', rest || !hours ? rest + ' 分钟' : ''].filter(Boolean).join(' ')
}
