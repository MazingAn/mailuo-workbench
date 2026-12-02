import { command } from './workstation'

export interface ModelRoute {
  id: string
  name: string
  baseUrl: string
  model: string
  enabled: boolean
  version: number
  inputPrice: string | number
  outputPrice: string | number
  currency: string
  maxOutput: number
}

export interface ModelSelection {
  providerId: string
  modelId: string
  apiKey: string | null
  enabled: boolean
  version: number
}

export interface ModelProvider {
  id: string
  name: string
}

export interface ModelOption {
  id: string
  name: string
}

export interface ModelSubscription {
  id: string
  name: string
  providerId: string | null
  modelId: string
  modelName: string
  enabled: boolean
  available: boolean
  needsKey: boolean
  version: number
}

export interface ModelAllowance {
  personId: string
  routeId: string
  dailyLimit: number
  enabled: boolean
}

export interface ModelMessage {
  role: 'system' | 'user' | 'assistant'
  content: string
  reasoning_content?: string
}

export interface CompanyUsageLine {
  day: string
  personId: string
  personName: string
  workType: string
  funding: 'PERSONAL' | 'MEETING_POOL'
  source: 'GATEWAY' | 'DESKTOP_RECEIPT'
  currency: string
  calls: number
  inputTokens: number
  outputTokens: number
  actualTokens: number
  heldTokens: number
  configuredCost: string
  unpricedCalls: number
  unreportedCalls: number
}

export interface CompanyUsageReport {
  from: string
  to: string
  timeZone: string
  rows: CompanyUsageLine[]
}

export interface PersonalModelBudget {
  administrator: boolean
  quotas: {routeId:string; name:string; limit:number; charged:number; held:number}[]
  usage: (Pick<CompanyUsageLine,'currency'|'calls'|'inputTokens'|'outputTokens'|'unreportedCalls'|'unpricedCalls'> & {routeId:string; configuredCost:string|number})[]
}

export const modelsApi = {
  personalBudget: () => command<PersonalModelBudget>('read_personal_model_budget'),
  usage: (from: string, to: string) => command<CompanyUsageReport>('read_company_model_usage', { from, to }),
  companyRoutes: () => command<ModelRoute[]>('list_company_models'),
  complete: (model: string, messages: ModelMessage[], maxTokens?: number) =>
    command<{ choices: { message: ModelMessage }[] }>('complete_company_model', { input: { model, messages, max_tokens: maxTokens } }),
  settings: () => command<{ providers: ModelProvider[]; routes: ModelSubscription[]; defaultRouteId: string | null }>('read_model_configuration'),
  discover: (providerId: string, apiKey: string | null) =>
    command<ModelOption[]>('discover_provider_models', { input: { providerId, apiKey } }),
  save: (input: ModelSelection) => command<void>('save_model_configuration', { input }),
  selectDefault: (routeId: string) => command<void>('select_default_model', { routeId }),
  allowances: (personId: string) => command<ModelAllowance[]>('read_employee_model_allowances', { personId }),
  saveAllowance: (input: ModelAllowance) => command<void>('save_employee_model_allowance', { input }),
}
