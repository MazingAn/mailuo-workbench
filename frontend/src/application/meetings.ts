import { ref } from 'vue'
import { meetingApi, type CalendarEntry, type CreateMeeting, type Meeting, type MeetingAction, type MeetingBudgetUpdate, type PlanInput, type Segment } from '../api/meetings'
import { withSession } from './session'

export const meetingUsageRevision = ref(0)
async function metered<T>(operation:()=>Promise<T>):Promise<T>{
  try{return await withSession(operation)}
  finally{meetingUsageRevision.value++}
}

export const meetings = {
  budget: () => withSession(meetingApi.budget),
  updateBudget: (input:MeetingBudgetUpdate) => metered(()=>meetingApi.updateBudget(input)),
  taskSource: (id:string) => withSession(()=>meetingApi.taskSource(id)),
  published: () => withSession(meetingApi.published),
  list: (offset = 0) => withSession(()=>meetingApi.list(offset)),
  calendar: (from:string,to:string) => withSession(()=>meetingApi.calendar(from,to)),
  addBusy: (input:CalendarEntry) => withSession(()=>meetingApi.addBusy(input)),
  removeBusy: (id:string) => withSession(()=>meetingApi.removeBusy(id)),
  participants: (query = '') => withSession(() => meetingApi.participants(query)),
  plan: (input: PlanInput) => metered(() => meetingApi.plan(input)),
  create: (input: CreateMeeting) => withSession(() => meetingApi.create(input)),
  detail: (id: string) => withSession(() => meetingApi.detail(id)),
  append: (id: string, input: Omit<Segment,'recordedAt'>) => withSession(() => meetingApi.append(id,input)),
  insights: (id: string) => metered(() => meetingApi.insights(id)),
  transcribe: (id:string,input:Parameters<typeof meetingApi.transcribe>[1]) => metered(()=>meetingApi.transcribe(id,input)),
  bindSpeaker: (id:string,input:Parameters<typeof meetingApi.bindSpeaker>[1]) => withSession(()=>meetingApi.bindSpeaker(id,input)),
  highlight: (id:string,segmentId:string,marked:boolean) => withSession(()=>meetingApi.highlight(id,segmentId,marked)),
  minutes: (id: string) => metered(() => meetingApi.minutes(id)),
  confirm: (id: string, actions: MeetingAction[], expectedVersion?:number) => withSession(() => meetingApi.confirm(id,actions,expectedVersion)),
}
export const meetingStatus: Record<Meeting['status'],string> = {
  SCHEDULED:'已排期', IN_PROGRESS:'进行中', DRAFT:'纪要待确认', CONFIRMING:'派发中', CONFIRMED:'已确认',
}
export const displayTime = (value: string) => new Date(value).toLocaleString('zh-CN', {month:'numeric', day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false})
export const isMeetingTask = (id:string) => id.startsWith('meeting-action:')
export const dateInput = (date: Date) => new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,16)
export function materialUrl(value: string) {
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password ? url.href : undefined
  } catch { return undefined }
}
