import { designRequest, type WorkConfirmation, type DesignDocument, type DesignView, type Breakdown } from '../api/project-design'
import type { DesignTurn, DesignMode } from '../api/project-design'
import { withSession } from './session'

const request = <T>(operation: string, id: string, args?: Record<string, unknown>) =>
  withSession(() => designRequest<T>(operation, id, args))

export const designWork = {
  recent: () => request<{projectId:string;mode:DesignMode;projectName:string}[]>('design-recent',''),
  topic: (id:string, mode:DesignMode) => request<DesignTurn[]>('design-topic',id,{input:{mode}}),
  consult: (id:string,input:{mode:DesignMode;intent:'auto'|'draft'|'diagram';turnId:string;question:string;section:string;body:string}) =>
    request<DesignTurn>('design-consult',id,{input}),
  open: (id: string) => request<DesignView>('design-work', id),
  source: (id: string, version: number) => request<DesignDocument>('design-source', id, {version}),
  save: (id: string, version: number, title: string, body: string) =>
    request<DesignView>('design-save', id, {input:{version,title,body}}),
  breakdown: (id: string) => request<Breakdown>('design-suggestions', id),
  confirm: (id: string, input: WorkConfirmation) => request<DesignView>('design-confirm', id, {input}),
  submit: (id: string, taskId: string, version: number, evidence: string) =>
    request<DesignView>('design-submit', id, {taskId,input:{version,evidence}}),
  review: (id: string, taskId: string, version: number, passed: boolean, result: string) =>
    request<DesignView>('design-review', id, {taskId,input:{version,passed,result}}),
}

