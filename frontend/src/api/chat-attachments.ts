import { command } from './workstation'
import { intakeApi } from './contract-intake'
export interface ChatAttachment { filename: string; text: string; truncated: boolean }
export async function previewChatAttachment(file: File, project = false): Promise<ChatAttachment> {
  const id = crypto.randomUUID()
  try {
    await intakeApi.openAttachment(id)
    for (let offset = 0; offset < file.size; offset += 512 * 1024) await intakeApi.appendAttachment(id, await file.slice(offset, offset + 512 * 1024).arrayBuffer())
    return await command<ChatAttachment>('preview_chat_attachment', { filename: file.name, attachmentId: id, project })
  } finally { await intakeApi.closeAttachment(id).catch(() => {}) }
}
