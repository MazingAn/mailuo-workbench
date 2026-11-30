import type { EmployeeImportRow, EmployeeImportResult, Organization } from '../api/contracts'
import { workstation } from '../api/workstation'
import { calendarDate } from './appointment-time'
import { emptyProfile, employmentLabels, genderLabels } from './employees'
import { parseCsv, readCsvText } from './csv'
import { withSession } from './session'

const columns = ['员工编号', '姓名', '归属部门', '性别', '在职状态', '工作电话', '工作邮箱', '入职日期', '专业特长', '标签', '备注']
export interface EmployeeImportFile { rows: EmployeeImportRow[]; results: EmployeeImportResult[] }
export async function readEmployeeCsv(file: File, departments: Organization[], defaultDepartment: string | null, allowUnassigned: boolean): Promise<EmployeeImportFile> {
  if (!/\.csv$/i.test(file.name)) throw new Error('请选择 CSV 文件，可先下载本页模板')
  const [first, ...data] = parseCsv(await readCsvText(file))
  const header = first?.values ?? []
  if (!header.includes('员工编号') || !header.includes('姓名') || header.some(value => !columns.includes(value)) || new Set(header).size !== header.length)
    throw new Error('列名不符，请保留员工编号和姓名，并使用本页模板的列名')
  if (!data.length) throw new Error('文件中没有员工资料')
  const ids = new Map<string, number>()
  for (const row of data) { const id = row.values[header.indexOf('员工编号')]?.trim() ?? ''; ids.set(id, (ids.get(id) ?? 0) + 1) }
  const rows: EmployeeImportRow[] = [], results: EmployeeImportResult[] = []
  for (const row of data) {
    const get = (key: string) => row.values[header.indexOf(key)]?.trim() || ''
    const id = get('员工编号'), displayName = get('姓名')
    try {
      if (row.values.length > header.length) throw new Error('列数超出表头')
      if (!id || !displayName) throw new Error('请填写员工编号和姓名')
      if (ids.get(id)! > 1) throw new Error('文件内员工编号重复')
      const department = get('归属部门')
      const matches = departments.filter(org => org.id === department || org.displayName === department)
      if (department && matches.length !== 1) throw new Error('归属部门不存在、名称重名或不在授权范围，请使用有权限的部门编号')
      const homeOrganizationId = department ? matches[0]!.id : defaultDepartment
      if (!homeOrganizationId && !allowUnassigned) throw new Error('请选择默认部门或在该行填写归属部门')
      const profile = emptyProfile()
      profile.homeOrganizationId = homeOrganizationId
      for (const [key, labels, field] of [['性别', genderLabels, 'gender'], ['在职状态', employmentLabels, 'employmentStatus']] as const) {
        const value = get(key)
        if (!value) continue
        const choice = Object.entries(labels).find(([code, label]) => value === label || value === code)?.[0]
        if (!choice) throw new Error(key + '选项无效')
        Object.assign(profile, { [field]: choice })
      }
      profile.hireDate = calendarDate(get('入职日期'), '入职日期')
      profile.workPhone = get('工作电话') || null
      profile.workEmail = get('工作邮箱') || null
      profile.notes = get('备注') || null
      profile.specialties = get('专业特长').split(/[|｜]/).filter(Boolean)
      profile.tags = get('标签').split(/[|｜]/).filter(Boolean)
      rows.push({ line: row.line, id, displayName, profile })
    } catch (error) {
      results.push({ line: row.line, id, displayName, status: 'ERROR', message: (error as Error).message })
    }
  }
  return { rows, results }
}

export const importEmployeeBatch = (rows: EmployeeImportRow[], commit: boolean) =>
  withSession(() => workstation.importEmployees(rows, commit))

export function downloadEmployeeTemplate() {
  const url = URL.createObjectURL(new Blob(['\uFEFF', columns.join(','), '\r\n'], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a'); link.href = url; link.download = '员工档案导入模板.csv'; link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
