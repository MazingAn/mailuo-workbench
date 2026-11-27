import {invoicesApi} from '../api/invoices'
import type {Viewer} from '../api/contracts'
import {withSession} from './session'
export const canReadInvoices=(viewer:Viewer)=>viewer.permissions.includes('invoices.read')
export const canManageInvoices=(viewer:Viewer)=>viewer.permissions.includes('invoices.manage')
export const invoiceStatusLabels={DRAFT:'待核对',RECORDED:'已登记',VOIDED:'已作废'}
export function invoiceAmount(value:string|null|undefined){if(!value)return'—';return value.replace(/\B(?=(\d{3})+(?!\d))/g,',')}
export const invoiceActions={
  context:()=>withSession(()=>invoicesApi.context()),
  preview:(...args:Parameters<typeof invoicesApi.preview>)=>withSession(()=>invoicesApi.preview(...args)),
  list:(...args:Parameters<typeof invoicesApi.list>)=>withSession(()=>invoicesApi.list(...args)),
  get:(...args:Parameters<typeof invoicesApi.get>)=>withSession(()=>invoicesApi.get(...args)),
  save:(...args:Parameters<typeof invoicesApi.save>)=>withSession(()=>invoicesApi.save(...args)),
  void:(...args:Parameters<typeof invoicesApi.void>)=>withSession(()=>invoicesApi.void(...args)),
  upload:(...args:Parameters<typeof invoicesApi.upload>)=>withSession(()=>invoicesApi.upload(...args)),
  download:(...args:Parameters<typeof invoicesApi.download>)=>withSession(()=>invoicesApi.download(...args)),
}
