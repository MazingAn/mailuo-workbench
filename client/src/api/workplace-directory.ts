import { command } from './workstation'

export interface WorkplacePerson {
  id: string
  name: string
  organizationId: string | null
  organizationName: string | null
  positions: string[]
  managedDepartments: string[]
}

export const readWorkplacePeople = () => command<WorkplacePerson[]>('read_workplace_people')
