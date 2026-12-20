<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, type Directive } from 'vue'
import { fillParagraph, imagePath, plain, runsOf, saveNote, type Block, type DocumentInfo, type TextBlock } from './richNote'
import RichNoteView from './RichNoteView.vue'

const emit = defineEmits<{ modified: [] }>()
const props = defineProps<{ label: string; disabled: boolean; initial?: Block[] | null; content?: string; id?: string }>()
const paragraph = (text = ''): TextBlock => ({ type: 'paragraph', runs: text ? [{ text }] : [] })
let seq = 0
const keyed = (block: Block) => ({ ...block, key: ++seq })
const blocks = ref((props.initial?.length ? JSON.parse(JSON.stringify(props.initial)) as Block[] : [paragraph(props.content)]).map(keyed))
const active = ref(0)
const current = computed(() => blocks.value[active.value])
const root = ref<HTMLElement>()
const picker = ref<HTMLInputElement>()
const preview = ref(false)
const error = ref('')
const size = computed(() => blocks.value.map(plain).join('\n').length)
const uploads = computed(() => blocks.value.flatMap(b => b.type === 'image' && b.upload ? [b.upload] : []))
const marks = { bold: '加粗', italic: '斜体', underline: '下划线' }
const vParagraph: Directive<HTMLElement, TextBlock> = { mounted: (el, binding) => fillParagraph(el, binding.value.runs) }
const textElement = () => root.value?.querySelector<HTMLElement>('[data-key="' + current.value?.key + '"] .prose')
let savedRange: Range | null = null

function select(i: number) {
  if (active.value !== i) savedRange = null
  active.value = i
}
function remember() {
  const selection = window.getSelection()
  if (!selection?.rangeCount) return
  const range = selection.getRangeAt(0)
  if (textElement()?.contains(range.commonAncestorContainer)) savedRange = range.cloneRange()
}
function sync(el: HTMLElement, b: TextBlock) {
  emit('modified')
  b.runs = el.textContent ? runsOf(el) : []
  remember()
}
function format(command: string) {
  const el = textElement()
  const b = current.value
  if (!el || !('runs' in b)) return
  const range = savedRange
  el.focus()
  if (range && el.contains(range.commonAncestorContainer)) {
    const selection = window.getSelection()
    selection?.removeAllRanges()
    selection?.addRange(range)
  }
  document.execCommand(command)
  sync(el, b)
}
async function focus(i: number) {
  select(i)
  await nextTick()
  const target = root.value?.querySelector<HTMLElement>('[data-key="' + current.value?.key + '"] :is(.prose,textarea,input)')
  target?.focus()
}
function insert(parts: Block[]) {
  if (props.disabled || !parts.length) return
  if (blocks.value.length + parts.length + 1 > 200) { error.value = '最多 200 个内容块'; return }
  error.value = ''
  const b = current.value
  const el = textElement()
  const range = savedRange
  let i = active.value + 1
  let tail: TextBlock | undefined
  if (el && 'runs' in b && range && el.contains(range.commonAncestorContainer)) {
    const left = document.createRange()
    left.selectNodeContents(el)
    left.setEnd(range.startContainer, range.startOffset)
    const right = document.createRange()
    right.selectNodeContents(el)
    right.setStart(range.endContainer, range.endOffset)
    if (parts[0].type === 'code' && !range.collapsed) parts[0].text = range.toString()
    const before = runsOf(left.cloneContents())
    tail = { type: 'paragraph', runs: runsOf(right.cloneContents()) }
    if (before.length) {
      b.runs = before
      fillParagraph(el, before)
    } else {
      blocks.value.splice(--i, 1)
    }
  } else if ('runs' in b && !plain(b)) {
    blocks.value.splice(--i, 1)
  }
  savedRange = null
  emit('modified')
  const more = parts.map(keyed)
  if (tail || (i === blocks.value.length && !('runs' in parts[parts.length - 1]))) more.push(keyed(tail || paragraph()))
  blocks.value.splice(i, 0, ...more)
  void focus(parts[0].type === 'image' ? Math.min(blocks.value.length - 1, i + parts.length) : i)
}
function addImages(files: File[]) {
  if (!files.length || props.disabled) return
  if (files.some(f => !['image/jpeg','image/png','image/webp'].includes(f.type) || !f.size)) {
    error.value = '请选择 PNG、JPEG 或 WebP 图片'
    return
  }
  const all = [...uploads.value, ...files]
  if (all.length > 32 || all.reduce((n,f) => n + f.size, 0) > 10 * 1024 * 1024) {
    error.value = '单次最多新增 32 张图片，合计不超过 10 MB'
    return
  }
  if (blocks.value.length + files.length + 1 > 200) { error.value = '最多 200 个内容块'; return }
  insert(files.map(upload => ({ type: 'image', fileId: '', text: '', upload, preview: URL.createObjectURL(upload) })))
}
function paste(event: ClipboardEvent) {
  if (props.disabled || preview.value) return
  if (!event.clipboardData) { event.preventDefault(); return }
  const files = Array.from(event.clipboardData.files)
  if (files.length) {
    event.preventDefault()
    remember()
    addImages(files)
    return
  }
  const el = event.target as HTMLElement
  const text = event.clipboardData.getData('text/plain')
  if (el.classList.contains('prose')) {
    event.preventDefault()
    remember()
    if (text.includes('\t') && text.trim().includes('\n')) {
      tableFrom(text)
      return
    }
    document.execCommand('insertText', false, text)
  } else if (el.dataset.cell && (text.includes('\t') || text.trim().includes('\n'))) {
    event.preventDefault()
    tableFrom(text, el.dataset.cell)
  }
}
function tableFrom(text: string, cell?: string) {
  if (text.length > 30000) { error.value = '表格内容超过 30000 字'; return }
  const matrix = text.replaceAll('\r','').replace(/\n$/, '').split('\n').map(line => line.split('\t'))
  const [r,c] = (cell || '0,0').split(',').map(Number)
  const width = Math.max(...matrix.map(row => row.length)) + c
  if (width > 16 || r + matrix.length > 100 || matrix.some(row => row.some(v => v.length > 2000))) {
    error.value = '表格最多 100 行、16 列，每格最多 2000 字'
    return
  }
  const b = current.value
  const rows = cell && b.type === 'table' ? b.rows : []
  while (rows.length < matrix.length + r) rows.push([])
  const columns = Math.max(rows[0].length, width)
  for (const row of rows) while (row.length < columns) row.push('')
  matrix.forEach((row,i) => row.forEach((v,j) => rows[r+i][c+j] = v))
  emit('modified')
  if (!cell) insert([{ type: 'table', rows }])
}
function removeCells(rows: string[][], index: number, column: boolean) {
  const cells = column ? rows.map(row => row[index]) : rows[index]
  if (cells.some(cell => cell.trim()) && !confirm(column ? '删除这列及其内容？' : '删除这行及其内容？')) return
  emit('modified')
  if (column) rows.forEach(row => row.splice(index, 1))
  else rows.splice(index, 1)
}
function dispose(b: Block) {
  if (b.type === 'image' && b.preview) URL.revokeObjectURL(b.preview)
}
function remove(i: number) {
  const b = blocks.value[i]
  if ((plain(b).trim() || b.type === 'image') && !confirm('从正文移除此内容块？已保存的图片仍保留在资料附件中。')) return
  emit('modified')
  dispose(b)
  blocks.value.splice(i, 1)
  if (!blocks.value.length) blocks.value.push(keyed(paragraph()))
  savedRange = null
  void focus(Math.min(i, blocks.value.length - 1))
}
function move(i: number, by: number) {
  emit('modified')
  blocks.value.splice(i + by, 0, ...blocks.value.splice(i, 1))
  select(i + by)
}
function indent(event: KeyboardEvent) {
  if (event.shiftKey) return
  event.preventDefault()
  const el = event.target as HTMLTextAreaElement
  el.setRangeText('  ', el.selectionStart, el.selectionEnd, 'end')
  el.dispatchEvent(new Event('input'))
}
function save(info: DocumentInfo, componentId?: string) {
  if (size.value > 30000) throw new Error('正文超过 30000 字，请缩短后重试')
  return saveNote(blocks.value, info, props.id, componentId)
}
onBeforeUnmount(() => blocks.value.forEach(dispose))
defineExpose({ save, hasContent: () => blocks.value.some(b => b.type === 'image' || b.type === 'table' || plain(b).trim()) })
</script>

<template>
  <section ref="root" class="rich" :aria-label="label" @paste="paste">
    <div class="rich-head">
      <strong>{{ label }}</strong>
      <small :class="{ over: size > 30000 }">{{ size }} / 30000</small>
      <button type="button" :disabled="disabled" @click="preview = !preview">{{ preview ? '继续编辑' : '预览' }}</button>
    </div>
    <fieldset v-show="!preview" :disabled="disabled">
      <div class="rich-tools" role="toolbar" aria-label="正文格式" @mousedown.prevent>
        <select v-if="'runs' in current" v-model="current.type" aria-label="段落样式" @mousedown.stop>
          <option value="paragraph">正文</option><option value="heading">标题</option><option value="quote">引用</option>
        </select>
        <button v-for="(title,command) in marks" :key="command" :class="command" type="button" :title="title"
          :aria-label="title" :disabled="!('runs' in current)" @click="format(command)">{{ command[0].toUpperCase() }}</button>
        <button type="button" @click="insert([paragraph()])">＋ 段落</button>
        <button type="button" @click="picker?.click()">图片</button>
        <button type="button" @click="insert([{ type:'code', language:'', text:'' }])">&lt;/&gt; 代码块</button>
        <button type="button" @click="insert([{ type:'table', rows:[['','',''],['','',''],['','','']] }])">表格</button>
      </div>
      <input ref="picker" hidden type="file" accept="image/jpeg,image/png,image/webp" multiple
        @change="e => { const el = e.target as HTMLInputElement; addImages(Array.from(el.files || [])); el.value = '' }">
      <div class="canvas" @drop.prevent>
        <div v-for="(b,i) in blocks" :key="b.key" :data-key="b.key" class="piece" :class="{ selected: active === i }"
          @focusin="select(i)" @mousedown="select(i)">
          <div v-if="'runs' in b" v-paragraph="b" class="prose" :class="b.type" role="textbox" aria-multiline="true"
            :contenteditable="!disabled" :aria-label="i ? label + '段落 ' + (i+1) : label"
            :data-hint="blocks.length === 1 ? '输入文字，或直接粘贴截图…' : '输入文字…'"
            @mouseup="remember" @keyup="remember" @input="sync($event.target as HTMLElement, b)" />
          <div v-else-if="b.type === 'image'" class="inline-image">
            <img :src="b.preview || imagePath(id || '', b.fileId)" :alt="b.text || '笔记图片'">
            <input v-model="b.text" aria-label="图片说明" maxlength="240" placeholder="添加图片说明（选填）">
          </div>
          <div v-else-if="b.type === 'code'" class="code-area">
            <input v-model="b.language" maxlength="32" aria-label="代码语言" placeholder="代码语言，例如 C++">
            <textarea v-model="b.text" aria-label="代码内容" spellcheck="false" wrap="off"
              :rows="Math.min(18, Math.max(4,b.text.split('\n').length + 1))" placeholder="粘贴代码…" @keydown.tab="indent" />
          </div>
          <div v-else-if="b.type === 'table'" class="matrix">
            <div class="matrix-scroll">
              <table><tbody>
                <tr v-for="(row,r) in b.rows" :key="r">
                  <td v-for="(_,c) in row" :key="c">
                    <textarea v-model="row[c]" :data-cell="r+','+c" maxlength="2000" :aria-label="(r+1)+'行'+(c+1)+'列'"
                      :placeholder="r ? '' : '表头 ' + (c+1)" :rows="Math.min(6,row[c].split('\n').length)" />
                  </td>
                  <td><button type="button" :disabled="b.rows.length === 1" :aria-label="'删除第'+(r+1)+'行'" @click="removeCells(b.rows,r,false)">− 行</button></td>
                </tr>
                <tr><td v-for="(_,c) in b.rows[0]" :key="c">
                  <button type="button" :disabled="b.rows[0].length === 1" :aria-label="'删除第'+(c+1)+'列'" @click="removeCells(b.rows,c,true)">− 列</button>
                </td></tr>
              </tbody></table>
            </div>
            <button type="button" :disabled="b.rows.length >= 100" @click="emit('modified'); b.rows.push(b.rows[0].map(() => ''))">＋ 行</button>
            <button type="button" :disabled="b.rows[0].length >= 16" @click="emit('modified'); b.rows.forEach(row => row.push(''))">＋ 列</button>
            <small>可粘贴电子表格单元格</small>
          </div>
          <div v-if="active === i && (blocks.length > 1 || !('runs' in b))" class="reorder" @mousedown.prevent>
            <button type="button" :disabled="!i" @click="move(i,-1)">↑ 上移</button>
            <button type="button" :disabled="i === blocks.length - 1" @click="move(i,1)">↓ 下移</button>
            <button type="button" @click="remove(i)">移除</button>
          </div>
        </div>
      </div>
    </fieldset>
    <RichNoteView v-if="preview" :blocks="blocks" :id="id" />
    <p v-if="error" role="alert">{{ error }} <button type="button" @click="error = ''">知道了</button></p>
  </section>
</template>
<style scoped>
.rich { min-width:0; max-width:100%; color:var(--ink) }
.rich fieldset { padding:0; margin:0; border:1px solid #ccd8ea; border-radius:12px; min-width:0 }
.rich fieldset:focus-within { border-color:#7b9eff; box-shadow:0 0 0 3px #285cf610 }
.rich-head,.rich-tools,.reorder { display:flex; align-items:center; gap:5px; flex-wrap:wrap }
.rich-head { margin-bottom:5px }
.rich small { color:var(--muted); font-weight:400 }
.rich small.over { color:#ac3214 }
.rich-head small { margin-left:auto }
.rich button,.rich .rich-tools select { padding:6px 9px; color:#2755b5; font-size:13px; background:transparent; border-radius:6px; white-space:nowrap; min-height:32px }
.rich button:hover:not(:disabled) { background:#e0ebff; filter:none }
.rich .rich-tools { padding:7px; background:#f3f7fe; border-radius:12px 12px 0 0; border-bottom:1px solid var(--line) }
.rich .rich-tools select { width:auto; border:1px solid var(--line); background:white; color:var(--ink) }
.rich-tools :is(.bold,.italic,.underline) { color:var(--ink); font-size:16px; width:32px; font-family:Georgia,serif }
.bold { font-weight:700 }
.italic { font-style:italic }
.underline { text-decoration:underline }
.canvas { padding:10px; min-height:135px }
.piece { border-radius:8px; padding:5px 6px; min-width:0 }
.piece.selected:focus-within { background:#f7faff }
.prose { white-space:pre-wrap; overflow-wrap:anywhere; min-height:40px; outline:none; padding:6px; line-height:1.7 }
.piece:only-child .prose { min-height:100px }
.prose:empty::before { content:attr(data-hint); color:#70819a; pointer-events:none; font-size:14px; font-weight:400 }
.heading { font-weight:bold; font-size:19px }
.quote { padding-left:14px; border-left:3px solid #81a2ed; color:#465b79 }
.reorder { justify-content:end; margin-top:4px }
.reorder button { font-size:12px; color:var(--muted) }
.inline-image { text-align:center }
.inline-image img { max-height:400px; max-width:100%; border-radius:8px }
.rich .inline-image input { text-align:center; border:none; background:transparent; font-size:13px; padding:4px }
.code-area { padding:9px; background:#16243b; border-radius:9px }
.rich .code-area :is(input,textarea) { border:0; background:transparent; padding:7px; color:#f3f7ff; font:14px/1.65 Consolas,monospace; tab-size:2 }
.rich .code-area input { color:#b9d7ff; border-bottom:1px solid #40506c; border-radius:0 }
.rich .code-area ::placeholder { color:#a2b2cc }
.matrix-scroll { overflow-x:auto }
.matrix table { width:100%; border-collapse:collapse }
.matrix td { padding:0; border:1px solid #cfdbed; min-width:98px; vertical-align:middle }
.matrix td:has(button) { text-align:center; min-width:48px; background:#f8faff }
.rich .matrix textarea { display:block; font-size:14px; padding:8px; border:none; border-radius:0; min-height:39px; resize:vertical }
.matrix tr:first-child textarea { background:#ebf2ff; font-weight:600 }
.matrix textarea:focus { outline-offset:-3px }
@media (max-width:600px) { .rich button { min-height:40px } .canvas { padding:4px } }
</style>
