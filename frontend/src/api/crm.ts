import { command } from './workstation'

export type CustomerType = 'PERSON' | 'COMPANY'

export interface CustomerRating {
  stars: number | null
  reason: string | null
}

export interface CustomerCard {
  id: string
  customerNumber?: string | null
  name: string
  organizationId: string
  categoryId: string | null
  contactName: string | null
  phone: string | null
  email: string | null
  notes: string | null
  enabled: boolean
  version: number
  type: CustomerType
  companyId: string | null
  aliases: string[]
  rating: CustomerRating | null
}

export interface CrmOption { id: string; name: string }

export interface UnitNature extends CrmOption {
  enabled: boolean
  version: number
}

export interface CrmContext {
  managedOrganizations: CrmOption[]
  readableOrganizations: CrmOption[]
  classifications: CrmOption[]
  canConfigure: boolean
  customerScopes: Partial<Record<CustomerType, CustomerScope>>
  unitNatures: UnitNature[]
  canManageUnitNatures: boolean
}

export interface CustomerScope {
  readable: CrmOption[]
  managed: CrmOption[]
  importable: CrmOption[]
  feedbackReadable: CrmOption[]
  feedbackWritable: CrmOption[]
  attributesReadable: CrmOption[]
  attributesWritable: CrmOption[]
}

export type CrmCapability = 'CUSTOMER_MAINTAINER' | 'CUSTOMER_PERSON_MAINTAINER' | 'CUSTOMER_COMPANY_MAINTAINER' | 'MARKETING'

export interface CrmPosition {
  positionId: string
  positionName: string
  organizationId: string
  organizationName: string
  version: number
  capabilities: CrmCapability[]
}

export interface CustomerSearch {
  type: CustomerType
  q: string
  offset: number
  limit: number
  organizationId?: string
  companyId?: string
  enabledOnly?: boolean
}

export interface CustomerPage {
  items: CustomerCard[]
  hasMore: boolean
  companyNames: Record<string, string>
}

export interface CustomerImportRow {
  line: number
  id: string | null
  name: string
  company: string | null
  phone: string | null
  email: string | null
  notes: string | null
  aliases: string[]
  expectedCompanyId?: string | null
}

export interface CustomerImportBatch {
  type: CustomerType
  organizationId: string
  rows: CustomerImportRow[]
}

export interface CustomerImportResult {
  line: number
  name: string | null
  status: 'READY' | 'ALREADY_IMPORTED' | 'IMPORTED' | 'ERROR'
  message: string
  customerId: string | null
  customerNumber?: string | null
  companyId: string | null
  companyName: string | null
}

export const crmApi = {
  context: () => command<CrmContext>('read_crm_context'),
  unitNatures: () => command<UnitNature[]>('read_crm_unit_natures'),
  saveUnitNature: (nature: UnitNature) => command<void>('save_crm_unit_nature', { nature }),
  list: (filters: CustomerSearch) => command<CustomerPage>('list_crm_customers', { filters }),
  detail: (id: string) => command<CustomerCard>('read_crm_customer', { id }),
  save: (card: CustomerCard) => command<CustomerCard>('save_crm_customer', { card }),
  positions: () => command<CrmPosition[]>('read_crm_positions'),
  savePosition: (position: CrmPosition, capabilities: CrmCapability[]) =>
    command<CrmPosition>('configure_crm_position', { id: position.positionId, update: { version: position.version, capabilities } }),
  import: (batch: CustomerImportBatch, commit: boolean) =>
    command<CustomerImportResult[]>('import_crm_customers', { batch, commit }),
}
