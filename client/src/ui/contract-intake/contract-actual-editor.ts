export interface ContractActualEditorProps {
  label: string
  initialDate?: string | null
  initialEvidence?: string | null
  limit: number
  busy?: boolean
  error?: string
  canClear?: boolean
  affected?: string[]
  previewImpact?: (date: string) => Promise<{ label: string; before?: string | null; after?: string | null }[]>

  inline?: boolean
}
