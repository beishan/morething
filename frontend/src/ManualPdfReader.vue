<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { getDocument, GlobalWorkerOptions, type PDFDocumentProxy, type RenderTask } from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'

const props = defineProps<{ url: string; name: string }>()
const emit = defineEmits<{ close: [] }>()
const canvas = ref<HTMLCanvasElement | null>(null)
const viewport = ref<HTMLDivElement | null>(null)
const pageNumber = ref(1)
const pageCount = ref(0)
const zoom = ref(100)
const busy = ref(true)
const error = ref('')
const assets = `${import.meta.env.BASE_URL}pdf-assets/`

GlobalWorkerOptions.workerSrc = workerUrl
let loadingTask: ReturnType<typeof getDocument> | undefined
let document: PDFDocumentProxy | undefined
let renderTask: RenderTask | undefined
let closed = false

async function render() {
  const target = canvas.value
  if (!document || !target || closed) return
  busy.value = true
  error.value = ''
  try {
    const page = await document.getPage(pageNumber.value)
    if (closed) return
    const original = page.getViewport({ scale: 1 })
    const availableWidth = Math.max(1, (viewport.value?.clientWidth || 480) - 16)
    const scale = Math.min(availableWidth / original.width, 1.5) * zoom.value / 100
    const displayed = page.getViewport({ scale })
    const density = Math.min(window.devicePixelRatio || 1, 2, 4096 / Math.max(displayed.width, displayed.height))
    const rendered = page.getViewport({ scale: scale * density })
    target.width = Math.max(1, Math.ceil(rendered.width))
    target.height = Math.max(1, Math.ceil(rendered.height))
    target.style.width = `${displayed.width}px`
    target.style.height = `${displayed.height}px`
    renderTask = page.render({ canvas: target, viewport: rendered })
    await renderTask.promise
  } catch {
    if (!closed) error.value = '无法渲染这一页，可以下载原文件查看。'
  } finally {
    renderTask = undefined
    if (!closed) busy.value = false
  }
}

async function open() {
  try {
    loadingTask = getDocument({
      url: props.url,
      cMapUrl: `${assets}cmaps/`,
      cMapPacked: true,
      standardFontDataUrl: `${assets}standard_fonts/`,
      wasmUrl: `${assets}wasm/`,
      iccUrl: `${assets}iccs/`,
      enableXfa: false,
    })
    document = await loadingTask.promise
    if (closed) return
    pageCount.value = document.numPages
    await render()
  } catch {
    if (closed) return
    error.value = '无法打开 PDF。文件可能已加密、损坏，或当前账号无法访问。'
    busy.value = false
  }
}

function changePage(offset: number) {
  const next = pageNumber.value + offset
  if (busy.value || next < 1 || next > pageCount.value) return
  pageNumber.value = next
  void render()
}

function changeZoom(offset: number) {
  if (busy.value || !pageCount.value) return
  zoom.value = Math.min(200, Math.max(50, zoom.value + offset))
  void render()
}

onMounted(() => void open())
onBeforeUnmount(() => {
  closed = true
  renderTask?.cancel()
  void loadingTask?.destroy().catch(() => undefined)
})
</script>

<template>
  <div class="reader" :aria-label="name">
    <div class="controls">
      <button :disabled="busy || pageNumber <= 1" @click="changePage(-1)">上一页</button>
      <span v-if="pageCount" aria-live="polite">{{ pageNumber }} / {{ pageCount }}</span>
      <button :disabled="busy || pageNumber >= pageCount" @click="changePage(1)">下一页</button>
      <button aria-label="缩小" :disabled="busy || !pageCount || zoom <= 50" @click="changeZoom(-25)">−</button>
      <span>{{ zoom }}%</span>
      <button aria-label="放大" :disabled="busy || !pageCount || zoom >= 200" @click="changeZoom(25)">+</button>
      <a :href="url">下载 PDF</a>
      <button @click="emit('close')">关闭预览</button>
    </div>
    <p v-if="busy" role="status">正在读取 PDF</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <div ref="viewport" class="viewport" :aria-busy="busy">
      <canvas v-show="pageCount && !error" ref="canvas" :aria-label="`PDF 第 ${pageNumber} 页`" />
    </div>
  </div>
</template>

<style scoped>
.reader { margin-block: 1rem; min-width: 0; }
.controls { display: flex; flex-wrap: wrap; gap: .5rem; align-items: center; }
.viewport { overflow: auto; max-height: 72vh; margin-top: .5rem; background: #f3f6fa; }
canvas { display: block; margin: 0 auto; }
</style>
