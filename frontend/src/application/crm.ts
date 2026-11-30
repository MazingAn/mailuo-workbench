import { computed, shallowRef } from 'vue'
import { crmApi } from '../api/crm'
import type { CrmCapability, CrmContext, CrmPosition, CustomerCard, CustomerImportBatch, CustomerSearch, CustomerType, UnitNature } from '../api/crm'
import type { Viewer } from '../api/contracts'
import { viewer, withSession } from './session'

const loaded = shallowRef<{ account: Viewer; context: CrmContext }>()
let pending: { account: Viewer; promise: Promise<CrmContext> } | undefined

export const crmContext = computed(() => loaded.value?.account === viewer.value ? loaded.value?.context : undefined)

export function refreshCrmContext(): Promise<CrmContext> {
  const account = viewer.value
  if (!account) return Promise.reject(new Error('请先登录'))
  if (pending?.account === account) return pending.promise
  const promise = withSession(crmApi.context).then(context => {
    if (viewer.value === account) loaded.value = { account, context }
    return context
  }).finally(() => {
    if (pending?.promise === promise) pending = undefined
  })
  pending = { account, promise }
  return promise
}

export const findCustomers = (filters: CustomerSearch) => withSession(() => crmApi.list(filters))
export const readCustomer = (id: string) => withSession(() => crmApi.detail(id))
export const listCrmPositions = () => withSession(crmApi.positions)
export const listUnitNatures = () => withSession(crmApi.unitNatures)
export const saveUnitNature = (nature: UnitNature) => withSession(() => crmApi.saveUnitNature({ ...nature, name: nature.name.trim() }))

const maintenance: Record<CustomerType, CrmCapability> = {
  PERSON: 'CUSTOMER_PERSON_MAINTAINER', COMPANY: 'CUSTOMER_COMPANY_MAINTAINER',
}

export function hasCustomerMaintenance(position: CrmPosition, type: CustomerType) {
  return position.capabilities.includes('CUSTOMER_MAINTAINER') || position.capabilities.includes(maintenance[type])
}

export function setCustomerMaintenance(position: CrmPosition, type: CustomerType, enabled: boolean) {
  const capabilities: CrmCapability[] = position.capabilities.filter(capability => capability === 'MARKETING')
  for (const kind of ['PERSON', 'COMPANY'] as const) {
    if (kind === type ? enabled : hasCustomerMaintenance(position, kind)) capabilities.push(maintenance[kind])
  }
  return withSession(() => crmApi.savePosition(position, capabilities))
}

export const importCustomers = (batch: CustomerImportBatch, commit: boolean) => withSession(() => crmApi.import(batch, commit))

export function saveCustomer(card: CustomerCard) {
  const value = (text: string | null) => text?.trim() || null
  return withSession(() => crmApi.save({
    ...card,
    id: card.id.trim(),
    name: card.name.trim(),
    phone: value(card.phone),
    email: value(card.email),
    notes: value(card.notes),
    contactName: card.type === 'COMPANY' ? value(card.contactName) : null,
    companyId: card.type === 'PERSON' ? value(card.companyId) : null,
  }))
}
