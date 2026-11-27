import { parseCsv, readCsvText } from './csv'
import type { CustomerImportRow, CustomerType } from '../api/crm'

function columns(type: CustomerType) {
  return type === 'PERSON'
    ? ['姓名', '客户编号', '归口企业', '电话', '邮箱', '备注']
    : ['企业名称', '客户编号', '别称', '电话', '邮箱', '备注']
}

interface CsvRow { line: number; values: string[] }


export async function readCustomerCsv(file: File, type: CustomerType): Promise<CustomerImportRow[]> {
  if (!/\.csv$/i.test(file.name) || file.size > 512 * 1024)
    throw new Error('请选择不超过 512 KB 的 CSV 文件')
  const text = await readCsvText(file)
  const [first, ...rows] = parseCsv(text)
  const allowed = columns(type)
  const header = first?.values ?? []
  if (!header.includes(allowed[0]) || header.some(key => !allowed.includes(key)) || new Set(header).size !== header.length)
    throw new Error('CSV 列名与当前客户类型不符，请使用本页模板')
  if (!rows.length || rows.length > 200) throw new Error('每次导入 1 至 200 条客户资料')
  return rows.map(row => {
    if (row.values.length > header.length) throw new Error('第 ' + row.line + ' 行的列数超出表头')
    const get = (key: string) => row.values[header.indexOf(key)] || null
    return {
      line: row.line, id: get('客户编号'), name: get(allowed[0]) ?? '', company: get('归口企业'),
      phone: get('电话'), email: get('邮箱'), notes: get('备注'),
      aliases: get('别称')?.split(/[|｜]/).map(alias => alias.trim()).filter(Boolean) ?? [],
    }
  })
}

export function downloadCustomerTemplate(type: CustomerType) {
  const csv = new Blob(['\uFEFF', columns(type).join(','), '\r\n'], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(csv)
  const link = document.createElement('a')
  link.href = url
  link.download = type === 'PERSON' ? '自然人客户导入模板.csv' : '企业客户导入模板.csv'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
