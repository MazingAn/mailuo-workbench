import {command} from './workstation'
import {intakeApi} from './contract-intake'
export type InvoiceStatus='DRAFT'|'RECORDED'|'VOIDED'
export interface InvoiceLinks {customerId:string|null;contractId:string|null;projectId:string|null}
export interface InvoiceData {direction:'SALES'|'PURCHASE';credit:boolean;invoiceNumber:string|null;invoiceCode:string|null;issuedOn:string|null;seller:string|null;buyer:string|null;netAmount:string|null;taxAmount:string|null;grossAmount:string|null;currency:string;notes:string|null;links:InvoiceLinks}
export interface InvoiceAttachment {id:string;filename:string;bytes:number;sha256:string;uploadedBy:string;uploadedAt:string}
export interface InvoiceEntry {id:string;version:number;organizationId:string;ownerId:string;data:InvoiceData;status:InvoiceStatus;attachments:InvoiceAttachment[];createdBy:string;createdAt:string;updatedBy:string;updatedAt:string;confirmedBy:string|null;confirmedAt:string|null;voidReason:string|null}
export interface InvoiceSource {kind:string;id:string;title:string;version:number;available:boolean;customerId?:string|null}
export interface InvoiceView {invoice:InvoiceEntry;sources:InvoiceSource[];issues:string[];canManage:boolean;canConfirm:boolean}
export interface InvoiceContext {organizations:{id:string;name:string;canManage:boolean;canConfirm:boolean}[]}
export interface InvoiceFilter {query?:string;customerId?:string;contractId?:string;projectId?:string;status?:InvoiceStatus;offset?:number}
const request=<T>(operation:string,extra:Record<string,unknown>={})=>command<T>('invoice_request',{request:{operation,...extra}})
export const invoicesApi={
  context:()=>request<InvoiceContext>('context'),
  preview:(input:InvoiceLinks)=>request<InvoiceSource[]>('preview-links',{input}),
  list:(filter:InvoiceFilter={})=>request<{items:InvoiceEntry[];nextOffset:number;hasMore:boolean}>('list',{...filter}),
  get:(id:string)=>request<InvoiceView>('get',{id}),
  save:(id:string,input:{version:number;organizationId:string;data:InvoiceData;confirm:boolean})=>request<InvoiceView>('save',{id,input}),
  void:(id:string,input:{version:number;reason:string})=>request<InvoiceView>('void',{id,input}),
  upload:async(id:string,version:number,file:File)=>{const attachmentId=crypto.randomUUID();try{await intakeApi.openAttachment(attachmentId);for(let offset=0;offset<file.size;offset+=512*1024)await intakeApi.appendAttachment(attachmentId,await file.slice(offset,offset+512*1024).arrayBuffer());return await command<InvoiceView>('upload_invoice_attachment',{id,attachmentId,version,filename:file.name})}finally{await intakeApi.closeAttachment(attachmentId).catch(()=>{})}},
  download:(id:string,attachmentId:string)=>command<ArrayBuffer>('read_invoice_attachment',{id,attachmentId}),
}
