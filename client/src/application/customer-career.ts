import { careerApi } from '../api/customer-career'
import type { CustomerAppointment } from '../api/customer-career'
import { calendarDateWithPrecision } from './appointment-time'
import { withSession } from './session'

export const loadCustomerAppointments = (id: string, offset: number, limit: number) =>
  withSession(() => careerApi.appointments(id, offset, limit))

export async function saveCustomerAppointment(id: string, item: CustomerAppointment) {
  const startedOn = calendarDateWithPrecision(item.startedOn ?? '', '任职开始时间')
  const endedOn = item.current ? null : calendarDateWithPrecision(item.endedOn ?? '', '任职结束时间')
  return withSession(() => careerApi.saveAppointment(id, { ...item, startedOn, endedOn }))
}

