import { command } from './workstation'

export interface WorkbenchCard { id: string; label: string; description: string; route: string; query: Record<string,string> }
export interface WorkbenchTemplate { id: string; label: string; componentIds: string[] }
export interface WorkbenchConfiguration { templateId: string; componentIds: string[]; version: number }
export interface WorkbenchEditor {
  positionId: string; positionName: string; configuration: WorkbenchConfiguration
  templates: WorkbenchTemplate[]; components: WorkbenchCard[]
}
export interface PositionBoard {
  positionId: string | null; positionName: string; departmentName: string | null
  templateName: string; configured: boolean; components: WorkbenchCard[]; employeeTools?: WorkbenchCard[]
}
export interface AssignedCustomer { id: string; name: string; role: string; organizationName: string }
export interface FollowUpInput { requestId: string; subject: string; outcome: string; nextStep: string }
export interface FollowUpRow { id: string; subject: string; outcome: string | null; nextStep: string | null; recordedAt: string }
export interface FollowUpHistory { customer: AssignedCustomer; items: FollowUpRow[]; hasMore: boolean }

export const positionWorkbenchApi = {
  mine: () => command<PositionBoard[]>('my_position_workbench'),
  edit: (positionId: string) => command<WorkbenchEditor>('position_workbench_configuration', {positionId}),
  save: (positionId: string, input: WorkbenchConfiguration) => command<WorkbenchEditor>('save_position_workbench', {positionId,input}),
  customers: (query: string, offset: number) => command<AssignedCustomer[]>('my_market_customers', {query,offset}),
  history: (customerId: string, page: number) => command<FollowUpHistory>('my_customer_follow_ups', {customerId,page}),
  record: (customerId: string, input: FollowUpInput) => command<FollowUpRow>('record_my_customer_follow_up', {customerId,input}),
}
