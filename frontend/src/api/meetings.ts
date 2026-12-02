import { command } from './workstation'

export interface Participant { id: string; name: string }
export interface Material { title: string; url: string }
export interface CalendarEntry { id: string; title: string; startAt: string; endAt: string }
export interface MeetingTaskSource { meetingId: string; topic: string }
export interface MeetingSlot { startAt: string; endAt: string; reason: string }
export type MeetingOperation = 'AGENDA' | 'INSIGHTS' | 'MINUTES'
export interface MeetingUsage {
  calls:number
  inputTokens:number
  outputTokens:number
  heldTokens:number
}
export interface MeetingBudgetUpdate {
  dailyLimit:number
  warningPercent:number
  version:number
}
export interface MeetingBudget extends MeetingUsage, MeetingBudgetUpdate {
  day:string
  remainingTokens:number
  pendingCalls:number
  localAsrChunks:number
  localAsrAudioMs:number
  status:'NORMAL'|'WARNING'|'EXHAUSTED'
  canManage:boolean
  byOperation:Record<MeetingOperation, MeetingUsage>
}
export interface MeetingPlan {
  agendaNotice?:string
  slots: MeetingSlot[]
  agenda: string[]
  calendarSource: string
  taskSource: string
}
export interface PlanInput {
  topic: string
  participantIds: string[]
  from: string
  to: string
  durationMinutes: number
  materials: Material[]
}
export interface CreateMeeting {
  location?: string
  requestId: string
  topic: string
  participantIds: string[]
  startAt: string
  endAt: string
  agenda: string[]
  materials: Material[]
}
export interface SpeakerGroup { id: string; label: string; participantId: string | null; revision: number }
export interface MeetingSpeech {
  audioMs: number
  silent: boolean
  segments: { startMs: number; endMs: number; text: string; speakerGroupId: string | null }[]
}
export interface Segment { speakerGroupId?: string | null; id: string; text: string; speaker: string; recordedAt: string; highlighted?: boolean }
export interface MeetingAction { id: string; title: string; ownerId: string | null; dueOn: string | null }
export interface Insights { keywords: string[]; commitments: string[] }
export interface Meeting {
  location?: string
  id: string
  topic: string
  status: 'SCHEDULED'|'IN_PROGRESS'|'DRAFT'|'CONFIRMING'|'CONFIRMED'
  hostId: string
  participantIds: string[]
  participants?: Participant[]
  speakerGroups?: SpeakerGroup[]
  canBindSpeakers?: boolean
  canConfirm?: boolean
  startAt: string
  endAt: string
  agenda: string[]
  materials: Material[]
  segments: Segment[]
  minutes: { summary: string; decisions: string[]; actions: MeetingAction[]; generatedAt: string; sources?: Record<string,string> } | null
  tasks: { actionId: string; taskId: string; title: string; ownerId: string; dueOn: string | null }[]
  version: number
}
const invoke = <T>(operation: string, args: {id?: string; input?: unknown; query?: string; from?: string; to?: string; offset?: number} = {}) =>
  command<T>('meeting_workspace', {operation, ...args})
export const meetingApi = {
  budget: () => invoke<MeetingBudget>('budget'),
  updateBudget: (input:MeetingBudgetUpdate) => invoke<MeetingBudget>('budget-update',{input}),
  taskSource: (id:string) => invoke<MeetingTaskSource>('task-source',{id}),
  published: () => invoke<{meetingId:string; topic:string; startAt:string; summary:string; myTasks:number}[]>('my-minutes'),
  list: (offset: number) => invoke<Meeting[]>('list',{offset}),
  calendar: (from:string,to:string) => invoke<CalendarEntry[]>('calendar',{from,to}),
  addBusy: (input:CalendarEntry) => invoke<CalendarEntry>('calendar-add',{input}),
  removeBusy: (id:string) => invoke<null>('calendar-remove',{id}),
  participants: (query: string) => invoke<Participant[]>('participants', {query}),
  plan: (input: PlanInput) => invoke<MeetingPlan>('plan', {input}),
  create: (input: CreateMeeting) => invoke<Meeting>('create', {input}),
  detail: (id: string) => invoke<Meeting>('detail', {id}),
  append: (id: string, input: Omit<Segment,'recordedAt'>) => invoke<Meeting>('segments', {id,input}),
  transcribe: (id:string, input:{audio:string;context:string;chunkId:string}) => invoke<MeetingSpeech>('transcribe',{id,input}),
  bindSpeaker: (id:string,input:{speakerGroupId:string;participantId:string|null;expectedRevision:number}) => invoke<Meeting>('speaker-bindings',{id,input}),
  highlight: (id:string,segmentId:string,marked:boolean) => invoke<Meeting>('highlights',{id,input:{segmentId,marked}}),
  insights: (id: string) => invoke<Insights>('insights', {id}),
  minutes: (id: string) => invoke<Meeting>('minutes', {id}),
  confirm: (id: string, actions: MeetingAction[], expectedVersion?:number) => invoke<Meeting>('confirm', {id,input:{actions,expectedVersion}}),
}
