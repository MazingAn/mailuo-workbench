import type { CompanyUsageLine } from '../api/models'

export type UsageDimension = 'day' | 'personId' | 'workType'
export interface UsageFilters { personId: string; workType: string; funding: string }
export interface UsagePeriod { from: string; to: string }

const dayMs = 86_400_000
const shanghaiDate = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit',
})
const labelByType: Record<string,string> = {
  ACTION_DRAFT: '办理草稿', PENDING_INTERPRETATION: '待确认项判断',
  GENERAL_CHAT: '通用对话', GENERAL_INTENT: '对话意图识别', CONTRACT: '合同业务',
  PROJECT_STAGE: '项目阶段辅导', SPEECH_PROOFREAD: '语音校对', MEETING_AGENDA: '会议排期议程',
  MEETING_INSIGHTS: '会议实时分析', MEETING_MINUTES: '会议纪要', HISTORICAL_UNCLASSIFIED: '历史未分类',
}
export const workTypeLabel = (type: string) => labelByType[type] ?? type
const labelByFunding: Record<string,string> = { PERSONAL: '个人额度', MEETING_POOL: '公司会议预算' }
export const fundingLabel = (account: string) => labelByFunding[account] ?? account

function calendarDate(day: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day)) return NaN
  const time = Date.parse(day + 'T00:00:00Z')
  return Number.isFinite(time) && new Date(time).toISOString().slice(0,10) === day ? time : NaN
}
export function initialUsagePeriod(now = new Date()): UsagePeriod {
  const to = shanghaiDate.format(now)
  return { from: new Date(calendarDate(to) - 6 * dayMs).toISOString().slice(0,10), to }
}
export function periodError({from,to}: UsagePeriod) {
  const start = calendarDate(from), end = calendarDate(to)
  if (!Number.isFinite(start) || !Number.isFinite(end)) return '请选择有效的起止日期。'
  if (start > end) return '结束日期须在开始日期当天或之后。'
  return end - start >= 366 * dayMs ? '一次最多查询 366 个自然日。' : ''
}

// SQL returns plain decimal strings. Align their fractional digits before
// adding integer coefficients, retaining sub-cent amounts at every subtotal.
function addAmount(left: string, right: string): string {
  const [li, lf=''] = left.split('.'), [ri, rf=''] = right.split('.')
  const scale = Math.max(lf.length, rf.length)
  const sum = BigInt(li + lf.padEnd(scale,'0')) + BigInt(ri + rf.padEnd(scale,'0'))
  if (!scale) return sum.toString()
  const digits = sum.toString().padStart(scale + 1, '0')
  const fraction = digits.slice(-scale).replace(/0+$/, '')
  return digits.slice(0,-scale) + (fraction ? '.' + fraction : '')
}
function emptyTotals() {
  return { calls: 0, inputTokens: 0, outputTokens: 0, actualTokens: 0, heldTokens: 0,
    unpricedCalls: 0, unreportedCalls: 0, people: new Set<string>(), costs: new Map<string,string>() }
}
export type UsageTotals = ReturnType<typeof emptyTotals>
function addLine(total: UsageTotals, line: CompanyUsageLine) {
  total.calls += line.calls
  total.inputTokens += line.inputTokens
  total.outputTokens += line.outputTokens
  total.actualTokens += line.actualTokens
  total.heldTokens += line.heldTokens
  total.unpricedCalls += line.unpricedCalls
  total.unreportedCalls += line.unreportedCalls
  if (line.calls && line.personId) total.people.add(line.personId)
  if (line.calls > line.unreportedCalls + line.unpricedCalls) {
    total.costs.set(line.currency, addAmount(total.costs.get(line.currency) ?? '0', line.configuredCost))
  }
}
export function costLines(total: UsageTotals) {
  return [...total.costs].sort(([a],[b])=>a.localeCompare(b)).map(([currency,amount])=>currency + ' ' + amount)
}
export function summarizeUsage(rows: CompanyUsageLine[], filters: UsageFilters, dimension: UsageDimension, period: UsagePeriod) {
  const groups = new Map<string, UsageTotals>()
  const total = emptyTotals()
  for (const row of rows) {
    if (row.day < period.from || row.day > period.to ||
        (filters.personId && row.personId !== filters.personId) ||
        (filters.workType && row.workType !== filters.workType) ||
        (filters.funding && row.funding !== filters.funding)) continue
    const key = row[dimension]
    const group = groups.get(key) ?? emptyTotals()
    groups.set(key, group)
    addLine(group, row)
    addLine(total, row)
  }
  if (dimension === 'day' && total.calls && !periodError(period)) {
    const first=calendarDate(period.from), last=calendarDate(period.to)
    for (let t=first; t<=last; t+=dayMs) {
      const day = new Date(t).toISOString().slice(0,10)
      if (!groups.has(day)) groups.set(day, emptyTotals())
    }
  }
  const ordered = [...groups].sort(([a,at],[b,bt])=>dimension==='day' ? b.localeCompare(a)
    : bt.actualTokens-at.actualTokens || bt.calls-at.calls || a.localeCompare(b,'zh-CN'))
  return { total, groups: ordered.map(([key,stats])=>({key,stats})) }
}
