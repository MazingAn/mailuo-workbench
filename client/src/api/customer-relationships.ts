import {command} from './workstation'
import type { WorkTask } from './contract-follow-up'
export interface CustomerRelationNode {type:'PERSON'|'CUSTOMER'|'CONTRACT';id:string;name:string;availableForCustomer?:boolean;contract?:{canViewDraft:boolean;canFinance:boolean;canTechnical:boolean;canMaintainFulfillment:boolean;number:string}}
export interface CustomerGraph {version:number;nodes:CustomerRelationNode[];edges:{type:'OWNER'|'COLLABORATOR'|'CONTRACT';fromType:string;fromId:string;toType:string;toId:string}[]}
export interface CustomerInterview {id:string;customerId:string;subject:string;outcome:string|null;nextStep:string|null;recordedBy:string;recordedByName:string;recordedAt:string}
export interface InterviewInput {requestId:string;subject:string;outcome:string;nextStep:string}
export interface InterviewActionInput extends InterviewInput {companyId:string;contactName:string;contactPhone:string;contactEmail:string;taskTitle:string;dueAt:string}
export interface InterviewReceipt {customerId:string;interviewId:string;contactId:string;contactCreated:boolean;taskId:string;dueAt:string}
const request=<T>(operation:string,id:string,extra:Record<string,unknown>={})=>command<T>('customer_relationship_request',{request:{operation,id,...extra}})
export const customerRelationshipApi={
  graph:(id:string)=>request<CustomerGraph>('graph',id),
  assignees:(id:string,query='')=>request<{id:string;name:string}[]>('assignees',id,{query}),
  replace:(id:string,input:{version:number;ownerId:string|null;collaboratorIds:string[]})=>request<CustomerGraph>('replace',id,{input}),
  history:(id:string,page=0)=>request<{items:CustomerInterview[];hasMore:boolean}>('history',id,{page}),
  interview:(id:string,itemId:string)=>request<CustomerInterview>('interview',id,{itemId}),
  task:(itemId:string)=>request<WorkTask>('task','mine',{itemId}),
  record:(id:string,input:InterviewInput)=>request<CustomerInterview>('record',id,{input}),
  confirm:(id:string,input:InterviewActionInput)=>request<InterviewReceipt>('confirm-interview',id,{input}),
  links:(id:string,itemId:string)=>request<InterviewReceipt|null>('interview-links',id,{itemId}),
}
