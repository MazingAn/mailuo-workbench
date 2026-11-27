import type { Employee, Organization, OrganizationInput, OrganizationTemplate, Viewer } from '../api/contracts'
import { workstation } from '../api/workstation'
import { withSession } from './session'

export type DepartmentTreeNode<T extends DepartmentIdentity> = T & { children: DepartmentTreeNode<T>[] }
type DepartmentIdentity = Pick<Organization, 'id' | 'parentOrganizationId' | 'displayName'>

export function departmentTree<T extends DepartmentIdentity>(departments: T[]) {
  const nodes = new Map<string, DepartmentTreeNode<T>>(departments.map(department => [
    department.id, { ...department, children: [] },
  ]))
  const roots: DepartmentTreeNode<T>[] = []
  for (const node of nodes.values()) {
    const parent = node.parentOrganizationId ? nodes.get(node.parentOrganizationId) : undefined
    if (parent) parent.children.push(node)
    else roots.push(node)
  }
  return roots
}

export function canBrowseOrganizations(viewer: Viewer) {
  return viewer.permissions.includes('directory.read') || viewer.permissions.includes('directory.manage')
}

export function canCreateRoot(viewer: Viewer) {
  return viewer.globalPermissions.includes('directory.manage')
}

export function canCreateChild(organization: Organization) {
  return organization.actions.includes('organization.createChild')
}

export function parentCandidates(departments: Organization[], current?: Organization) {
  const descendants = new Set<string>()
  if (current) {
    const children = new Map<string, string[]>()
    for (const department of departments) {
      if (!department.parentOrganizationId) continue
      const siblings = children.get(department.parentOrganizationId) ?? []
      siblings.push(department.id)
      children.set(department.parentOrganizationId, siblings)
    }
    const pending = [current.id]
    while (pending.length) {
      const id = pending.pop()!
      if (descendants.has(id)) continue
      descendants.add(id)
      pending.push(...(children.get(id) ?? []))
    }
  }
  return departments.filter(department => !descendants.has(department.id)
    && (canCreateChild(department) || department.id === current?.parentOrganizationId))
}

export function managerCandidates(people: Employee[]) {
  return people.filter(person => !person.superAdmin && person.actions.includes('profile.read')
    && person.profile && person.profile.employmentStatus !== 'LEFT')
}

export const newDepartmentId = () => `org-${crypto.randomUUID()}`
export const loadOrganizationTemplates = () => withSession(workstation.organizationTemplates)

function prepareDepartment(input: OrganizationInput): OrganizationInput {
  const displayName = input.displayName.trim()
  if (!displayName) throw new Error('请填写部门名称')
  const result = { ...input, displayName }
  if (result.responsibilities !== undefined) {
    result.responsibilities = result.responsibilities?.trim() || null
    if ((result.responsibilities?.length ?? 0) > 2000) throw new Error(`「${displayName}」的职责不能超过 2000 个字符`)
  }
  return result
}

export async function saveDepartment(input: OrganizationInput, editing: boolean) {
  const department = prepareDepartment(input)
  const save = editing ? workstation.updateOrganization : workstation.createOrganization
  await withSession(() => save(department))
}

export interface DraftDepartment {
  id: string
  sourceId: string
  parentSourceId: string | null
  level: number
  displayName: string
  responsibilities: string
  managerPersonId: string | null
}

export function draftFromTemplate(template: OrganizationTemplate) {
  const ordered: DraftDepartment[] = []
  function walk(nodes: DepartmentTreeNode<OrganizationTemplate['departments'][number]>[], level: number) {
    for (const node of nodes) {
      ordered.push({ id: newDepartmentId(), sourceId: node.id, parentSourceId: node.parentOrganizationId,
        displayName: node.displayName, responsibilities: node.responsibilities ?? '', managerPersonId: null, level })
      walk(node.children, level + 1)
    }
  }
  walk(departmentTree(template.departments), 0)
  return ordered
}

export function prepareTemplateImport(drafts: DraftDepartment[], parentId: string | null) {
  const bySource = new Map(drafts.map(draft => [draft.sourceId, draft.id]))
  return drafts.map(draft => prepareDepartment({
    id: draft.id,
    displayName: draft.displayName,
    parentOrganizationId: draft.parentSourceId ? bySource.get(draft.parentSourceId)! : parentId,
    responsibilities: draft.responsibilities,
    managerPersonId: draft.managerPersonId,
  }))
}

export async function importDepartments(plan: OrganizationInput[], completed: number, report: (count: number) => void) {
  for (const [offset, department] of plan.slice(completed).entries()) {
    await withSession(() => workstation.createOrganization(department))
    report(completed + offset + 1)
  }
}
