import type { PDFPageProxy } from 'pdfjs-dist'
import type { Worker } from 'tesseract.js'

// Long, straight table rules otherwise join digits to the border of the cell.
function clearRules(canvas: HTMLCanvasElement) {
  const context = canvas.getContext('2d')!
  const { width, height } = canvas
  const image = context.getImageData(0, 0, width, height)
  const pixels = image.data
  const mask = new Uint8Array(width * height)
  function mark(origin: number, stride: number, size: number, min: number) {
    let start = 0
    for (let i = 0; i <= size; i++) {
      if (i < size && pixels[4 * (origin + stride * i) + 1] < 180) continue
      if (i - start >= min) {
        for (let j = start; j < i; j++) mask[origin + stride * j] = 1
      }
      start = i + 1
    }
  }
  for (let y = 0; y < height; y++) mark(y * width, 1, width, width * 0.06)
  for (let x = 0; x < width; x++) mark(x, width, height, height * 0.035)
  for (let i = 0; i < mask.length; i++) {
    if (mask[i] || pixels[4 * i + 1] > 190) pixels[4 * i] = pixels[4 * i + 1] = pixels[4 * i + 2] = 255
  }
  context.putImageData(image, 0, 0)
}

export function createReader(language: 'eng' | 'chi_sim' | 'eng+chi_sim', signal: AbortSignal) {
  let worker: Worker | undefined
  let closed = false

  function close() {
    closed = true
    signal.removeEventListener('abort', close)
    void worker?.terminate()
    worker = undefined
  }
  signal.addEventListener('abort', close, { once: true })

  async function start() {
    const { createWorker, OEM } = await import('tesseract.js')
    signal.throwIfAborted()
    const root = new URL(import.meta.env.BASE_URL + 'ocr/', location.origin).href
    const instance = await createWorker(language, OEM.LSTM_ONLY, {
      workerPath: root + 'worker.min.js', corePath: root, langPath: root,
      workerBlobURL: false, cacheMethod: 'none', errorHandler: () => undefined,
    })
    if (closed) {
      await instance.terminate()
      throw new Error('已取消')
    }
    return instance
  }

  async function recognize(page: PDFPageProxy | HTMLCanvasElement) {
    worker ??= await start()
    if (page instanceof HTMLCanvasElement) {
      const { data } = await worker.recognize(page)
      return data.text.split(/\r?\n/).map(line => line.trim()).filter(Boolean)
    }
    const original = page.getViewport({ scale: 1 })
    const scale = Math.min(3.5, 3000 / Math.max(original.width, original.height))
    const viewport = page.getViewport({ scale })
    const canvas = document.createElement('canvas')
    canvas.width = Math.ceil(viewport.width)
    canvas.height = Math.ceil(viewport.height)
    try {
      await page.render({ canvas, viewport }).promise
      signal.throwIfAborted()
      clearRules(canvas)
      const { data } = await worker.recognize(canvas, {}, { blocks: true })
      // Cells in different OCR blocks can belong to the same table row.
      const words = (data.blocks ?? []).flatMap(b => b.paragraphs.flatMap(p => p.lines.flatMap(l => l.words)))
        .map(w => ({ x: w.bbox.x0, y: (w.bbox.y0 + w.bbox.y1) / 2, text: w.text }))
        .sort((a, b) => a.y - b.y)
      const rows: { y: number; cells: typeof words }[] = []
      for (const word of words) {
        const last = rows.at(-1)
        if (!last || word.y - last.y > 5 * scale) rows.push({ y: word.y, cells: [word] })
        else last.cells.push(word)
      }
      return rows.map(r => r.cells.sort((a, b) => a.x - b.x).map(c => c.text).join(' '))
    } finally {
      canvas.width = canvas.height = 0
    }
  }

  async function read(page: PDFPageProxy | HTMLCanvasElement) {
    signal.throwIfAborted()
    let timer: number | undefined
    let cancel: () => void = () => undefined
    const interrupted = new Promise<never>((_, reject) => {
      cancel = () => reject(new Error('OCR 中断'))
      signal.addEventListener('abort', cancel, { once: true })
      timer = window.setTimeout(cancel, 90000)
    })
    try {
      return await Promise.race([recognize(page), interrupted])
    } catch (error) {
      close()
      throw error
    } finally {
      window.clearTimeout(timer)
      signal.removeEventListener('abort', cancel)
    }
  }
  return { read, close }
}
