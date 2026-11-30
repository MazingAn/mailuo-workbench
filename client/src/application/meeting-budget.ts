import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { MeetingBudget } from '../api/meetings'
import { errorMessage } from '../api/workstation'
import { meetings, meetingUsageRevision } from './meetings'
import { viewer } from './session'

export function useMeetingBudget() {
  const budget = ref<MeetingBudget>()
  const error = ref('')
  let revision = 0
  let timer: ReturnType<typeof setTimeout> | undefined
  let poll: ReturnType<typeof setInterval> | undefined
  async function refresh() {
    const ticket = ++revision
    if (!viewer.value) return
    try {
      const result = await meetings.budget()
      if (ticket === revision) { budget.value = result; error.value = '' }
    } catch (failure) {
      if (ticket === revision) error.value = errorMessage(failure)
    }
  }
  function schedule() {
    if (document.hidden || timer) return
    timer = setTimeout(() => { timer = undefined; void refresh() }, 350)
  }
  watch(meetingUsageRevision, schedule)
  watch(() => viewer.value?.employeeId, () => {
    budget.value = undefined; error.value = ''; void refresh()
  }, {immediate:true})
  onMounted(() => {
    poll = setInterval(schedule, 60000)
    document.addEventListener('visibilitychange', schedule)
    window.addEventListener('focus', schedule)
  })
  onBeforeUnmount(() => {
    revision++
    clearInterval(poll); clearTimeout(timer)
    document.removeEventListener('visibilitychange', schedule)
    window.removeEventListener('focus', schedule)
  })
  return { budget, error, refresh }
}
