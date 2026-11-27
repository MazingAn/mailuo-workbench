import type { DirectorySnapshot, Viewer } from '../api/contracts'
import { workstation } from '../api/workstation'
import { appointmentPeriod } from './appointment-time'
import { withSession } from './session'

export const canBrowsePeople = (viewer: Viewer) => viewer.permissions.some(permission =>
  ['directory.manage', 'directory.read', 'accounts.manage'].includes(permission))
export const canManageDirectory = (viewer: Viewer) => viewer.permissions.includes('directory.manage')
export const normalizeSearch = (value: string) => value.normalize('NFKC').trim().toLowerCase()

export async function loadDirectory() {
  const data = await withSession(workstation.directory)
  const hidden = new Set(data.people.filter(person => person.superAdmin).map(person => person.id))
  return { ...data, people: data.people.filter(person => !hidden.has(person.id)),
    appointments: data.appointments.filter(record => !hidden.has(record.personId)) }
}

export function currentPositionsByPerson(snapshot: DirectorySnapshot, now = Date.now()) {
  const names = new Map(snapshot.positions.map(position => [position.id, position.displayName]))
  const result = new Map<string, string[]>()
  for (const appointment of snapshot.appointments) {
    const start = Date.parse(appointment.effectiveFrom)
    const end = appointment.effectiveUntil ? Date.parse(appointment.effectiveUntil) : Infinity
    if (start <= now && now < end) {
      const name = names.get(appointment.positionId) ?? appointment.positionId
      const positions = result.get(appointment.personId)
      if (positions) positions.push(name)
      else result.set(appointment.personId, [name])
    }
  }
  return result
}

export function appointmentOptions(snapshot: DirectorySnapshot) {
  const organizations = new Set(snapshot.organizations.filter(org => org.actions.includes('position.create')).map(org => org.id))
  return {
    people: snapshot.people.filter(person => person.actions.includes('profile.edit') && person.profile?.employmentStatus !== 'LEFT'),
    positions: snapshot.positions.filter(position => organizations.has(position.organizationId)),
  }
}

export async function createAppointment(draft: { personId: string; positionId: string; start: string; end: string }) {
  if (!draft.personId) throw new Error('请选择员工')
  if (!draft.positionId) throw new Error('请选择岗位')
  const period = appointmentPeriod(draft.start, draft.end)
  await withSession(() => workstation.appoint({ personId: draft.personId, positionId: draft.positionId, ...period }))
}
