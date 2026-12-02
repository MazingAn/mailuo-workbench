import { workTaskApi,type ContractTaskSummary,type WorkTask,type TaskOperation } from '../api/work-tasks'
import { isMeetingTask } from './meetings'
import type { AssignedGovernanceTask } from '../api/project-governance'
import { governanceStatus } from './project-governance'
import { withSession } from './session'
export const taskActions={
  mine:()=>withSession(workTaskApi.mine),
  detail:(id:string)=>withSession(()=>workTaskApi.detail(id)),
  change:(task:WorkTask,operation:TaskOperation)=>withSession(()=>workTaskApi.change(operation,task.id,task.version)),
  interviews:(ids:string[])=>withSession(()=>workTaskApi.interviews(ids)),
  summaries:(ids:string[])=>withSession(()=>workTaskApi.contractSummaries(ids))
}
export const lanes=[
  {id:'pending',label:'待处理'},{id:'history',label:'已处理'},{id:'archived',label:'已归档'},{id:'trash',label:'回收站'}
] as const
export type Lane=typeof lanes[number]['id']
export const isReminder=(task:WorkTask)=>task.id.startsWith('contract-follow-up-') && task.creatorId==='system:work-reminder'
export function laneOf(task:WorkTask,me:string):Lane {
  if(task.ownerId!==me)return 'history'
  if(task.filing==='DELETED')return 'trash'
  if(task.filing==='ARCHIVED')return 'archived'
  return task.status==='IN_PROGRESS'?'pending':'history'
}
export const statusText=(task:WorkTask)=>task.governance?governanceStatus(task.governance.status):({IN_PROGRESS:'待处理',COMPLETED:'已办结',EXPIRED:'已过期'}[task.status])
export function governanceInboxRow(task: AssignedGovernanceTask): WorkTask {
  return {id:'governance:'+task.itemId, projectId:task.projectId, governance:task, title:task.title,
    ownerId:task.ownerId, creatorId:task.createdBy, createdAt:task.createdAt, updatedAt:task.updatedAt,
    dueAt:task.dueOn ? task.dueOn+'T23:59:59.999+08:00' : null, completedAt:null, version:task.version,
    status:task.status==='DONE'?'COMPLETED':'IN_PROGRESS', filing:task.projectArchived?'ARCHIVED':'INBOX'}
}
export const shanghaiDate=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'})
const shortDate=new Intl.DateTimeFormat('zh-CN',{month:'short',day:'numeric',timeZone:'Asia/Shanghai'})
const timeOfDay=new Intl.DateTimeFormat('zh-CN',{hour:'2-digit',minute:'2-digit',hour12:false,timeZone:'Asia/Shanghai'})
export function deadline(task:WorkTask,related?:ContractTaskSummary) {
  if(task.dueAt)return {value:task.dueAt,at:Date.parse(task.dueAt),dayOnly:!!task.governance||isMeetingTask(task.id)}
  if(related?.plannedOn)return {value:related.plannedOn,at:Date.parse(related.plannedOn+'T23:59:59.999+08:00'),dayOnly:true}
  return undefined
}
export function taskPriority(task:WorkTask,now:number,summary?:ContractTaskSummary){
  const d=deadline(task,summary)
  if(!d || !Number.isFinite(d.at))return 3
  if(d.at<now)return 0
  return shanghaiDate.format(d.at)===shanghaiDate.format(now)?1:2
}
export function deadlineLabel(task:WorkTask,related?:ContractTaskSummary,now=Date.now()){
  const d=deadline(task,related)
  if(!d || !Number.isFinite(d.at))return ''
  const day=shanghaiDate.format(d.at),year=day.slice(0,4)
  return (year===shanghaiDate.format(now).slice(0,4)?'':year+'年')+shortDate.format(d.at)+(d.dayOnly?'':' '+timeOfDay.format(d.at))
}
