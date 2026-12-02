import type { StageSourceRef } from '../api/projects'
import type { Router } from 'vue-router'
import { viewer } from './session'
import { primeReplyAudio } from './reply-speech'

type ProjectStage = {kind: 'project-stage'; projectId: string; stageId: string; question?: string; selectedSources?: StageSourceRef[]}
type ProjectDesign = {kind:'project-design'; projectId:string; mode?:'architect'|'developer'; task?:string; fromStage?:string}
export function projectDesignLocation(target: ProjectDesign) {
  return {name:'project-design-chat',params:{id:target.projectId},query:{rdRole:target.mode,task:target.task,fromStage:target.fromStage}}
}

type BusinessConversation = ProjectStage | {kind: 'contract-follow-up'; contractId: string}
  | {kind:'project-discussion'; projectId:string; fromTab?:string; fromStage?:string}
  | ProjectDesign

let launch: {owner: string; projectId: string; stageId: string; question?: string; selectedSources?: StageSourceRef[]} | undefined

// A link can restore a conversation. Only an explicit business action requests a first turn.
export async function openBusinessConversation(router: Router, target: BusinessConversation) {
  if (target.kind === 'project-discussion') return router.push({name:'general-chat',query:{project:target.projectId,fromTab:target.fromTab,fromStage:target.fromStage}})
  if (target.kind === 'contract-follow-up') return router.push({name:'contract-follow-up-chat', params:{contractId:target.contractId}})
  if (target.kind === 'project-design') return router.push(projectDesignLocation(target))
  if (!viewer.value) throw new Error('请先登录工作站')
  const intent = {owner:viewer.value.employeeId, projectId:target.projectId, stageId:target.stageId, question:target.question?.trim(), selectedSources:target.selectedSources?.map(({id,version}) => ({id,version}))}
  primeReplyAudio()
  launch = intent
  try {
    const failure = await router.push({name:'project-stage-chat', params:{id:target.projectId, stageId:target.stageId}})
    if (failure && launch === intent) launch = undefined
    return failure
  } finally {
    // Route components mount after navigation guards have finished. A successful
    // navigation retains the intent until the authorized destination consumes it.
    const destination = router.currentRoute.value
    if (launch === intent && (destination.name !== 'project-stage-chat'
        || destination.params.id !== target.projectId || destination.params.stageId !== target.stageId)) launch = undefined
  }
}

export function takeStageLaunch(projectId:string, stageId:string) {
  const intent = launch
  launch = undefined
  if (intent && intent.owner === viewer.value?.employeeId && intent.projectId === projectId && intent.stageId === stageId) return intent
}
