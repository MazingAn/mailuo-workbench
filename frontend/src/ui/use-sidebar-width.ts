import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

const key = 'mailuo.sidebar-width'
const minimum = 220, maximum = 400
export function useSidebarWidth(defaultWidth: () => number = () => 224) {
  let saved:number | undefined
  try { const value = Number(localStorage.getItem(key)); if (Number.isFinite(value) && value >= minimum) saved = Math.min(maximum, value) } catch { /* Device settings may be unavailable. */ }
  const preferred = ref(saved), viewport = ref(window.innerWidth), dragging = ref(false)
  const maxWidth = computed(() => Math.max(minimum, Math.min(maximum, viewport.value - 560)))
  const width = computed(() => Math.max(minimum, Math.min(maxWidth.value, preferred.value ?? defaultWidth())))
  let pointer: number | undefined, origin = 0, startWidth = 0
  const clamp = (value: number) => Math.max(minimum, Math.min(maxWidth.value, value))
  function save() { try { if(preferred.value === undefined) localStorage.removeItem(key); else localStorage.setItem(key, String(preferred.value)) } catch { /* Keep the width for this session. */ } }
  function down(event: PointerEvent) {
    if (event.button !== 0) return
    event.preventDefault(); pointer = event.pointerId; origin = event.clientX; startWidth = width.value; dragging.value = true
    ;(event.currentTarget as HTMLElement).setPointerCapture(event.pointerId)
  }
  function move(event: PointerEvent) { if (dragging.value && event.pointerId === pointer) preferred.value = clamp(startWidth + event.clientX - origin) }
  function finish() { if (!dragging.value) return; dragging.value = false; pointer = undefined; save() }
  function keyboard(event: KeyboardEvent) {
    const values: Record<string, number> = { ArrowLeft: width.value - 10, ArrowRight: width.value + 10, Home: minimum, End: maxWidth.value }
    if (!(event.key in values)) return
    event.preventDefault(); preferred.value = clamp(values[event.key]!); save()
  }
  function reset() { preferred.value = undefined; save() }
  const resize = () => { viewport.value = window.innerWidth }
  onMounted(() => window.addEventListener('resize', resize))
  onBeforeUnmount(() => window.removeEventListener('resize', resize))
  return { width, minimum, maxWidth, dragging, viewport, down, move, finish, keyboard, reset }
}
