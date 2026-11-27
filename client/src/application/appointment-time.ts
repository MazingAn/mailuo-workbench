const numeric = /^(\d{4})(?:([-./])(\d{1,2})(?:\2(\d{1,2}))?)?$/
const chinese = /^(\d{4})年(?:(\d{1,2})月(?:(\d{1,2})[日号])?)?$/
const time = /[T\s](\d{1,2}):(\d{1,2})(?::(\d{1,2})(?:\.(\d{1,9}))?)?(Z|[+-]\d{2}:\d{2})?$/i
const pad = (value: string | number) => String(value).padStart(2, '0')

function parseCalendarDate(value: string, label: string) {
  const calendar = value.normalize('NFKC').trim().replace(/\s*([-./年月日号])\s*/g, '$1')
  if (!calendar) return null
  const n = numeric.exec(calendar)
  const c = chinese.exec(calendar)
  if (!n && !c) throw new Error(`${label}格式有误，可填 2026、2026.3 或 2026.3.15`)
  const year = n?.[1] ?? c![1]
  const month = n?.[3] ?? c?.[2] ?? '1'
  const day = n?.[4] ?? c?.[3] ?? '1'
  const dateText = `${year}-${pad(month)}-${pad(day)}`
  const dateCheck = new Date(`${dateText}T00:00:00Z`)
  if (year === '0000' || !Number.isFinite(+dateCheck) || dateCheck.toISOString().slice(0, 10) !== dateText) {
    throw new Error(`${label}超出有效范围`)
  }
  const precision = n?.[4] || c?.[3] ? 10 : n?.[3] || c?.[2] ? 7 : 4
  return { dateText, precision }
}

export function calendarDate(value: string, label: string): string | null {
  return parseCalendarDate(value, label)?.dateText ?? null
}

export function calendarDateWithPrecision(value: string, label: string): string | null {
  const parsed = parseCalendarDate(value, label)
  return parsed ? parsed.dateText.slice(0, parsed.precision) : null
}

export function dateTimeInstant(value: string, label: string, original?: string | null): string {
  const text = value.normalize('NFKC').trim()
  if (original && text === appointmentLocalInput(original)) return original
  const clock = time.exec(text)
  const dateText = calendarDate(clock ? text.slice(0, clock.index) : text, label)
  const [, hour = '0', minute = '0', second = '0', fraction = '', zone = ''] = clock ?? []
  if (!dateText || +hour > 23 || +minute > 59 || +second > 59) throw new Error(`${label}超出有效范围`)

  const date = new Date(`${dateText}T${pad(hour)}:${pad(minute)}:${pad(second)}.${fraction.padEnd(3, '0').slice(0, 3)}${zone.toUpperCase()}`)
  if (!Number.isFinite(+date) || (!zone && localDateTime(date) !== `${dateText} ${pad(hour)}:${pad(minute)}:${pad(second)}`)) {
    throw new Error(`${label}在所选时区中无效`)
  }
  const digits = fraction.replace(/0+$/, '')
  return date.toISOString().slice(0, -5) + (digits ? `.${digits}` : '') + 'Z'
}

function localDateTime(date: Date) {
  const calendar = [String(date.getFullYear()).padStart(4, '0'), pad(date.getMonth() + 1), pad(date.getDate())].join('-')
  return `${calendar} ${[date.getHours(), date.getMinutes(), date.getSeconds()].map(pad).join(':')}`
}

export function appointmentLocalInput(iso: string | null) {
  if (!iso) return ''
  const date = new Date(iso)
  if (!Number.isFinite(+date)) return ''
  const fraction = /\.\d+/.exec(iso)?.[0].replace(/0+$/, '').replace(/\.$/, '') ?? ''
  return localDateTime(date) + fraction
}

function instantKey(value: string): bigint {
  const fraction = /\.(\d+)/.exec(value)?.[1] ?? ''
  return BigInt(Date.parse(value)) * 1_000_000n + BigInt(fraction.padEnd(9, '0').slice(3, 9))
}

export function appointmentPeriod(start: string, end: string, original?: { effectiveFrom: string; effectiveUntil: string | null }) {
  if (!start.trim()) throw new Error('请填写生效时间')
  const effectiveFrom = dateTimeInstant(start, '生效时间', original?.effectiveFrom)
  const effectiveUntil = end.trim() ? dateTimeInstant(end, '结束时间', original?.effectiveUntil) : null
  if (effectiveUntil && instantKey(effectiveUntil) <= instantKey(effectiveFrom)) {
    throw new Error('结束时间必须晚于生效时间')
  }
  return { effectiveFrom, effectiveUntil }
}
