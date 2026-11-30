import { invoke, type InvokeArgs, type InvokeOptions } from '@tauri-apps/api/core'
import type {
  AccessGrant, AccessRole, AppointmentEnd, AppointmentInput, AppointmentRevision, ContentLabelAssignment, ContentLabelSubject, ContentLabelUpdate,
  ContractCheck, ContractVerification,
  ContractVerificationOptions, DirectorySnapshot, PermissionModule,
  EmployeeAccountInput, EmployeeProfileInput, EmployeeImportRow, EmployeeImportResult, GrantInput, OffboardingPreview, OffboardingRequest,
  OrganizationInput, OrganizationTemplate, PositionInput, Viewer,
} from './contracts'

type ApiProblem = { status: number; message: string; requestId: string | null; code?: string }

export class WorkstationError extends Error {
  constructor(readonly status: number, message: string, readonly requestId?: string, readonly code?: string) { super(message) }
}

export async function command<T>(name: string, args?: InvokeArgs, options?: InvokeOptions): Promise<T> {
  try {
    return await invoke<T>(name, args, options)
  } catch (error) {
    if (error && typeof error === 'object' && 'status' in error && 'message' in error) {
      const problem = error as ApiProblem
      throw new WorkstationError(problem.status, problem.message, problem.requestId ?? undefined, problem.code)
    }
    throw new Error('无法调用桌面工作站，请从 Tauri 客户端打开')
  }
}

export function errorMessage(error: unknown): string {
  return error instanceof WorkstationError && error.requestId
    ? `${error.message}（请求编号 ${error.requestId}）`
    : error instanceof Error ? error.message : '操作失败，请稍后重试'
}

export const workstation = {
  importEmployees: (rows: EmployeeImportRow[], commit: boolean) =>
    command<EmployeeImportResult[]>('import_employee_profiles', { rows, commit }),
  signIn: (username: string, password: string) => command<Viewer>('sign_in', { login: { username, password } }),
  viewer: () => command<Viewer>('current_session'),
  signOut: () => command<void>('sign_out'),
  directory: () => command<DirectorySnapshot>('read_directory'),
  appoint: (input: AppointmentInput) => command<void>('create_appointment', { input }),
  organizationTemplates: () => command<OrganizationTemplate[]>('read_organization_templates'),
  createOrganization: (input: OrganizationInput) => command<void>('create_organization', { input }),
  updateOrganization: (input: OrganizationInput) => command<void>('update_organization', { input }),
  savePosition: (input: PositionInput, editing: boolean) => command<void>('save_position', { input, editing }),
  saveEmployeeProfile: (input: EmployeeProfileInput, editing: boolean) => command<void>('save_employee_profile', { input, editing }),
  openEmployeeAccount: (input: EmployeeAccountInput) => command<void>('open_employee_account', { input }),
  renameEmployeeAccount: (input: Omit<EmployeeAccountInput, 'password'>) => command<void>('rename_employee_account', { input }),
  setEmployeeAccountEnabled: (personId: string, enabled: boolean) => command<void>('set_employee_account_enabled', { input: { personId, enabled } }),
  resetEmployeePassword: (input: Omit<EmployeeAccountInput, 'username'>) => command<void>('reset_employee_password', { input }),
  reviseAppointment: (input: AppointmentRevision) => command<void>('revise_appointment', { input }),
  endAppointment: (input: AppointmentEnd) => command<void>('end_appointment', { input }),
  previewOffboarding: (personId: string) => command<OffboardingPreview>('preview_offboarding', { input: { personId } }),
  confirmOffboarding: (input: OffboardingRequest) => command<void>('confirm_offboarding', { input }),
  accessRoles: () => command<AccessRole[]>('read_access_roles'),
  accessActions: () => command<string[]>('read_access_actions'),
  permissionModules: () => command<PermissionModule[]>('read_permission_modules'),
  contractVerificationOptions: (offset: number) => command<ContractVerificationOptions>('read_contract_verification_options', { offset }),
  verifyContractAccess: (input: ContractCheck) => command<ContractVerification>('verify_contract_access', { input }),
  contentLabelAssignment: (subject: ContentLabelSubject) => command<ContentLabelAssignment>('read_content_label_assignment', { subject }),
  saveContentLabelAssignment: (subject: ContentLabelSubject, update: ContentLabelUpdate) =>
    command<ContentLabelAssignment>('save_content_label_assignment', { subject, update }),
  saveAccessRole: (role: AccessRole) => command<void>('save_access_role', { role }),
  accessGrants: (personId: string) => command<AccessGrant[]>('read_access_grants', { input: { personId } }),
  createAccessGrant: (input: GrantInput & {requestId: string}) => command<{id: string}>('create_access_grant', { input }),
  revokeAccessGrant: (id: string) => command<void>('revoke_access_grant', { input: { id } }),
}
