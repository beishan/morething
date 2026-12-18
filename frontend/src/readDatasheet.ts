import { getDocument, GlobalWorkerOptions } from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import type { Line } from './datasheet'
import { createReader } from './ocr'

export interface ScanOptions {
  mode: 'auto' | 'force' | 'off'
  language: 'eng' | 'chi_sim' | 'eng+chi_sim'
  from?: number
  to?: number
}

export async function readDatasheet(file: File, signal: AbortSignal, progress: (message: string) => void,
  options: ScanOptions = { mode: 'auto', language: 'eng' }) {
  if (!file.size || file.size > 10 * 1024 * 1024 || await file.slice(0, 5).text() !== '%PDF-') {
    throw new Error('请选择不超过 10 MB 的 PDF 文件')
  }
  const assets = import.meta.env.BASE_URL + 'pdf-assets/'
  GlobalWorkerOptions.workerSrc = workerUrl
  const task = getDocument({
    data: await file.arrayBuffer(), cMapUrl: assets + 'cmaps/', cMapPacked: true,
    standardFontDataUrl: assets + 'standard_fonts/', wasmUrl: assets + 'wasm/', iccUrl: assets + 'iccs/', enableXfa: false,
  })
  const stop = () => { void task.destroy().catch(() => undefined) }
  signal.addEventListener('abort', stop, { once: true })
  const lines: Line[] = []
  const ocr = createReader(options.language, signal)
  const scanned: number[] = []
  const skipped: number[] = []
  let failed = false
  const result = (truncated: boolean) => ({ lines, truncated, scanned, skipped })
  try {
    signal.throwIfAborted()
    const pdf = await task.promise
    const first = options.from || 1
    const end = Math.min(options.to || pdf.numPages, pdf.numPages)
    if (!Number.isInteger(first) || !Number.isInteger(end) || first < 1 || first > end) throw new RangeError()
    const count = Math.min(end, first + 99)
    let attempts = 0
    for (let i = first; i <= count; i++) {
      progress('正在读取第 ' + i + ' / ' + count + ' 页')
      const page = await pdf.getPage(i)
      const content = await page.getTextContent()
      // Group fragments by baseline so separately drawn table cells remain on one line.
      const rows = new Map<number, { x: number; text: string }[]>()
      for (const item of content.items) {
        if (!('str' in item) || !item.str.trim()) continue
        const y = Math.round(item.transform[5])
        const key = [y, y - 1, y + 1].find(n => rows.has(n)) ?? y
        const row = rows.get(key) ?? []
        row.push({ x: item.transform[4], text: item.str })
        rows.set(key, row)
      }
      let texts = [...rows].sort(([a], [b]) => b - a).map(([, row]) =>
        row.sort((a, b) => a.x - b.x).map(c => c.text).join(' ').trim().replace(/\s+/g, ' '))
      if (options.mode === 'force' || (options.mode === 'auto' && texts.join('').length < 60)) {
        if (failed || attempts >= 20) skipped.push(i)
        else {
          attempts++
          progress('正在本机 OCR · 第 ' + i + ' / ' + count + ' 页')
          try {
            const recognized = await ocr.read(page)
            if (recognized.length) {
              texts = recognized
              scanned.push(i)
            } else skipped.push(i)
          } catch {
            signal.throwIfAborted()
            failed = true
            skipped.push(i)
          }
        }
      }
      for (const text of texts) {
        lines.push({ page: i, text: text.slice(0, 500) })
        if (lines.length === 5000) return result(true)
      }
      page.cleanup()
    }
    return result(count < end)
  } catch (error) {
    if (error instanceof RangeError) throw new Error('请检查起止页码是否在手册范围内')
    throw new Error('无法解析 PDF，请检查文件是否损坏或加密')
  } finally {
    ocr.close()
    signal.removeEventListener('abort', stop)
    if (!signal.aborted) stop()
  }
}

/** Render the unmodified image separately from the rule-cleared OCR canvas. */
export async function readVisionPage(file: File, number: number, language: ScanOptions['language'],
  signal: AbortSignal) {
  if (!Number.isInteger(number) || number < 1) throw new Error('请输入有效页码')
  const assets = import.meta.env.BASE_URL + 'pdf-assets/'
  GlobalWorkerOptions.workerSrc = workerUrl
  const task = getDocument({
    data: await file.arrayBuffer(), cMapUrl: assets + 'cmaps/', cMapPacked: true,
    standardFontDataUrl: assets + 'standard_fonts/', wasmUrl: assets + 'wasm/',
    iccUrl: assets + 'iccs/', enableXfa: false,
  })
  const stop = () => { void task.destroy().catch(() => undefined) }
  signal.addEventListener('abort', stop, { once: true })
  const ocr = createReader(language, signal)
  const canvas = document.createElement('canvas')
  try {
    signal.throwIfAborted()
    const pdf = await task.promise
    if (number > pdf.numPages) throw new Error('手册共 ' + pdf.numPages + ' 页，请修改页码')
    const page = await pdf.getPage(number)
    const { width, height } = page.getViewport({ scale: 1 })
    const viewport = page.getViewport({ scale: Math.min(3, 2400 / Math.max(width, height)) })
    canvas.width = Math.ceil(viewport.width)
    canvas.height = Math.ceil(viewport.height)
    await page.render({ canvas, viewport }).promise
    const image = await new Promise<Blob>((resolve, reject) =>
      canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('无法生成原图')), 'image/png'))
    canvas.width = canvas.height = 0
    // Image review is still useful when the OCR worker fails or finds no text.
    const lines = (await ocr.read(page).catch(() => [])).slice(0, 500).map(text => text.slice(0, 500))
    signal.throwIfAborted()
    return { image, lines, page: number }
  } finally {
    canvas.width = canvas.height = 0
    ocr.close()
    signal.removeEventListener('abort', stop)
    if (!signal.aborted) stop()
  }
}
