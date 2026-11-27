import { ref, shallowRef } from 'vue'
import type { DirectorySnapshot } from '../api/contracts'
import { errorMessage } from '../api/workstation'
import { loadDirectory } from './directory'

export function useDirectory() {
  const snapshot = shallowRef<DirectorySnapshot | null>(null)
  const loading = ref(false)
  const error = ref('')

  async function refresh() {
    if (loading.value) return
    loading.value = true
    error.value = ''
    try { snapshot.value = await loadDirectory() }
    catch (failure) { error.value = errorMessage(failure) }
    finally { loading.value = false }
  }

  return { snapshot, loading, error, refresh }
}
