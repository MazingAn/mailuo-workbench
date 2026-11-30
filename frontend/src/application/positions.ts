import type { Organization, Position, PositionInput } from '../api/contracts'
import { workstation } from '../api/workstation'
import { withSession } from './session'

export const canEditPosition = (position: Position) => position.actions.includes('position.edit')
export const canCreatePosition = (organization: Organization) => organization.actions.includes('position.create')

export async function savePosition(draft: PositionInput, editing: boolean) {
  const input = { ...draft, id: draft.id.trim(), displayName: draft.displayName.trim() }
  if (!input.id) throw new Error('请填写岗位编号')
  if (!input.displayName) throw new Error('请填写岗位名称')
  if (!input.organizationId) throw new Error('请选择所属部门')
  await withSession(() => workstation.savePosition(input, editing))
}
