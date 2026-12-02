import type { Viewer } from '../api/contracts'
import { modelsApi, type ModelAllowance, type ModelSelection, type ModelMessage } from '../api/models'
import { workstation } from '../api/workstation'
import { withSession } from './session'

export const canManageModels = (account: Viewer) => account.permissions.includes('models.manage')
export const loadCompanyModels = () => withSession(modelsApi.companyRoutes)
export const completeCompanyModel = (route: string, messages: ModelMessage[], maxTokens?: number) =>
  withSession(() => modelsApi.complete(route, messages, maxTokens))
export const loadCompanyUsage = (from: string, to: string) => withSession(() => modelsApi.usage(from, to))
export const loadModelSettings = () => withSession(modelsApi.settings)
export const discoverProviderModels = (providerId: string, apiKey: string | null) =>
  withSession(() => modelsApi.discover(providerId, apiKey))
export const saveModel = (input: ModelSelection) => withSession(() => modelsApi.save(input))
export const setDefaultModel = (id: string) => withSession(() => modelsApi.selectDefault(id))
export const loadPersonalModelBudget = () => withSession(modelsApi.personalBudget)
export const loadModelAllowances = (personId: string) => withSession(() => modelsApi.allowances(personId))
export const saveModelAllowance = (input: ModelAllowance) => withSession(() => modelsApi.saveAllowance(input))
export const loadModelEmployees = async () =>
  (await withSession(workstation.directory)).people.filter(person => !person.superAdmin && person.enabled !== false)
