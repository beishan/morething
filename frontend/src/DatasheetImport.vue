<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, provide, ref, shallowRef, watch } from 'vue'
import ArchiveMerge from './ArchiveMerge.vue'
import PhotoBatch from './PhotoBatch.vue'
const photos = ref<InstanceType<typeof PhotoBatch>>()
import { compareSpecs, type Decision, type Rules } from './merge'
import AutoVision from './AutoVision.vue'
import VisionOptions from './VisionSettings.vue'
import { organize, parseProduct, productPrompt, type ProductDraft } from './product'
import { readPhoto, readText, sourceKind, textLines, type SourceKind } from './productSource'
import { predictProduct, type VisionPlan, type VisionSettings } from './visionService'
import { choosePages } from './visionPages'
import VisionReview from './VisionReview.vue'
import { conflicts } from './visionReview'
import { limits, type VisionPage } from './vision'
import { csrfHeaders } from './auth'
import { requestKey } from './inventory'
import type { ScanOptions } from './readDatasheet'
import { assist, extract, instructions, mergeCandidates, type Line, type Sheet } from './datasheet'

const Reader = defineAsyncComponent(() => import('./ManualPdfReader.vue'))
const props = defineProps<{ target?: { id: string; name: string; model: string; packageType: string } }>()
const emit = defineEmits<{ close: []; saved: [id: string]; busy: [value: boolean] }>()
const sheet = ref<Sheet>()
const settings = ref<VisionSettings | null>()
const plan = ref<VisionPlan>()
const rules = shallowRef<Rules>()
const compareElectrical = computed(() => rules.value ? compareSpecs(rules.value) : undefined)
provide('compareElectrical', compareElectrical)
const draftIssues = computed(() => sheet.value?.parameters.map(p => conflicts(p, sheet.value!.parameters, compareElectrical.value)) ?? [])
const decision = ref<Decision | null>(null)
const matchNotice = ref('')
const comparison = ref<InstanceType<typeof ArchiveMerge>>()
const autoBusy = ref(false)

function updateDraft(result: Pick<Sheet, 'pins' | 'parameters'>) {
  if (sheet.value) Object.assign(sheet.value, result)
  checked.value = false
}
const repeated = computed(() => {
  const numbers = sheet.value?.pins.map(p => p.number.trim() && [p.packageType, p.number].filter(Boolean).join(' · ').trim().toUpperCase()).filter(Boolean) ?? []
  return [...new Set(numbers.filter((n, i) => numbers.indexOf(n) !== i))]
})
const title = ref('')
const name = ref('')
const status = ref('')
const error = ref('')
const checked = ref(false)
const saving = ref(false)
const parsing = ref(false)
const preview = ref(false)
const url = ref('')
const prompt = ref('')
const answer = ref('')
const scan = ref<ScanOptions>({ mode: 'auto', language: 'eng+chi_sim' })
const kind = ref<SourceKind>()
const photo = shallowRef<VisionPage>()
const originalText = ref('')
const pasted = ref('')
const prepared = ref('')
const manufacturer = ref('')
const category = ref('')
const specification = ref('')
const locked = computed(() => parsing.value || saving.value || autoBusy.value)
watch(locked, value => emit('busy', value))
const disabled = computed(() => locked.value || settings.value === undefined)
const stage = ref<1 | 2 | 3>(1)
const fieldsPanel = ref<HTMLFieldSetElement>()
function step(next: 1 | 2 | 3) {
  checked.value = false
  stage.value = next
  void nextTick(() => root.value?.scrollIntoView({ block: 'start' }))
}

const sourceMode = ref<'file' | 'text'>('file')
const fields = ['屏幕尺寸', '外形尺寸', '显示区域', '分辨率', '接口', '驱动芯片', '工作电压']
function addField(label: string) {
  if (!sheet.value || sheet.value.parameters.length >= 40) return
  sheet.value.parameters.push({ name: label, value: '', unit: '', page: null, source: '' })
  checked.value = false
}

function setDraft(draft: ProductDraft) {
  const result = draft.sheet
  result.model ||= props.target?.model ?? ''
  result.packageType ||= props.target?.packageType ?? ''
  name.value = draft.name || result.model
  manufacturer.value = draft.manufacturer
  category.value = draft.category
  specification.value = draft.specification
  sheet.value = result
  checked.value = false
}

function applyProduct() {
  try {
    const draft = parseProduct(prepared.value)
    if (!window.confirm('用整理结果替换当前草稿？原始资料保持不变，已有档案不会立即修改。')) return
    setDraft(draft)
    comparison.value?.refresh()
    error.value = ''
    prepared.value = ''
    status.value = '已载入标准草稿，请对照原件核实每个参数。'
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '请检查草稿格式'
  }
}

async function recognizeProduct() {
  if (!photo.value || !settings.value?.enabled || locked.value) return
  if (!window.confirm('将图片副本及 OCR 文字发送至 ' + settings.value.destination + ' 使用 ' +
      settings.value.model + ' 整理，可能计费。请确认没有隐私信息。')) return
  autoBusy.value = true
  error.value = ''
  status.value = '正在整理图片…'
  try {
    const result = await predictProduct(settings.value, photo.value, controller.signal)
    controller.signal.throwIfAborted()
    prepared.value = result
    parseProduct(result)
    status.value = 'AI 已生成候选 JSON，请核对后载入草稿。'
  } catch (failure) {
    status.value = '当前草稿已保留。'
    error.value = failure instanceof Error ? failure.message : '识别失败，请手工补充'
  } finally {
    autoBusy.value = false
  }
}

const root = ref<HTMLElement>()
onMounted(() => document.addEventListener('paste', pasteImage))
function pasteImage(event: ClipboardEvent) {
  if (!root.value?.getClientRects().length) return
  const images = Array.from(event.clipboardData?.files ?? []).filter(f => f.type.startsWith('image/'))
  if (!images.length || disabled.value || stage.value === 3) return
  event.preventDefault()
  if (stage.value === 2) photos.value?.add(images)
  else void select(images[0], images.slice(1))
}

function selectText() {
  const json = /^(?:\{|\[|\x60{3}json)/i.test(pasted.value.trim())
  void select(new File([pasted.value], json ? '元件草稿.json' : '商品说明.txt', { type: 'text/plain' }))
}
const ocrPages = ref<number[]>([])
const scanNote = ref('')
let source: Line[] = []
let file: File
let key = ''
const camera = ref<HTMLInputElement>()
const controller = new AbortController()
onBeforeUnmount(() => {
  document.removeEventListener('paste', pasteImage)
  controller.abort()
  URL.revokeObjectURL(url.value)
})

function supplement() {
  if (!sheet.value || saving.value) return
  checked.value = false
  try {
    const added = mergeCandidates(sheet.value, source, answer.value)
    status.value = 'Codex 补充 ' + added + ' 项。重复、超限或无法对应原文的结果已忽略'
    if (!name.value) name.value = sheet.value.model
    answer.value = ''
    error.value = ''
  } catch {
    error.value = '请粘贴 Codex 返回的 JSON 数组'
  }
}

function retry() {
  void select(file)
}

async function select(selected?: File, extras: File[] = []) {
  if (!selected || disabled.value) return
  const documents = [selected, ...extras].filter(f => /\.(pdf|txt|md|json)$/i.test(f.name) || f.type === 'application/pdf')
  if (documents.length > 1) {
    error.value = '一次只能整理一份文档，可同时选择多张图片'
    return
  }
  if (documents.length && documents[0] !== selected) {
    extras = [selected, ...extras].filter(f => f !== documents[0])
    selected = documents[0]
  }
  if (sheet.value && !window.confirm('重新整理将替换当前草稿，继续吗？')) return
  parsing.value = true
  error.value = ''
  status.value = '正在读取原始资料…'
  try {
    const type = await sourceKind(selected)
    const text = type === 'text' ? await readText(selected) : ''
    const json = type === 'text' && (/\.json$/i.test(selected.name) || /^\s*(?:\{|\x60{3}json)/i.test(text))
    const product = json ? parseProduct(text) : undefined
    const options = { ...scan.value }
    let lines: Line[] = []
    let note = ''
    let scanned: number[] = []
    let picture: VisionPage | undefined
    if (type === 'pdf') {
      const { readDatasheet } = await import('./readDatasheet')
      const read = await readDatasheet(selected, controller.signal, message => status.value = message, options)
      lines = read.lines
      scanned = read.scanned
      if (scanned.length) note = 'OCR 页码 ' + scanned.join('、') + '。请核对正负号、小数点、单位和封装列。'
      if (read.skipped.length) note += ' 第 ' + read.skipped.join('、') + ' 页未能识别或超过 20 页限制。'
      if (read.truncated) note += ' 已达 100 页或 5000 行上限。'
    } else if (type === 'image') {
      status.value = '正在本机识别图片文字…'
      picture = await readPhoto(selected, options, controller.signal)
      lines = textLines(picture.lines.join('\n'))
      scanned = lines.length ? [1] : []
      note = lines.length ? 'OCR 可能误读字符、单位和小数点，请对照图片核实。' : '未提取到文字，可手工填写或导入整理结果。'
    } else if (!json) {
      lines = textLines(text)
      if (lines.length === 5000 || lines.some(line => line.text.length === 500)) note = '仅解析前 5000 行，每行前 500 字。原件将完整保存。'
    }
    controller.signal.throwIfAborted()
    const draft = product ?? organize(lines, extract(lines), type !== 'pdf')
    let nextPlan: VisionPlan | undefined
    status.value = json ? '已载入标准草稿。' : '已在本机生成草稿，请核对或补充。'
    if (type === 'pdf' && settings.value?.enabled) {
      nextPlan = { settings: settings.value, language: options.language,
        pages: choosePages(lines, settings.value.pageLimit, options.from || 1, options.to || 100000) }
      status.value = '已生成本机草稿，自动识别页码 ' + nextPlan.pages.join('、')
    } else if (type === 'pdf' && lines.length) {
      const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(30000)])
      status.value = await assist(draft.sheet, lines, signal).catch(() => '本机 AI 未能完成，已用文本规则提取')
    }
    controller.signal.throwIfAborted()
    const replacing = file !== selected
    file = selected
    key = requestKey()
    preview.value = false
    URL.revokeObjectURL(url.value)
    url.value = URL.createObjectURL(file)
    source = lines
    kind.value = type
    photo.value = picture
    originalText.value = text
    ocrPages.value = scanned
    scanNote.value = note
    title.value = file.name.replace(/\.[^.]+$/, '').slice(0, 160) || '原始资料'
    prompt.value = answer.value = prepared.value = matchNotice.value = ''
    decision.value = null
    rules.value = undefined
    plan.value = nextPlan
    autoBusy.value = !!nextPlan
    setDraft(draft)
    step(2)
    await nextTick()
    if (replacing) photos.value?.clear()
    if (extras.length) photos.value?.add(extras)
  } catch (failure) {
    status.value = ''
    error.value = failure instanceof Error ? failure.message : '读取失败，请重新选择'
  } finally {
    parsing.value = false
  }
}

function review() {
  if (!sheet.value || locked.value) return
  error.value = ''
  const invalid = fieldsPanel.value?.querySelector<HTMLInputElement>('input:invalid,textarea:invalid')
  if (invalid) {
    invalid.reportValidity()
    return
  }
  if (!title.value.trim() || (!props.target && !name.value.trim() && !matchNotice.value)) {
    error.value = '请填写资料标题和元件名称'
    return
  }
  for (const spec of sheet.value.parameters) {
    if (spec.min !== undefined) {
      spec.value = limits(spec)
      if (!spec.value.trim()) {
        error.value = '请为 ' + spec.name + ' 填写至少一列数值'
        return
      }
    }
  }
  step(3)
}

async function save() {
  if (stage.value !== 3 || !decision.value || !checked.value || !sheet.value || locked.value) return
  saving.value = true
  error.value = ''
  try {
    const body = new FormData()
    body.append('file', file)
    const draft = JSON.stringify({ confirmed: true, requestKey: key, ...decision.value,
      name: name.value, title: title.value, sheet: sheet.value,
      manufacturer: manufacturer.value, category: category.value, specification: specification.value },
      (field, value) => ['source', 'modelSource', 'packageSource'].includes(field) ? undefined : value)
    body.append('draft', new Blob([draft], { type: 'application/json' }))
    const response = await fetch('/api/v1/datasheets', { method: 'POST', headers: await csrfHeaders(), body })
    if (response.status === 409) {
      checked.value = false
      decision.value = null
      comparison.value?.refresh()
      error.value = '档案已变化或本次资料已保存，请重新核对档案和历史版本'
      return
    }
    if (!response.ok) throw new Error()
    const result = await response.json()
    await photos.value?.upload(result.componentId, result.resourceId)
    emit('saved', result.componentId)
  } catch {
    error.value = '无法确认入库结果，请检查登录状态、字段及资料正文长度（最多 3 万字）后重试'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="sheet" ref="root">
    <header>
      <ol class="steps-strip" aria-label="导入进度">
        <li v-for="(label, i) in ['选择资料', '核对草稿', '确认入库']" :key="label" :aria-current="stage === i + 1 ? 'step' : undefined">
          <b>{{ i + 1 }}</b>{{ label }}
        </li>
      </ol>
      <button :disabled="saving" @click="emit('close')">取消</button>
    </header>
    <p v-if="error" role="alert">{{ error }}</p>
    <div v-show="stage === 1">
      <p v-if="target">关联至 {{ target.name }} · {{ target.model }} {{ target.packageType }}，可仅关联或合并选中项，库存不变。</p>
      <p v-else>识别后按型号查找已有档案。确认后保存原件，可新建零库存元件或更新已有档案。</p>
      <div class="switches">
        <button :disabled="locked" :aria-pressed="sourceMode === 'file'" @click="sourceMode = 'file'">照片、截图或文档</button>
        <button :disabled="locked" :aria-pressed="sourceMode === 'text'" @click="sourceMode = 'text'">粘贴说明或 JSON</button>
      </div>
      <div v-if="sourceMode === 'file'" class="picker">
        <label>选择原始资料
          <input type="file" multiple accept="image/png,image/jpeg,image/webp,application/pdf,.png,.jpg,.jpeg,.webp,.pdf,.txt,.md,.json"
            :disabled="disabled" @change="event => {
              const input = event.target as HTMLInputElement
              select(input.files?.[0], Array.from(input.files ?? []).slice(1))
              input.value = ''
            }">
        </label>
        <button :disabled="disabled" @click="camera?.click()">拍照</button>
        <input ref="camera" hidden type="file" accept="image/*" capture="environment"
          @change="event => {
            const input = event.target as HTMLInputElement
            select(input.files?.[0])
            input.value = ''
          }">
        <small tabindex="0">可多选或粘贴截图。优先整理文档，否则整理第一张图，其余图片一起归档。JPG、PNG、WebP、PDF 每份最多 10 MB，UTF-8 TXT、MD、JSON 最多 200 KB。</small>
      </div>
      <div v-else class="paste">
        <label>商品说明或标准 JSON
          <textarea v-model="pasted" rows="5" maxlength="200000" :disabled="locked"
            placeholder="例如：型号：LCD-28，屏幕尺寸：2.8 英寸，分辨率：240×320，接口：SPI，驱动芯片：ILI9341" />
        </label>
        <button :disabled="disabled || !pasted.trim()" @click="selectText">生成草稿</button>
      </div>
      <details>
        <summary>让 Codex 整理商品图或说明</summary>
        <p>把原图或商品说明和下方要求一起发给 Codex。返回的 JSON 可直接粘贴；若已选原件，可在下方载入结果并保留原件。</p>
        <textarea readonly rows="5" aria-label="标准整理要求" :value="productPrompt" @focus="($event.target as HTMLTextAreaElement).select()"/>
      </details>
      <VisionOptions :disabled="locked" @ready="value => settings = value" />
      <details>
        <summary>扫描识别 · {{ scan.mode === 'auto' ? '自动' : scan.mode === 'force' ? '强制 OCR' : '仅文字层' }}</summary>
        <fieldset :disabled="parsing || saving || autoBusy || settings === undefined">
          <label>识别模式
            <select v-model="scan.mode">
              <option value="auto">自动识别文字稀少的页面</option>
              <option value="force">全部选定页使用 OCR</option>
              <option value="off">仅文字层</option>
            </select>
          </label>
          <label v-if="scan.mode !== 'off'">识别语言
            <select v-model="scan.language">
              <option value="eng+chi_sim">英文 + 简体中文</option>
              <option value="eng">英文</option>
              <option value="chi_sim">简体中文</option>
            </select>
          </label>
          <div class="pages">
            <label>起始页<input v-model.number="scan.from" type="number" min="1" placeholder="1"></label>
            <label>结束页<input v-model.number="scan.to" type="number" min="1" placeholder="末页"></label>
          </div>
          <small>起止页仅适用于 PDF。每次最多 OCR 20 页，建议先选引脚表和电气特性页。范围只影响识别，确认时保存完整 PDF。</small>
          <button v-if="file" type="button" @click="retry">
            重新识别
          </button>
        </fieldset>
      </details>
      <button v-if="sheet" :disabled="locked" @click="step(2)">继续核对原草稿 · {{ file.name }}</button>
    </div>
    <p v-if="status && stage !== 3" role="status">{{ status }}</p>
    <div v-if="sheet" class="review-layout" :class="{ split: stage === 2 && kind !== 'pdf' }">
      <div v-show="stage === 2" class="source-panel">
        <div class="source-heading">
          <strong>{{ file.name }}</strong>
          <button class="quiet" :disabled="locked" @click="step(1)">更换资料</button>
        </div>
        <p v-if="scanNote" class="warn">{{ scanNote }}</p>
        <button v-if="kind === 'pdf' && sheet && !preview" @click="preview = true">对照 PDF 原件</button>
        <template v-if="sheet">
          <a v-if="photo" :href="url" target="_blank" rel="noopener noreferrer"><img class="original" :src="url" alt="查看原始图片"></a>
          <details v-if="originalText || photo?.lines.length" :open="!!originalText">
            <summary>{{ originalText ? '查看原始文字' : '查看 OCR 文字' }}</summary>
            <pre>{{ originalText || photo?.lines.join('\n') }}</pre>
          </details>
          <button v-if="photo && settings?.enabled" :disabled="locked" @click="recognizeProduct">用 AI 整理图片 · {{ settings.model }}</button>
          <details :open="!!prepared">
            <summary>载入整理好的 JSON，保留当前原件</summary>
            <label>整理结果<textarea v-model="prepared" :disabled="locked" rows="5" maxlength="200000" /></label>
            <button :disabled="locked || !prepared.trim()" @click="applyProduct">载入标准草稿</button>
          </details>
        </template>
        <PhotoBatch ref="photos" :disabled="locked" @change="checked = false" />
        <Reader v-if="preview" :url="url" :name="title" @close="preview = false" />
        <AutoVision :key="'ai-' + key" v-if="sheet && plan" :file="file" :sheet="sheet" :plan="plan" :disabled="saving"
          @busy="value => autoBusy = value" @update="updateDraft" />
        <VisionReview :key="'review-' + key" v-if="sheet && kind === 'pdf'" :file="file" :sheet="sheet" :language="scan.language" :first="scan.from || 1"
          :disabled="saving" @update="updateDraft" />
        <details v-if="sheet && kind === 'pdf' && source.length" @toggle="event => {
          if ((event.target as HTMLDetailsElement).open) prompt = instructions(source)
        }">
          <summary>用 Codex 补充识别</summary>
          <p>可选。下方包含提取的手册文字，复制给 Codex 前请确认允许分享。长文可分段发送，保留行号。不会自动发送。</p>
          <label>给 Codex 的指令与原文<textarea :value="prompt" readonly rows="4"
            @focus="($event.target as HTMLTextAreaElement).select()" /></label>
          <label>粘贴 Codex 返回的 JSON<textarea v-model="answer" rows="3" maxlength="200000" :disabled="saving" /></label>
          <button :disabled="!answer.trim() || saving" @click="supplement">校验并补充草稿</button>
        </details>
      </div>
      <form v-show="stage !== 1" @submit.prevent="save">
        <fieldset v-show="stage === 2" ref="fieldsPanel" class="draft-fields" :disabled="locked" @input="checked = false" @click="event => {
          if ((event.target as HTMLElement).closest('button')) checked = false
        }">
          <label class="wide">资料标题<input v-model="title" required maxlength="160"></label>
          <p v-if="decision?.componentId">更新时保留原档案名称、厂商、分类、说明和库存，仅合并下方选中的参数或引脚。</p>
          <label v-if="!target && !decision?.componentId">元件名称<input v-model="name" :required="!matchNotice && !decision?.componentId" maxlength="160"></label>
          <template v-if="!target && !decision?.componentId">
            <label>厂商<input v-model="manufacturer" maxlength="160"></label>
            <label>分类<input v-model="category" maxlength="80"></label>
            <label class="wide">规格与说明<textarea v-model="specification" maxlength="4000" rows="2" /></label>
          </template>
          <label>型号<input v-model="sheet.model" maxlength="160" placeholder="未知可留空，不要填写驱动芯片型号">
            <small v-if="sheet.modelSource">第 {{ sheet.modelPage }} 页 · {{ sheet.modelSource }}</small>
          </label>
          <label>封装<input v-model="sheet.packageType" maxlength="80">
            <small v-if="sheet.packageSource">第 {{ sheet.packagePage }} 页 · {{ sheet.packageSource }}</small>
          </label>
          <details v-if="sheet.parameters.length < 40">
            <summary>补充屏幕参数</summary>
            <div class="field-chips">
              <button v-for="field in fields" :key="field" type="button" @click="addField(field)">＋ {{ field }}</button>
            </div>
          </details>
          <strong>技术参数 · {{ sheet.parameters.length }} / 40</strong>
          <div v-for="(p, i) in sheet.parameters" :key="i" class="row">
            <small v-if="draftIssues[i]?.length" class="warn">参数冲突 · {{ draftIssues[i].join(' · ') }}</small>
            <label>参数名<input v-model="p.name" required maxlength="80"></label>
            <label v-if="p.min === undefined">值或范围<input v-model="p.value" required maxlength="240"></label>
            <label>单位<input v-model="p.unit" maxlength="32"></label>
            <button type="button" @click="sheet.parameters.splice(i, 1)">移除</button>
            <template v-if="p.min !== undefined">
              <div class="columns">
                <label>最小值<input v-model="p.min" maxlength="64"></label>
                <label>标称值<input v-model="p.nom" maxlength="64"></label>
                <label>典型值<input v-model="p.typ" maxlength="64"></label>
                <label>最大值<input v-model="p.max" maxlength="64"></label>
              </div>
              <label class="wide">适用型号<input v-model="p.variant" maxlength="160"></label>
              <label class="wide">测试条件<textarea v-model="p.conditions" rows="2" maxlength="500" /></label>
            </template>
            <small v-if="p.page && ocrPages.includes(p.page)" class="warn">
              OCR · 复核正负号、单位{{ /\d\s+[+±−-]?\d/.test(p.value) ? '及各列数值含义' : '' }}
            </small>
            <small v-if="p.source">第 {{ p.page }} 页 · {{ p.source }}</small>
          </div>
          <button v-if="sheet.parameters.length < 40" type="button"
            @click="sheet.parameters.push({ name: '', value: '', unit: '', page: null, source: '' })">＋ 补充参数</button>
          <button v-if="sheet.parameters.length < 40" type="button"
            @click="sheet.parameters.push({ name: '', value: '', min: '', typ: '', max: '', unit: '', page: null, source: '' })">＋ 分列录入参数</button>
          <p v-if="sheet.pins.some(p => p.description.startsWith('第 2 列脚号'))" class="warn">
            手册可能有多列封装。脚号取自第一列，第二列仅供核对，请按实际封装修改。
          </p>
          <p v-if="repeated.length" class="warn">检测到重复脚号 {{ repeated.join('、') }}，请核对原图。</p>
          <strong>引脚定义 · {{ sheet.pins.length }} / 256</strong>
          <div v-for="(pin, i) in sheet.pins" :key="i" class="row pin">
            <label class="wide">适用封装<input v-model="pin.packageType" maxlength="80" placeholder="可留空，沿用元件封装"></label>
            <label>脚号<input v-model="pin.number" required maxlength="32"></label>
            <label>引脚名<input v-model="pin.name" required maxlength="80"></label>
            <label>功能说明<input v-model="pin.description" maxlength="240"></label>
            <button type="button" @click="sheet.pins.splice(i, 1)">移除</button>
            <small v-if="pin.page && ocrPages.includes(pin.page) && /[0O1Il]|^V/i.test(pin.name)" class="warn">
              OCR · 复核相似字符及电源脚名称
            </small>
            <small v-if="pin.source">第 {{ pin.page }} 页 · {{ pin.source }}</small>
          </div>
          <button v-if="sheet.pins.length < 256" type="button"
            @click="sheet.pins.push({ number: '', name: '', description: '', page: null, source: '' })">＋ 补充引脚</button>
        </fieldset>
        <div v-if="stage === 2" class="continue">
          <span class="muted">{{ matchNotice || '下一步核对入库方式' }}</span>
          <button type="button" :disabled="locked" @click="review">下一步 · 确认入库</button>
        </div>
        <div v-show="stage === 3" class="confirm-panel">
          <div class="source-heading">
            <strong>{{ target?.name || name || sheet.model }} · {{ file.name }}</strong>
            <button type="button" class="quiet" :disabled="saving" @click="step(2)">返回修改</button>
          </div>
          <p>型号 {{ sheet.model || '未填写' }} · {{ sheet.parameters.length }} 项参数 · {{ sheet.pins.length }} 个引脚</p>
          <p v-if="photos?.queue.length">主资料与 {{ photos.queue.length }} 张附图将保存至同一份技术资料。上传完成前请勿离开。</p>
          <p v-if="target && (target.model !== sheet.model || target.packageType !== sheet.packageType)" class="warn">
            型号或封装与已有档案不一致，请核对适用版本。
          </p>
          <p v-if="draftIssues.some(row => row.length)" class="warn" role="status">
            草稿有 {{ draftIssues.filter(row => row.length).length }} 行参数存在冲突。请核对单位、列位和测试条件。
          </p>
          <ArchiveMerge :key="key" ref="comparison" :sheet="sheet" :target-id="target?.id" :disabled="saving"
            @rules="value => rules = value" @notice="value => matchNotice = value" @decision="value => { decision = value; checked = false }" />
          <p v-if="decision && !decision.componentId && !name.trim()" role="alert">新建档案需要元件名称，请返回修改。</p>
          <label class="check"><input v-model="checked" type="checkbox" required :disabled="stage !== 3 || locked || !decision">
            我已核对型号、封装、参数条件和引脚，确认保存这些内容及原件
          </label>
          <button :disabled="!checked || !decision || locked || (!decision.componentId && !name.trim())">{{ saving ? '正在保存…' : decision?.merge ? '确认合并更新' : decision?.componentId ? '确认关联原件' : '确认入库' }}</button>
        </div>
      </form>
    </div>
  </div>
</template>

<style scoped>
:global(main:has(.sheet .vision[open] .compare)) { max-width: 85rem; }
.sheet { overflow-wrap: anywhere; scroll-margin-top: 18px; }
.steps-strip { display: flex; margin: 0; padding: 0; gap: clamp(10px, 3vw, 36px); list-style: none; }
.steps-strip li, .source-heading, .continue { display: flex; align-items: center; gap: 8px; }
.steps-strip li { color: var(--muted); font-weight: 600; font-size: 14px; }
.steps-strip b { border-radius: 50%; background: #ebf1fa; width: 26px; height: 26px; text-align: center; line-height: 26px; }
.steps-strip [aria-current] { color: #2057d5; }
.steps-strip [aria-current] b { background: #285cf6; color: white; }
.source-heading, .continue { justify-content: space-between; flex-wrap: wrap; }
.source-heading strong { border: none; color: var(--ink); padding: 0; }
.source-panel, .review-layout form { min-width: 0; }
.source-panel { margin-bottom: 16px; }
.confirm-panel { display: grid; gap: 14px; min-width: 0; }
.confirm-panel > p { margin: 0; }
.confirm-panel > button { justify-self: start; }
@media (min-width: 1100px) {
  .split { display: grid; grid-template-columns: minmax(280px, 38%) minmax(0, 1fr); gap: 24px; align-items: start; }
  .split .source-panel { position: sticky; top: 16px; max-height: calc(100vh - 32px); overflow: auto; padding: 14px; background: #f6f9ff; border-radius: 14px; }
}
@media (max-width: 600px) {
  .steps-strip li { flex-direction: column; font-size: 12px; white-space: nowrap; }
  .sheet header button { padding: 7px 9px; }
  .steps-strip { gap: 9px; }
}
.picker, .paste {
  display: flex;
  align-items: end;
  gap: 12px;
  flex-wrap: wrap;
  border: 1px dashed #9bb8f3;
  padding: 18px;
  border-radius: 14px;
  background: #f6f9ff;
}
.picker label, .paste label { flex: 1 1 260px; }
.picker small { flex-basis: 100%; }
.picker input::file-selector-button { cursor: pointer; }
.original { display: block; max-width: 100%; max-height: 380px; margin: 14px auto; }
.filename { font-weight: 600; }
pre { white-space: pre-wrap; max-height: 260px; overflow: auto; }
.field-chips { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.sheet > details { padding: 8px 0; }
.sheet > details textarea { width: 100%; }
.sheet > form { border-top: 1px solid var(--line); }
.sheet .draft-fields { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.draft-fields > :not(label) { grid-column: 1 / -1; }
.sheet .row { padding: 12px; background: #f6f9ff; border-radius: 10px; }
.sheet fieldset > strong { color: #1f4dd6; }
.sheet .check { justify-content: flex-start; }
header, .check { display: flex; align-items: center; gap: .75rem; justify-content: space-between; }
h3 { margin: 0; }
details { margin-block: 1rem; }
.pages { display: grid; grid-template-columns: 1fr 1fr; gap: .75rem; }
select { min-width: 0; padding: .6rem; font: inherit; }
summary { cursor: pointer; color: #214b78; }
textarea { min-width: 0; font: inherit; margin-bottom: .5rem; }
.check input { width: auto; }
fieldset { display: grid; min-width: 0; gap: .9rem; padding: 1rem 0 0; border: 0; margin: 0; }
strong { color: #205857; border-bottom: 1px solid #ccdce6; padding: .6rem 0; }
.row { display: grid; grid-template-columns: 2fr 2fr 1fr auto; align-items: end; gap: .5rem; }
.pin { grid-template-columns: 1fr 1.5fr 3fr auto; }
label, input { min-width: 0; }
.columns, .wide { grid-column: 1 / -1; }
.columns { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(6.5rem, 100%), 1fr)); gap: .5rem; }
.wide textarea { min-width: 0; font: inherit; }
small { grid-column: 1 / -1; color: #415e78; line-height: 1.5; }
header button, fieldset button { background: #e2edf5; color: #214b78; }
.warn, [role=alert] { color: #9b351e; }
@media (max-width: 36rem) {
  .sheet .draft-fields { grid-template-columns: minmax(0, 1fr); }
  .row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
