import { command } from './workstation'
export interface ResourceRef { kind:string;id:string }
export interface ResourceLabel { reference:ResourceRef;title:string;detail:string;tags:string[];version:number }
export interface ResourceSearch { items:ResourceLabel[];hasMore:boolean;kinds:string[] }
export interface ResourceSummary {label:ResourceLabel;text:string;dependencies:ResourceRef[]}
export interface ResourceBundle { resources:ResourceSummary[];unavailable:ResourceRef[];resolvedAt:string;projectDiscussions:Record<string,{question:string;answer:string;recordedAt:string}[]> }
export interface SharedProjectNote {id:string;projectId:string;ownerId:string;question:string;answer:string;references:ResourceRef[];recordedAt:string}
const request=<T>(operation:string,args:Record<string,unknown>={})=>command<T>('resource_request',{request:{operation,...args}})
export const resourceApi={
  search:(query:string,kind='')=>request<ResourceSearch>('search',{query,kind}),
  labels:(references:ResourceRef[])=>request<ResourceLabel[]>('labels',{references}),
  resolve:(references:ResourceRef[])=>request<ResourceBundle>('resolve',{references}),
  share:(projectId:string,input:{id:string;question:string;answer:string;references:ResourceRef[]})=>request<SharedProjectNote>('share',{projectId,input}),
  discussion:(projectId:string)=>request<SharedProjectNote[]>('discussion',{projectId}),
}
