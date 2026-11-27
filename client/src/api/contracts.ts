export interface Viewer {
  employeeId: string
  displayName: string
  permissions: readonly string[]
  globalPermissions: readonly string[]
}

export interface AccessRole {
  id: string
  name: string
  permissions: string[]
  enabled: boolean
  version: number
}

export interface PermissionModule {
  id: string
  name: string
  permissions: { code: string; name: string; description?: string | null }[]
}

export interface ContractVerificationOptions {
  contracts: { id: string; number: string; title: string }[]
  operations: { id: string; name: string; partId: string }[]
  parts: { id: string; name: string; fields: string[]; labels: string[] }[]
}

export interface ContractCheck {
  personId: string
  contractId: string
  operation: string
}

export interface ContractVerification {
  status: 'ALLOWED' | 'DENIED' | 'UNAVAILABLE'
  reason: string
}

export interface ContentLabelSubject {
  subjectType: 'PERSON' | 'DEPARTMENT'
  subjectId: string
}

export interface ContentLabelUpdate {
  version: number
  labels: string[]
}

export interface ContentLabelAssignment extends ContentLabelSubject, ContentLabelUpdate {}

export type GrantScope = 'ALL' | 'SELF' | 'DEPARTMENT' | 'DESCENDANTS'

export interface GrantInput {
  personId: string
  roleId: string
  scope: GrantScope
  organizationIds: string[]
  effectiveUntil: string | null
}

export interface AccessGrant extends GrantInput {
  id: string
  createdBy: string
}

export interface Employee {
  id: string
  displayName: string
  username: string | null
  enabled: boolean | null
  superAdmin: boolean
  actions: string[]
  profile: EmployeeProfile | null
}

export type EmploymentStatus = 'UNSPECIFIED' | 'PROBATION' | 'ACTIVE' | 'ON_LEAVE' | 'LEFT'
export type Gender = 'UNSPECIFIED' | 'FEMALE' | 'MALE' | 'OTHER'

export interface EmployeeProfile {
  homeOrganizationId: string | null
  gender: Gender
  employmentStatus: EmploymentStatus
  workPhone: string | null
  workEmail: string | null
  hireDate: string | null
  specialties: string[]
  tags: string[]
  notes: string | null
}

export interface EmployeeProfileInput {
  id: string
  displayName: string
  profile: EmployeeProfile
}

export interface EmployeeAccountInput {
  personId: string
  username: string
  password: string
}

export interface OffboardingPreview {
  planVersion: string
  accountEnabled: boolean
  appointmentCount: number
  futureAppointmentCount: number
  tasks: { id: string; title: string; organizationId: string; version: number }[]
  recipients: { id: string; displayName: string }[]
}

export interface OffboardingRequest {
  personId: string
  planVersion: string
  transfers: { taskId: string; version: number; recipientId: string }[]
}

export interface Organization {
  id: string
  displayName: string
  parentOrganizationId: string | null
  responsibilities: string | null
  managerPersonId: string | null
  managerDisplayName: string | null
  managerAssigned: boolean
  managerAvailable: boolean | null
  actions: string[]
}

export interface OrganizationInput {
  id: string
  displayName: string
  parentOrganizationId: string | null
  responsibilities?: string | null
  managerPersonId?: string | null
}

export interface OrganizationTemplate {
  id: string
  name: string
  description: string
  version: number
  departments: Required<Omit<OrganizationInput, 'managerPersonId'>>[]
}

export interface Position {
  id: string
  displayName: string
  organizationId: string
  actions: string[]
}

export type PositionInput = Omit<Position, 'actions'>

export interface AppointmentInput {
  personId: string
  positionId: string
  effectiveFrom: string
  effectiveUntil: string | null
}

export type Appointment = AppointmentInput & { organizationId: string }

export type AppointmentEnd = AppointmentInput & { effectiveUntil: string }

export type AppointmentRevision = Pick<AppointmentInput, 'personId' | 'positionId' | 'effectiveFrom'> & {
  newPositionId: string
  newEffectiveFrom: string
  newEffectiveUntil: string | null
}

export interface DirectorySnapshot {
  people: Employee[]
  organizations: Organization[]
  positions: Position[]
  appointments: Appointment[]
}

export interface EmployeeImportRow extends EmployeeProfileInput { line: number }
export interface EmployeeImportResult {
  line: number; id: string; displayName: string
  status: 'READY' | 'IMPORTED' | 'EXISTS' | 'ERROR'; message: string
}
