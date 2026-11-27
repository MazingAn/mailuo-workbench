import { command } from './workstation'

export interface CareerPage<T> { items: T[]; hasMore: boolean }

export interface CustomerAppointment {
  id: string
  version: number
  unitName: string
  department: string | null
  title: string
  current: boolean
  startedOn: string | null
  endedOn: string | null
  managedScope: string | null
  responsibilities: string | null
  businessScope: string | null
}

export const careerApi = {
  appointments: (personId: string, offset: number, limit: number) =>
    command<CareerPage<CustomerAppointment>>('read_customer_appointments', { personId, offset, limit }),
  saveAppointment: (personId: string, appointment: CustomerAppointment) =>
    command<CustomerAppointment>('save_customer_appointment', { personId, appointment }),
}
