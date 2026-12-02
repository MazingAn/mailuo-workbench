<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { meetings } from '../../application/meetings'
import { viewer } from '../../application/session'
import { errorMessage } from '../../api/workstation'

const rows = ref<Awaited<ReturnType<typeof meetings.published>>>([])
const error = ref('')
let revision = 0, timer: ReturnType<typeof setInterval>
async function load() {
  const current = ++revision
  if (!viewer.value) return
  try {
    const result = await meetings.published()
    if (current === revision) { rows.value = result; error.value = '' }
  } catch (err) {
    if (current === revision) { rows.value = []; error.value = errorMessage(err) }
  }
}
function refreshVisible() { if (!document.hidden) void load() }
watch(() => viewer.value?.employeeId, () => { rows.value = []; error.value = ''; void load() }, {immediate:true})
onMounted(() => {
  document.addEventListener('visibilitychange', refreshVisible)
  timer = setInterval(refreshVisible, 60000)
})
onBeforeUnmount(() => {
  ++revision; clearInterval(timer); document.removeEventListener('visibilitychange', refreshVisible)
})
</script>
<template>
  <section v-if="rows.length || error" aria-label="已发布给我的会议纪要" class="published-minutes">
    <h2>已发布给我的会议纪要</h2>
    <p v-if="error" role="status">{{error}} <button type="button" @click="load">重试</button></p>
    <RouterLink v-for="row in rows" :key="row.meetingId" :to="{name:'meeting-detail',params:{id:row.meetingId}}">
      <strong>{{row.topic}}</strong><span v-if="row.myTasks">派给我 {{row.myTasks}} 项</span>
      <small>{{row.summary}}</small>
    </RouterLink>
  </section>
</template>
<style scoped>
.published-minutes{padding-bottom:12px;margin-bottom:16px;border-bottom:1px solid var(--mw-line)}
h2{font-size:15px;margin:0 0 4px}a{display:flex;align-items:baseline;gap:10px;padding:5px 0;color:var(--mw-ink);text-decoration:none}
a:hover strong{text-decoration:underline}strong{font-size:14px}span,small{font-size:12px;color:var(--mw-secondary)}
span{flex:none}small{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;flex:1;min-width:0}
@media(max-width:800px){a{flex-wrap:wrap}small{flex-basis:100%}}
</style>
