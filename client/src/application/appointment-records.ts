import type { Appointment } from '../api/contracts'
import { workstation } from '../api/workstation'
import { appointmentPeriod } from './appointment-time'
import { withSession } from './session'

export function appointmentState(record: Appointment, now: number) {
  if (record.effectiveUntil && Date.parse(record.effectiveUntil) <= now) return '已结束'
  return Date.parse(record.effectiveFrom) > now ? '待生效' : '生效中'
}

export async function endAppointment(record: Appointment, end: string) {
  const { effectiveUntil } = appointmentPeriod(record.effectiveFrom, end)
  if (!effectiveUntil) throw new Error('请填写结束时间')
  await withSession(() => workstation.endAppointment({ personId: record.personId, positionId: record.positionId,
    effectiveFrom: record.effectiveFrom, effectiveUntil }))
}
