import { positionWorkbenchApi as api, type WorkbenchConfiguration, type FollowUpInput } from '../api/position-workbench'
import { withSession } from './session'

export const positionWorkbench = {
  mine: () => withSession(api.mine),
  edit: (id: string) => withSession(() => api.edit(id)),
  save: (id: string, input: WorkbenchConfiguration) => withSession(() => api.save(id,input)),
  customers: (query: string, offset: number) => withSession(() => api.customers(query,offset)),
  history: (id: string, page: number) => withSession(() => api.history(id,page)),
  record: (id: string, input: FollowUpInput) => withSession(() => api.record(id,input)),
}
