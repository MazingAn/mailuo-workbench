import type { Appointment, Employee, EmployeeProfile, EmploymentStatus, Gender, OffboardingPreview, Organization, Viewer } from '../api/contracts'
import { workstation } from '../api/workstation'
import { appointmentPeriod, calendarDate } from './appointment-time'
import { createAppointment } from './directory'
import { withSession } from './session'

export const employmentLabels: Record<EmploymentStatus, string> = {
  UNSPECIFIED: '未设置', PROBATION: '试用', ACTIVE: '在职', ON_LEAVE: '休假', LEFT: '离职',
}
export const genderLabels: Record<Gender, string> = { UNSPECIFIED: '未设置', FEMALE: '女', MALE: '男', OTHER: '其他' }

export const profileReadable = (employee: Employee) => employee.actions.includes('profile.read') && !!employee.profile
export const profileEditable = (employee: Employee) => employee.actions.includes('profile.edit') && profileReadable(employee)
export const accountManageable = (employee: Employee) => employee.actions.includes('account.manage')
export const offboardingAllowed = (employee: Employee) => employee.actions.includes('employee.offboard')
  && employee.profile?.employmentStatus !== 'LEFT'

export function profileDepartments(organizations: Organization[], current?: Employee) {
  return organizations.filter(org => org.actions.includes('organization.edit') || org.id === current?.profile?.homeOrganizationId)
}

export function canChooseNoDepartment(account: Viewer, employee?: Employee) {
  return account.globalPermissions.includes('directory.manage') || employee?.profile?.homeOrganizationId === null
}

export function emptyProfile(): EmployeeProfile {
  return { homeOrganizationId: null, gender: 'UNSPECIFIED', employmentStatus: 'UNSPECIFIED', workPhone: null,
    workEmail: null, hireDate: null, specialties: [], tags: [], notes: null }
}

export async function saveEmployeeProfile(id: string, displayName: string, profile: EmployeeProfile, editing: boolean) {
  const name = displayName.trim()
  if (!name) throw new Error('请填写员工姓名')
  const hireDate = calendarDate(profile.hireDate ?? '', '入职日期')
  await withSession(() => workstation.saveEmployeeProfile({ id, displayName: name, profile: { ...profile, hireDate } }, editing))
}

export type AccountOperation = 'open' | 'rename' | 'reset'

export async function saveEmployeeAccount(personId: string, operation: AccountOperation, username: string, password: string) {
  const login = username.trim()
  if (operation !== 'reset' && !login) throw new Error('请填写登录名')
  if (operation !== 'rename' && (password.length < 12 || password.length > 256)) {
    throw new Error('密码长度须为 12 到 256 个字符')
  }
  switch (operation) {
    case 'open': return withSession(() => workstation.openEmployeeAccount({ personId, username: login, password }))
    case 'rename': return withSession(() => workstation.renameEmployeeAccount({ personId, username: login }))
    case 'reset': return withSession(() => workstation.resetEmployeePassword({ personId, password }))
  }
}

export const setAccountEnabled = (personId: string, enabled: boolean) =>
  withSession(() => workstation.setEmployeeAccountEnabled(personId, enabled))

export async function saveEmployeeAppointment(personId: string, positionId: string, start: string, end: string, original?: Appointment) {
  if (!original) return createAppointment({ personId, positionId, start, end })
  if (!positionId) throw new Error('请选择岗位')
  const period = appointmentPeriod(start, end, original)
  await withSession(() => workstation.reviseAppointment({ personId, positionId: original.positionId,
    effectiveFrom: original.effectiveFrom, newPositionId: positionId,
    newEffectiveFrom: period.effectiveFrom, newEffectiveUntil: period.effectiveUntil }))
}

export const previewOffboarding = (personId: string) => withSession(() => workstation.previewOffboarding(personId))

export async function confirmOffboarding(personId: string, plan: OffboardingPreview, assignments: ReadonlyMap<string, string>) {
  const recipients = new Set(plan.recipients.map(person => person.id))
  const transfers = plan.tasks.map(task => {
    const recipientId = assignments.get(task.id)
    if (!recipientId || !recipients.has(recipientId)) throw new Error(`请为「${task.title}」选择接手人`)
    return { taskId: task.id, version: task.version, recipientId }
  })
  await withSession(() => workstation.confirmOffboarding({ personId, planVersion: plan.planVersion, transfers }))
}
