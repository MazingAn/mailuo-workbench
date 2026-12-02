import { readonly, shallowRef } from 'vue'
import type { Viewer } from '../api/contracts'
import { WorkstationError, workstation } from '../api/workstation'
import { stopSpeechPlayback } from './speech-playback'

const activeViewer = shallowRef<Viewer | null>(null)
let revision = 0

export const viewer = readonly(activeViewer)

export async function signIn(username: string, password: string) {
  const request = ++revision
  const account = await workstation.signIn(username.trim(), password)
  if (revision === request) activeViewer.value = account
}

export async function restoreSession() {
  const request = revision
  try {
    const account = await workstation.viewer()
    if (revision === request) activeViewer.value = account
  } catch (error) {
    if (!(error instanceof WorkstationError && error.status === 401)) throw error
  }
}

export async function refreshSession() {
  const request = revision
  if (!activeViewer.value) return
  const account = await withSession(() => workstation.viewer())
  // /me is also the workstation connection check. Keep consumers stable when the snapshot is identical.
  if (request === revision && activeViewer.value && JSON.stringify(activeViewer.value) !== JSON.stringify(account)) {
    activeViewer.value = account
  }
}

export async function signOut() {
  // 保持会话有效直到取消请求发出，避免先退出导致服务器任务无法停止。
  await stopSpeechPlayback().catch(()=>{})
  ++revision
  activeViewer.value = null
  await workstation.signOut()
}

export async function withSession<T>(operation: () => Promise<T>): Promise<T> {
  const request = revision
  try {
    const data = await operation()
    if (request !== revision) throw new WorkstationError(401, '登录会话已切换')
    return data
  } catch (error) {
    if (request === revision && error instanceof WorkstationError && error.status === 401) {
      ++revision
      activeViewer.value = null
    }
    throw error
  }
}
