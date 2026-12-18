import { getDocument, GlobalWorkerOptions } from 'pdfjs-dist'
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import type { Line } from './datasheet'

export async function readDatasheet(file: File, signal: AbortSignal, progress: (message: string) => void) {
  if (!file.size || file.size > 10 * 1024 * 1024 || await file.slice(0, 5).text() !== '%PDF-') {
    throw new Error('请选择不超过 10 MB 的 PDF 文件')
  }
  const assets = import.meta.env.BASE_URL + 'pdf-assets/'
  GlobalWorkerOptions.workerSrc = workerUrl
  const task = getDocument({
    data: await file.arrayBuffer(), cMapUrl: assets + 'cmaps/', cMapPacked: true,
    standardFontDataUrl: assets + 'standard_fonts/', wasmUrl: assets + 'wasm/', enableXfa: false,
  })
  const stop = () => { void task.destroy().catch(() => undefined) }
  signal.addEventListener('abort', stop, { once: true })
  const lines: Line[] = []
  try {
    signal.throwIfAborted()
    const pdf = await task.promise
    const count = Math.min(pdf.numPages, 100)
    for (let i = 1; i <= count; i++) {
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
      for (const [, row] of [...rows].sort(([a], [b]) => b - a)) {
        const text = row.sort((a, b) => a.x - b.x).map(c => c.text).join(' ').trim().replace(/\s+/g, ' ')
        lines.push({ page: i, text: text.slice(0, 500) })
        if (lines.length === 5000) return { lines, truncated: true }
      }
      page.cleanup()
    }
    return { lines, truncated: count < pdf.numPages }
  } catch {
    throw new Error('无法解析 PDF，请检查文件是否损坏或加密')
  } finally {
    signal.removeEventListener('abort', stop)
    if (!signal.aborted) stop()
  }
}
