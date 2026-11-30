import type { BankImportRow } from '../api/finance'
import { parseCsv, readCsvText } from './csv'

export type BankField = Exclude<keyof BankImportRow, 'rowNumber'>
export type SourceField = BankField | 'income' | 'expense'
export interface SourceCell { text: string; numberFormat?: string; issue?: string }
export interface SourceRow { line: number; cells: (SourceCell | undefined)[] }
export interface BankWorkbook { sheets: string[]; readSheet: (name: string) => SourceRow[] }
export type ColumnMap = Record<SourceField, number | undefined>
export const bankFields: { key: SourceField; label: string; names: string[] }[] = [
  {key:'bookedOn',label:'记账日期',names:['记账日期','交易日期','入账日期','到账日期','交易时间','bookedOn']},
  {key:'reference',label:'银行流水号',names:['银行流水号','交易流水号','流水号','凭证流水号','reference']},
  {key:'counterparty',label:'交易对方',names:['交易对方','对方户名','对方名称','交易对手名称','counterparty']},
  {key:'direction',label:'收付方向',names:['收付方向','收支方向','业务方向','交易方向','direction']},
  {key:'currency',label:'币种',names:['币种','货币','货币代码','currency']},
  {key:'amount',label:'流水金额',names:['流水金额','交易金额','金额','amount']},
  {key:'income',label:'收入金额',names:['收入金额','入账金额','收入','收款金额','存入金额','income']},
  {key:'expense',label:'支出金额',names:['支出金额','出账金额','支出','付款金额','转出金额','expense']},
  {key:'notes',label:'备注',names:['备注','摘要','交易摘要','用途','notes']},
]
export async function readBankFile(file: File): Promise<BankWorkbook> {
  if (!file.size || file.size > 8 * 1024 * 1024) throw new Error('请选择 8 MB 以内的非空银行流水文件')
  if (/\.xlsx$/i.test(file.name)) return (await import('./bank-xlsx')).openBankWorkbook(await file.arrayBuffer())
  if (!/\.csv$/i.test(file.name)) throw new Error('请选择 Excel 工作簿（.xlsx）或 CSV 文件')
  const rows = parseCsv(await readCsvText(file)).map(row => ({line:row.line,cells:row.values.map(text => ({text}))}))
  return { sheets:['CSV'], readSheet:() => rows }
}
function headerKey(value: string) { return value.normalize('NFKC').trim().toLowerCase() }
export function inferColumns(row: SourceRow): ColumnMap {
  const keys = row.cells.map(cell => headerKey(cell?.text ?? ''))
  return Object.fromEntries(bankFields.map(field => {
    const aliases = field.names.map(headerKey)
    const indexes = keys.flatMap((value,i) => aliases.includes(value) ? [i] : [])
    return [field.key, indexes.length === 1 ? indexes[0] : undefined]
  })) as ColumnMap
}
export function inferHeader(rows: SourceRow[]) {
  let best = 0, count = 0
  rows.slice(0,30).forEach((row,i) => {
    const matched = Object.values(inferColumns(row)).filter(n => n !== undefined).length
    if (matched > count) { best = i; count = matched }
  })
  return best
}
const directions: Record<string, string> = {
  '收款':'RECEIPT','RECEIPT':'RECEIPT','付款':'PAYMENT','PAYMENT':'PAYMENT',
  '客户退款':'CUSTOMER_REFUND','向客户退款':'CUSTOMER_REFUND','客户退款(付出)':'CUSTOMER_REFUND','CUSTOMER_REFUND':'CUSTOMER_REFUND',
  '供应商退款':'SUPPLIER_REFUND','收到供应商退款':'SUPPLIER_REFUND','供应商退款(收回)':'SUPPLIER_REFUND','SUPPLIER_REFUND':'SUPPLIER_REFUND',
}
function dateText(value: string) {
  const parts = /^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?:[ T](?:[01]\d|2[0-3]):[0-5]\d(?::[0-5]\d(?:\.\d{1,9})?)?)?$/.exec(value)
    ?? /^(\d{4})(\d{2})(\d{2})$/.exec(value)
  if (!parts) return value
  return parts[1] + '-' + parts[2].padStart(2,'0') + '-' + parts[3].padStart(2,'0')
}
function referenceText(cell: SourceCell) {
  if (cell.numberFormat === undefined) return cell.text
  if (!/^\d{1,15}$/.test(cell.text)) throw new Error('数字流水号超过 Excel 的有效精度或含小数，请从原始凭证提供文本流水号')
  if (/^0{1,128}$/.test(cell.numberFormat)) return cell.text.padStart(cell.numberFormat.length,'0')
  if (!['General','@',''].includes(cell.numberFormat)) throw new Error('该数字流水号含特殊显示格式，请使用保留原编号的文本列')
  return cell.text
}
export interface SplitDirections { income: string; expense: string }
function exactAmount(value: string) {
  return /^\d{1,3}(,\d{3})+(\.\d{1,2})?$/.test(value) ? value.replaceAll(',','') : value
}
function splitAmount(incomeText: string, expenseText: string) {
  const income = exactAmount(incomeText), expense = exactAmount(expenseText)
  for (const value of [income,expense]) {
    if (value && !/^\d{1,14}(\.\d{1,2})?$/.test(value)) throw new Error('收支分列金额应为非负数，最多 14 位整数、两位小数')
  }
  const hasIncome = /[1-9]/.test(income), hasExpense = /[1-9]/.test(expense)
  if (hasIncome === hasExpense) throw new Error(hasIncome?'收入与支出不能同时有金额':'收入与支出都为空或零')
  return {side:hasIncome?'income' as const:'expense' as const, amount:hasIncome?income:expense}
}
export function projectBankRows(rows: SourceRow[], columns: ColumnMap, split?: SplitDirections) {
  const result: BankImportRow[] = [], issues: {line:number;message:string}[] = []
  for (const row of rows) {
    const read = (key: SourceField) => {
      const column = columns[key], cell = column === undefined ? undefined : row.cells[column]
      if (!cell) return ''
      if (cell.issue) throw new Error(bankFields.find(f=>f.key===key)!.label+'：'+cell.issue)
      return key === 'reference' ? referenceText(cell).trim() : cell.text.trim()
    }
    try {
      const dir = read('direction').normalize('NFKC').toUpperCase()
      let direction = Object.hasOwn(directions,dir) ? directions[dir] : dir
      let amount: string
      if (split) {
        const value = splitAmount(read('income'),read('expense'))
        amount = value.amount
        if (columns.direction === undefined) direction = split[value.side]
        const allowed = value.side === 'income' ? ['RECEIPT','SUPPLIER_REFUND'] : ['PAYMENT','CUSTOMER_REFUND']
        if (!allowed.includes(direction)) throw new Error('该行的收付/退款方向与实际收支金额列不一致或不明确')
      } else amount = exactAmount(read('amount'))
      const currency = read('currency').toUpperCase()
      result.push({rowNumber:row.line, reference:read('reference'), counterparty:read('counterparty'),
        direction, bookedOn:dateText(read('bookedOn')),
        currency:currency === '人民币' || currency === 'RMB' ? 'CNY' : currency,
        amount,
        notes:read('notes') || null})
    } catch (failure) { issues.push({line:row.line,message:failure instanceof Error?failure.message:'单元格无法读取'}) }
  }
  return {rows:result, issues}
}
