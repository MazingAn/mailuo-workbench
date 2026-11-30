import type { Viewer } from '../api/contracts'
import { financeApi, type BankImportBatch, type FinanceDirection, type InvoiceBalance } from '../api/finance'
import { withSession } from './session'

export const canReconcile = (account: Viewer) => account.permissions.includes('finance.reconcile')
export const financeActions = {
  context: () => withSession(financeApi.context),
  flows: (...args: Parameters<typeof financeApi.flows>) => withSession(() => financeApi.flows(...args)),
  invoices: (...args: Parameters<typeof financeApi.invoices>) => withSession(() => financeApi.invoices(...args)),
  flow: (id: string) => withSession(() => financeApi.flow(id)),
  balance: (id: string) => withSession(() => financeApi.balance(id)),
  register: (...args: Parameters<typeof financeApi.register>) => withSession(() => financeApi.register(...args)),
  allocate: (...args: Parameters<typeof financeApi.allocate>) => withSession(() => financeApi.allocate(...args)),
  reverse: (...args: Parameters<typeof financeApi.reverse>) => withSession(() => financeApi.reverse(...args)),
  previewImport: (...args: Parameters<typeof financeApi.previewImport>) => withSession(() => financeApi.previewImport(...args)),
  confirmImport: (id: string) => withSession(() => financeApi.confirmImport(id)),
  getImport: (id: string) => withSession(() => financeApi.getImport(id)),
}
export const flowLabels: Record<FinanceDirection, string> = {
  RECEIPT: '收款', PAYMENT: '付款', CUSTOMER_REFUND: '客户退款（付出）', SUPPLIER_REFUND: '供应商退款（收回）',
}
export function directionForInvoice(bill: Pick<InvoiceBalance, 'direction' | 'credit'>): FinanceDirection {
  if (bill.direction === 'SALES') return bill.credit ? 'CUSTOMER_REFUND' : 'RECEIPT'
  return bill.credit ? 'SUPPLIER_REFUND' : 'PAYMENT'
}
export function billLabel(bill: Pick<InvoiceBalance, 'direction' | 'credit'>) {
  return (bill.direction === 'SALES' ? '销售' : '采购') + (bill.credit ? '红字发票' : '发票')
}
export function isRefund(direction: FinanceDirection) {
  return direction === 'CUSTOMER_REFUND' || direction === 'SUPPLIER_REFUND'
}
// Keep the 14-digit integer and the two decimal places exact, including at the upper limit.
export function cents(value: string) {
  if (!/^\d{1,14}(\.\d{1,2})?$/.test(value)) return null
  const [whole, fraction = ''] = value.split('.')
  return BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'))
}
export function decimalAmount(value: bigint) {
  return (value / 100n).toString()+'.'+(value % 100n).toString().padStart(2,'0')
}
export function bankImportTotals(rows: BankImportBatch['rows']) {
  const totals = new Map<string,{status:'NEW'|'IMPORTED'; currency:string; incoming:bigint; outgoing:bigint}>()
  for (const {status,input} of rows) {
    if (status !== 'NEW' && status !== 'IMPORTED') continue
    const value = cents(input.amount)
    if (value === null) continue
    const currency = input.currency.trim().toUpperCase(), key = status+'/'+currency
    const sum = totals.get(key) ?? {status,currency,incoming:0n,outgoing:0n}
    if (input.direction === 'RECEIPT' || input.direction === 'SUPPLIER_REFUND') sum.incoming += value
    else if (input.direction === 'PAYMENT' || input.direction === 'CUSTOMER_REFUND') sum.outgoing += value
    totals.set(key,sum)
  }
  return [...totals.values()]
}
export function settlementLabel(allocated: string, remaining: string) {
  if (cents(remaining) === 0n) return '已核销'
  return cents(allocated) === 0n ? '待核销' : '部分核销'
}
