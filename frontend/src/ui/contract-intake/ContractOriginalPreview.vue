<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowUpRight, ChevronLeft, ChevronRight, CornerDownLeft, FileText, Maximize, Minus, Plus, X } from 'lucide-vue-next'
import { ElAlert, ElButton, ElInputNumber } from 'element-plus'
import { getDocument, GlobalWorkerOptions, PDFDataRangeTransport } from 'pdfjs-dist'
import type { PDFDocumentLoadingTask, PDFDocumentProxy, RenderTask } from 'pdfjs-dist'
import pdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import { prepareContractPdf, readContractPdfRange, readContractOcrPage } from '../../application/contract-intake'
import { locatePdfEvidence, locateOcrEvidence, type EvidenceBox } from './pdf-evidence'
import type { ContractOcrPage } from '../../api/contract-intake'
import { errorMessage } from '../../api/workstation'

const props = defineProps<{ draftId: string; page: number; overlay: boolean; quote?: string; extractionId?: string }>()
const emit = defineEmits<{ close: []; page: [page: number]; external: [page: number]; back: [] }>()
GlobalWorkerOptions.workerSrc = pdfWorker

const panel = ref<HTMLElement>()
const viewport = ref<HTMLElement>()
const canvas = ref<HTMLCanvasElement>()
const total = ref(0)
const pageControlVersion = ref(0)
const highlights = ref<EvidenceBox[]>([])
const matching = ref(false)
const paper = ref<HTMLElement>()
const zoom = ref(1)
const loading = ref(true)
const error = ref('')
let document: PDFDocumentProxy | undefined
let loadingTask: PDFDocumentLoadingTask | undefined
let renderTask: RenderTask | undefined
let resizeObserver: ResizeObserver | undefined
let renderRequest = 0
let disposed = false
const ocrPages = new Map<string, Promise<ContractOcrPage | null>>()
const positioningError = ref('')
function changePage(value: unknown) {
  if (typeof value === 'number' && Number.isInteger(value) && value >= 1 && value <= total.value) emit('page', value)
  else pageControlVersion.value++
}

class OriginalRanges extends PDFDataRangeTransport {
  private closed = false

  requestDataRange(begin: number, end: number) {
    void this.read(begin, end).catch(failure => {
      if (this.closed || disposed) return
      error.value = errorMessage(failure)
      loading.value = false
      void loadingTask?.destroy().catch(() => {})
    })
  }

  private async read(begin: number, end: number) {
    const bytes = new Uint8Array(end - begin)
    for (let offset = begin; offset < end && !this.closed; offset += 4 * 1024 * 1024) {
      const data = await readContractPdfRange(props.draftId, offset, Math.min(end, offset + 4 * 1024 * 1024))
      bytes.set(new Uint8Array(data), offset - begin)
    }
    if (!this.closed) this.onDataRange(begin, bytes)
  }

  abort() { this.closed = true }
}

async function renderPage() {
  if (!document || !canvas.value || !viewport.value || error.value) return
  const request = ++renderRequest
  matching.value = false
  positioningError.value = ''
  const previous = renderTask
  previous?.cancel()
  try {
    await previous?.promise.catch(() => {})
    const page = await document.getPage(Math.max(1, Math.min(props.page, document.numPages)))
    if (disposed || request !== renderRequest || !canvas.value || !viewport.value) return
    const padding = getComputedStyle(viewport.value)
    const width = Math.max(120, viewport.value.clientWidth - parseFloat(padding.paddingLeft) - parseFloat(padding.paddingRight))
    const base = page.getViewport({ scale: 1 })
    const layout = page.getViewport({ scale: width / base.width * zoom.value })
    const pixelRatio = Math.min(window.devicePixelRatio, 2)
    const target = canvas.value
    if (paper.value) paper.value.style.width = `${layout.width}px`
    highlights.value = []
    target.width = Math.ceil(layout.width * pixelRatio)
    target.height = Math.ceil(layout.height * pixelRatio)
    target.style.width = `${layout.width}px`
    target.style.height = `${layout.height}px`
    renderTask = page.render({ canvas: target, viewport: layout, transform: [pixelRatio, 0, 0, pixelRatio, 0, 0] })
    await renderTask.promise
    if (props.quote && !disposed && request === renderRequest) {
      matching.value = true
      try {
        const text = await page.getTextContent()
        if (!disposed && request === renderRequest) highlights.value = locatePdfEvidence(text.items, props.quote, value => layout.convertToViewportRectangle(value))
      } catch { /* OCR coordinates can still locate a scanned page. */ }
      try {
        if (!highlights.value.length && props.extractionId && !disposed && request === renderRequest) {
          const key = `${props.extractionId}:${page.pageNumber}`
          if (!ocrPages.has(key)) ocrPages.set(key, readContractOcrPage(props.extractionId, page.pageNumber, props.draftId).catch(failure => { ocrPages.delete(key); throw failure }))
          const geometry = await ocrPages.get(key)
          if (geometry && geometry.page === page.pageNumber && !disposed && request === renderRequest)
            highlights.value = locateOcrEvidence(geometry, props.quote, layout.width, layout.height)
        }
        if (highlights.value.length && request === renderRequest) {
          await nextTick()
          if (request === renderRequest) viewport.value?.scrollTo({ top: Math.max(0, highlights.value[0]!.top - 80), behavior: 'smooth' })
        }
      } catch (failure) {
        if (!disposed && request === renderRequest) positioningError.value = errorMessage(failure)
      }
      finally { if (request === renderRequest) matching.value = false }
    }
  } catch (failure) {
    if (!disposed && request === renderRequest && (failure as Error)?.name !== 'RenderingCancelledException') {
      error.value = '无法显示这一页，可用原件阅读器打开。'
    }
  }
}

async function open() {
  error.value = ''
  loading.value = true
  try {
    const length = await prepareContractPdf(props.draftId)
    if (disposed) return
    const first = new Uint8Array(await readContractPdfRange(props.draftId, 0, Math.min(length, 256 * 1024)))
    if (disposed) return
    loadingTask = getDocument({ range: new OriginalRanges(length, first), rangeChunkSize: 256 * 1024,
      disableStream: true, disableAutoFetch: true, isEvalSupported: false, useWasm: false, useSystemFonts: true })
    document = await loadingTask.promise
    if (disposed) return
    total.value = document.numPages
    if (props.page > total.value) emit('page', total.value)
    loading.value = false
    await nextTick()
    await renderPage()
  } catch (failure) {
    if (!disposed && !error.value) error.value = (failure as Error)?.name === 'PasswordException'
      ? '这份原件需要密码，请在原件阅读器中打开。' : errorMessage(failure)
  } finally { if (!disposed) loading.value = false }
}

watch(() => props.page, () => { viewport.value?.scrollTo(0, 0); void renderPage() })
watch([zoom, () => props.quote], renderPage)
watch(() => props.extractionId, () => { ocrPages.clear(); void renderPage() })
watch(() => props.overlay, active => { if (active) panel.value?.focus({ preventScroll: true }) })
function keepFocus(event: KeyboardEvent) {
  if (!props.overlay || !panel.value) return
  const controls = panel.value.querySelectorAll<HTMLElement>('button:not(:disabled),input:not(:disabled)')
  const first = controls[0]
  const last = controls[controls.length - 1]
  if (event.shiftKey && (window.document.activeElement === first || window.document.activeElement === panel.value)) {
    event.preventDefault()
    last?.focus()
  } else if (!event.shiftKey && window.document.activeElement === last) {
    event.preventDefault()
    first?.focus()
  }
}
onMounted(() => {
  if (props.overlay) panel.value?.focus({ preventScroll: true })
  resizeObserver = new ResizeObserver(() => { void renderPage() })
  if (viewport.value) resizeObserver.observe(viewport.value)
  void open()
})
onBeforeUnmount(() => {
  disposed = true
  resizeObserver?.disconnect()
  renderTask?.cancel()
  void loadingTask?.destroy().catch(() => {})
})
</script>

<template>
  <aside ref="panel" class="contract-original-panel" :role="overlay ? 'dialog' : 'complementary'"
    :aria-modal="overlay || undefined" aria-label="合同原件预览" tabindex="-1"
    @keydown.esc.stop="emit('close')" @keydown.tab="keepFocus">
    <header class="contract-original-heading">
      <div><FileText aria-hidden="true" /><strong>合同原件</strong></div>
      <div class="contract-original-actions">
        <ElButton text :icon="ArrowUpRight" size="small" aria-label="用原件阅读器打开" title="用原件阅读器打开" @click="emit('external', page)" />
        <ElButton text :icon="X" size="small" aria-label="关闭原件预览" title="关闭原件预览" @click="emit('close')" />
      </div>
    </header>
    <div class="contract-original-toolbar" aria-label="原件阅读工具">
      <div class="contract-original-page-control"><ElInputNumber :key="pageControlVersion" :model-value="page" :controls="false" :precision="0" :min="1" :max="total || undefined" size="small" aria-label="原件页码" :disabled="!total" @change="changePage" /><span>/ {{ total || '—' }} 页</span></div>
      <ElButton text size="small" aria-label="原件适合宽度" :icon="Maximize" @click="zoom = 1">适合宽度</ElButton>
      <div class="contract-original-actions">
        <ElButton text :icon="Minus" size="small" aria-label="缩小原件" :disabled="zoom <= .75" @click="zoom -= .25" />
        <ElButton text :icon="Plus" size="small" aria-label="放大原件" :disabled="zoom >= 2.5" @click="zoom += .25" />
        <ElButton text :icon="ChevronLeft" size="small" aria-label="上一页原件" :disabled="page <= 1" @click="emit('page', page - 1)" />
        <ElButton text :icon="ChevronRight" size="small" aria-label="下一页原件" :disabled="page >= total" @click="emit('page', page + 1)" />
      </div>
    </div>
    <div ref="viewport" class="contract-original-viewport">
      <p v-if="loading" class="contract-original-status" role="status">正在打开原件…</p>
      <ElAlert v-else-if="error" type="error" :title="error" :closable="false" show-icon />
      <div v-show="!loading && !error" ref="paper" class="contract-original-page">
        <canvas ref="canvas" role="img" :aria-label="`合同原件第 ${page} 页`" />
        <span v-for="(box, index) in highlights" :key="index" class="contract-original-highlight" :style="{ left: box.left + 'px', top: box.top + 'px', width: box.width + 'px', height: box.height + 'px', clipPath: box.clipPath }" aria-hidden="true" />
      </div>
    </div>
    <footer class="contract-original-context">
      <span role="status">{{ matching ? '正在定位原文，旧扫描页可能需要补识别…' : highlights.length ? '对应原文已高亮' : positioningError || (quote ? '已定位页码，未找到可高亮文字' : `已定位第 ${page} 页`) }}</span>
      <button type="button" @click="emit('back')">返回核对卡<CornerDownLeft aria-hidden="true" /></button>
    </footer>
  </aside>
</template>
<style scoped>
.contract-original-panel { display: grid; grid-template-rows: auto auto minmax(0,1fr) auto; min-width: 0; min-height: 0; background: var(--surface-canvas); border-left: 1px solid var(--line); overflow: hidden; outline: none; }
.contract-original-heading { display: flex; align-items: center; justify-content: space-between; min-height: 47px; padding: var(--space-2) 13px; border-bottom: 1px solid var(--line); font-size: 13px; }
.contract-original-heading > div { display: flex; align-items: center; gap: 6px; }
.contract-original-heading strong { font-weight: 500; }
.contract-original-toolbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: var(--space-1); padding: 6px 9px; color: var(--muted); font-size: 11px; border-bottom: 1px solid var(--line); }
.contract-original-page-control { display: flex; align-items: center; gap: 3px; }
.contract-original-page-control .el-input-number { width: 35px; }
.contract-original-toolbar :deep(.el-input__wrapper) { box-shadow: none; padding: 0 2px; background: transparent; }
.contract-original-actions { display: flex; align-items: center; gap: 1px; }
.contract-original-actions .el-button { padding: 3px var(--space-1); height: 24px; }
.contract-original-toolbar .el-button { font-size: 11px; }
.contract-original-actions .el-button + .el-button { margin-left: 0; }
.contract-original-viewport { overflow: auto; scrollbar-gutter: stable; padding: var(--space-4); background: var(--surface-quiet); }
.contract-original-page { position: relative; margin-inline: auto; background: white; box-shadow: 0 2px 9px #172d3a20; }
.contract-original-page canvas { display: block; background: white; }
.contract-original-highlight { position: absolute; pointer-events: none; background: #e6a64b40; border-bottom: 1px solid #b37831a0; }
.contract-original-status { margin: var(--space-5) 0; text-align: center; color: var(--muted); }
.contract-original-context { display: flex; align-items: center; justify-content: space-between; gap: 6px; padding: 11px var(--space-3); background: var(--surface-canvas); border-top: 1px solid var(--line); color: var(--muted); font-size: 11px; }
.contract-original-context button { display: inline-flex; align-items: center; gap: 5px; padding: 0; font-size: 11px; white-space: nowrap; }
.contract-original-context button svg { width: 12px; height: 12px; }
</style>
