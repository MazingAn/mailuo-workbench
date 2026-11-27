import { previewChatAttachment } from '../api/chat-attachments'
import { withSession } from './session'
export const readChatAttachment = (file: File) => withSession(() => {
  if (file.size === 0 || file.size > 10 * 1024 * 1024) throw new Error('请选择不超过10MB的文件')
  if (!/\.(pdf|docx|txt|md|csv|json|log)$/i.test(file.name)) throw new Error('支持PDF、DOCX、TXT、MD、CSV、JSON和LOG文件')
  return previewChatAttachment(file)
})
