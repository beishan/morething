import type { Line } from './datasheet'
import type { VisionPage } from './vision'
import type { ScanOptions } from './readDatasheet'
import { createReader } from './ocr'

export type SourceKind = 'pdf' | 'image' | 'text'

export async function sourceKind(file: File): Promise<SourceKind> {
  if (!file.size || file.size > 10 * 1024 * 1024) throw new Error('请选择非空文件，最大 10 MB')
  if (/\.(txt|md|json)$/i.test(file.name)) {
    if (file.size > 200000) throw new Error('文本文档不能超过 200 KB')
    return 'text'
  }
  const head = new Uint8Array(await file.slice(0, 12).arrayBuffer())
  const magic = Array.from(head, byte => byte.toString(16).padStart(2, '0')).join('')
  if (magic.startsWith('255044462d')) return 'pdf'
  if (magic.startsWith('89504e470d0a1a0a') || magic.startsWith('ffd8ff')
    || (magic.startsWith('52494646') && magic.endsWith('57454250'))) return 'image'
  throw new Error('仅支持 JPG、PNG、WebP、PDF、UTF-8 TXT、Markdown 或 JSON')
}

export async function readText(file: File) {
  try {
    const text = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer())
    if (!text.trim() || /[\x00-\x08\x0b\x0c\x0e-\x1f\x7f-\x9f]/.test(text)) throw new Error()
    return text
  } catch {
    throw new Error('请选择非空的 UTF-8 文本文件')
  }
}

export function textLines(text: string): Line[] {
  return text.split(/\r?\n/).map(line => line.trim()).filter(Boolean).slice(0, 5000)
    .map(line => ({ page: 1, text: line.slice(0, 500) }))
}

export async function readPhoto(file: File, options: ScanOptions, signal: AbortSignal): Promise<VisionPage> {
  const bitmap = await createImageBitmap(file)
  const canvas = document.createElement('canvas')
  const reader = createReader(options.language, signal)
  try {
    signal.throwIfAborted()
    const scale = Math.min(2, 2200 / Math.max(bitmap.width, bitmap.height))
    canvas.width = Math.max(1, Math.round(bitmap.width * scale))
    canvas.height = Math.max(1, Math.round(bitmap.height * scale))
    const context = canvas.getContext('2d')!
    context.fillStyle = 'white'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    const lines = options.mode === 'off' ? [] : await reader.read(canvas).catch(() => [])
    signal.throwIfAborted()
    // The optional model receives a rendered, metadata-free copy. Archive the original bytes.
    const image = await new Promise<Blob>((resolve, reject) =>
      canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('无法处理图片')), 'image/png'))
    return { image, page: 1, lines: lines.slice(0, 500).map(line => line.slice(0, 500)) }
  } finally {
    reader.close()
    bitmap.close()
    canvas.width = canvas.height = 0
  }
}
