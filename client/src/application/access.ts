import type { AccessRole, ContractCheck, GrantInput, GrantScope, Viewer } from '../api/contracts'
import { workstation } from '../api/workstation'
import { dateTimeInstant } from './appointment-time'
import { withSession } from './session'

export const canManageAccess = (viewer: Viewer) => viewer.globalPermissions.includes('permissions.manage')

export const grantScopeLabels: Record<GrantScope, string> = {
  ALL: '全公司', SELF: '仅本人', DEPARTMENT: '指定部门', DESCENDANTS: '指定部门及下级',
}

export const isDepartmentScope = (scope: GrantScope) => scope === 'DEPARTMENT' || scope === 'DESCENDANTS'

export async function loadAccessCatalog() {
  const [roles, actions, modules] = await withSession(() => Promise.all([
    workstation.accessRoles(), workstation.accessActions(), workstation.permissionModules(),
  ]))
  return { roles, actions, modules }
}

export const loadContractVerificationOptions = (offset = 0) => withSession(() => workstation.contractVerificationOptions(offset))
export const checkContractAccess = (input: ContractCheck) => withSession(() => workstation.verifyContractAccess(input))

export async function saveRole(role: AccessRole) {
  const id = role.id.trim()
  const name = role.name.trim()
  if (!/^[a-zA-Z0-9_-]{1,128}$/.test(id)) throw new Error('角色编码可用字母、数字、下划线和连字符，最多 128 个字符')
  if (!name) throw new Error('请填写角色名称')
  await withSession(() => workstation.saveAccessRole({ ...role, id, name }))
}

export const listGrants = (personId: string) => withSession(() => workstation.accessGrants(personId))
export const revokeGrant = (id: string) => withSession(() => workstation.revokeAccessGrant(id))

export function grantInput(draft: { personId: string; roleId: string; scope: GrantScope; organizationIds: string[]; expiry: string }): GrantInput {
  const personId = draft.personId.trim()
  if (!personId) throw new Error('请选择员工或输入员工编号')
  if (!draft.roleId) throw new Error('请选择角色')
  const organizationIds = isDepartmentScope(draft.scope) ? [...new Set(draft.organizationIds.map(id => id.trim()).filter(Boolean))].sort() : []
  if (isDepartmentScope(draft.scope) && !organizationIds.length) throw new Error('请选择至少一个授权部门')
  const effectiveUntil = draft.expiry.trim() ? dateTimeInstant(draft.expiry, '授权到期时间') : null
  return { personId, roleId: draft.roleId, scope: draft.scope, organizationIds, effectiveUntil }
}

export const grantRole = (input: GrantInput, requestId: string) =>
  withSession(() => workstation.createAccessGrant({ ...input, requestId }))
