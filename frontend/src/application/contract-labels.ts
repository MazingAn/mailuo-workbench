import type { ContentLabelAssignment, ContentLabelSubject } from '../api/contracts'
import { workstation } from '../api/workstation'
import { withSession } from './session'

export const contractLabelCodes = ['FINANCE', 'TECHNICAL'] as const
export type ContractLabelCode = typeof contractLabelCodes[number]

function isContractLabel(code: string): code is ContractLabelCode {
  return contractLabelCodes.some(contractLabel => contractLabel === code)
}

export function contractLabels(assignment: ContentLabelAssignment) {
  return assignment.labels.filter(isContractLabel)
}

export const readContractLabels = (subject: ContentLabelSubject) => withSession(() => workstation.contentLabelAssignment(subject))

export function saveContractLabels(assignment: ContentLabelAssignment, selected: ContractLabelCode[]) {
  const { subjectType, subjectId, version } = assignment
  const preserved = assignment.labels.filter(label => !isContractLabel(label))
  const labels = [...new Set([...preserved, ...selected.filter(isContractLabel)])]
  return withSession(() => workstation.saveContentLabelAssignment({ subjectType, subjectId }, { version, labels }))
}
