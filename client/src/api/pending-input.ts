export interface PendingQuestion {
  id: string
  question: string
  options: { label: string; description: string }[]
  multiSelect: false
}

export interface WorkstationProjection {
  turnId: string
  origin: 'workstation'
  answer: string
  question: PendingQuestion | null
}
