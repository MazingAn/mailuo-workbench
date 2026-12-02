import { officeChatApi, type OfficeChatBinding } from '../api/office-chat'
import type { OfficeDetails } from '../api/office-requests'
import { submitOfficeRequest } from './office-requests'
import { withSession } from './session'

export const readOfficeChat = (binding: OfficeChatBinding) => withSession(() => officeChatApi.review(binding))
export function submitOfficeChat(binding: OfficeChatBinding, requestKey: string, details: OfficeDetails, file?: File) {
  return submitOfficeRequest(requestKey, details, file,
    (_key, checked, receipt) => officeChatApi.submit(binding, checked, receipt))
}
