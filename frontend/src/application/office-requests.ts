import { officeRequestApi, type OfficeDetails, type OfficeReceipt } from '../api/office-requests'
import { WorkstationError } from '../api/workstation'
import { viewer, withSession } from './session'

export const draftOfficeRequest = (source: string) => withSession(() => officeRequestApi.draft(source))

function readReceipt(file: File) {
  return new Promise<OfficeReceipt>((resolve, reject) => {
    const reader = new FileReader()
    reader.onerror = () => reject(new Error('无法读取凭据文件'))
    reader.onload = () => resolve({ filename: file.name, content: (reader.result as string).split(',')[1] })
    reader.readAsDataURL(file)
  })
}
export async function submitOfficeRequest(requestKey: string, details: OfficeDetails, file?: File,
    send: typeof officeRequestApi.submit = officeRequestApi.submit) {
  const employee = viewer.value?.employeeId
  const receipt = file ? await withSession(() => readReceipt(file)) : undefined
  if (!employee || viewer.value?.employeeId !== employee) throw new WorkstationError(401, '登录会话已切换')
  return withSession(() => send(requestKey, details, receipt))
}
export async function downloadOfficeReceipt(approvalId: string) {
  const receipt = await withSession(() => officeRequestApi.receipt(approvalId))
  const bytes = Uint8Array.from(atob(receipt.content), c => c.charCodeAt(0))
  const url = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }))
  const link = document.createElement('a')
  link.href = url
  link.download = receipt.filename
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
