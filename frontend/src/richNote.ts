import { csrfHeaders } from './auth'

export type Run = { text: string; bold?: boolean; italic?: boolean; underline?: boolean }
export type TextBlock = { type: 'paragraph' | 'heading' | 'quote'; runs: Run[] }
export type Block = TextBlock
  | { type: 'code'; language: string; text: string }
  | { type: 'image'; fileId: string; text: string; upload?: File; preview?: string }
  | { type: 'table'; rows: string[][] }

export function imagePath(id: string, fileId: string) {
  return '/api/v1/resources/' + encodeURIComponent(id) + '/files/' + encodeURIComponent(fileId)
}

export function plain(block: Block) {
  if ('runs' in block) return block.runs.map(r => r.text).join('')
  if (block.type === 'table') return block.rows.map(row => row.join('\t')).join('\n')
  return block.text
}

// Serialize only text and supported marks, never browser-generated HTML.
export function runsOf(root: Node) {
  const result: Run[] = []
  function visit(node: Node, marks: Omit<Run, 'text'>) {
    if (node.nodeType === Node.TEXT_NODE || node.nodeName === 'BR') {
      const text = node.nodeName === 'BR' ? '\n' : node.textContent || ''
      if (text) result.push({ ...marks, text })
      return
    }
    const tag = node.nodeName
    const style = node instanceof HTMLElement ? node.style : undefined
    const next = {
      bold: marks.bold || tag === 'B' || tag === 'STRONG' || style?.fontWeight === 'bold',
      italic: marks.italic || tag === 'I' || tag === 'EM' || style?.fontStyle === 'italic',
      underline: marks.underline || tag === 'U' || !!style?.textDecoration.includes('underline'),
    }
    if (node !== root && (tag === 'DIV' || tag === 'P') && node.previousSibling) result.push({ text: '\n' })
    for (const child of Array.from(node.childNodes)) visit(child, next)
  }
  visit(root, {})
  return result
}

export function fillParagraph(el: HTMLElement, runs: Run[]) {
  el.replaceChildren()
  for (const run of runs) {
    let node: Node = document.createTextNode(run.text)
    for (const tag of [run.bold && 'b', run.italic && 'i', run.underline && 'u']) {
      if (!tag) continue
      const wrap = document.createElement(tag)
      wrap.append(node)
      node = wrap
    }
    el.appendChild(node)
  }
}

export type DocumentInfo = { title: string; kind: string; model: string; sourceUrl: string }

export async function saveNote(blocks: Block[], info: DocumentInfo, id?: string, componentId?: string) {
  const body = new FormData()
  let uploads = 0
  const content = blocks.map(block => {
    if (block.type !== 'image' || !block.upload) return block
    body.append('images', block.upload, block.upload.name)
    return { type: 'image', text: block.text, fileId: 'new:' + uploads++ }
  })
  const data = { title: info.title, kind: info.kind, model: info.model, sourceUrl: info.sourceUrl, id, blocks: content }
  body.append('document', new Blob([JSON.stringify(data)], { type: 'application/json' }))
  const response = await fetch('/api/v1/resources/rich' + (!id && componentId ? '?componentId=' + componentId : ''), {
    method: 'POST', headers: await csrfHeaders(), body,
  })
  if (response.status === 413) throw new Error('本次新增图片总大小不能超过 10 MB')
  if (response.status === 415) throw new Error('图片格式不支持，请使用 PNG、JPEG 或 WebP')
  if (response.status === 400) throw new Error('请检查标题、正文长度、表格和来源链接')
  if (!response.ok) throw new Error('资料未确认保存，请检查连接后重试')
  return await response.json() as { id: string }
}
