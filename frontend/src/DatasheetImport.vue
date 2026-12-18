<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, provide, ref, shallowRef } from 'vue'
import ArchiveMerge from './ArchiveMerge.vue'
import { compareSpecs, type Decision, type Rules } from './merge'
import AutoVision from './AutoVision.vue'
import VisionOptions from './VisionSettings.vue'
import type { VisionPlan, VisionSettings } from './visionService'
import { choosePages } from './visionPages'
import VisionReview from './VisionReview.vue'
import { conflicts } from './visionReview'
import { limits } from './vision'
import { csrfHeaders } from './auth'
import { requestKey } from './inventory'
import type { ScanOptions } from './readDatasheet'
import { assist, extract, instructions, mergeCandidates, type Line, type Sheet } from './datasheet'

const Reader = defineAsyncComponent(() => import('./ManualPdfReader.vue'))
const props = defineProps<{ target?: { id: string; name: string; model: string; packageType: string } }>()
const emit = defineEmits<{ close: []; saved: [id: string] }>()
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
const scan = ref<ScanOptions>({ mode: 'auto', language: 'eng' })
const ocrPages = ref<number[]>([])
const scanNote = ref('')
let source: Line[] = []
let file: File
let key: string
const controller = new AbortController()
onBeforeUnmount(() => {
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
  if (!sheet.value || window.confirm('重新识别将替换当前草稿，继续吗？')) void select(file)
}

async function select(selected?: File) {
  if (!selected || parsing.value || saving.value || autoBusy.value || settings.value === undefined) return
  file = selected
  prompt.value = ''
  answer.value = ''
  key = requestKey()
  checked.value = false
  preview.value = false
  URL.revokeObjectURL(url.value)
  decision.value = null
  matchNotice.value = ''
  plan.value = undefined
  sheet.value = undefined
  parsing.value = true
  scanNote.value = ''
  ocrPages.value = []
  error.value = ''
  status.value = '正在本机打开 PDF…'
  try {
    const { readDatasheet } = await import('./readDatasheet')
    const { lines, truncated, scanned, skipped } = await readDatasheet(file, controller.signal,
      message => status.value = message, { ...scan.value })
    ocrPages.value = scanned
    if (scanned.length) scanNote.value = 'OCR 页码 ' + scanned.join('、') + '。请核对正负号、小数点、单位和封装列。'
    if (skipped.length) scanNote.value += ' 第 ' + skipped.join('、') + ' 页未识别出文字、加载失败或超过 20 页限制，已保留可用文字层。'
    controller.signal.throwIfAborted()
    source = lines
    const draft = extract(lines)
    status.value = '正在检查本机 AI…'
    if (settings.value?.enabled) {
      plan.value = { settings: settings.value, language: scan.value.language,
        pages: choosePages(lines, settings.value.pageLimit, scan.value.from || 1, scan.value.to || 100000) }
      status.value = '已生成本机草稿，自动识别页码 ' + plan.value.pages.join('、')
      autoBusy.value = true
    } else if (lines.length) {
      const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(30000)])
      status.value = await assist(draft, lines, signal).catch(() => '本机 AI 未能完成，已用文本规则提取')
    } else status.value = '未找到文字层，请打开原件对照手工录入'
    if (truncated) status.value += '。已达 100 页或 5000 行上限，后续内容请手动核对'
    controller.signal.throwIfAborted()
    url.value = URL.createObjectURL(file)
    name.value = draft.model
    title.value = file.name.replace(/\.pdf$/i, '').slice(0, 160)
    sheet.value = draft
  } catch (failure) {
    status.value = ''
    error.value = failure instanceof Error ? failure.message : '读取失败，请重新选择'
  } finally {
    parsing.value = false
  }
}

async function save() {
  if (!decision.value || !checked.value || !sheet.value || saving.value || autoBusy.value) return
  for (const spec of sheet.value.parameters) {
    if (spec.min !== undefined) {
      spec.value = limits(spec)
      if (!spec.value.trim()) {
        error.value = '请为 ' + spec.name + ' 填写至少一列数值'
        return
      }
    }
  }
  saving.value = true
  error.value = ''
  try {
    const body = new FormData()
    body.append('file', file)
    const draft = JSON.stringify({ confirmed: true, requestKey: key, ...decision.value,
      name: name.value, title: title.value, sheet: sheet.value },
      (field, value) => ['source', 'modelSource', 'packageSource'].includes(field) ? undefined : value)
    body.append('draft', new Blob([draft], { type: 'application/json' }))
    const response = await fetch('/api/v1/datasheets', { method: 'POST', headers: await csrfHeaders(), body })
    if (response.status === 409) {
      checked.value = false
      decision.value = null
      comparison.value?.refresh()
      error.value = '档案已变化或本次手册已保存，请重新核对档案和历史版本'
      return
    }
    if (!response.ok) throw new Error()
    emit('saved', (await response.json()).componentId)
  } catch {
    error.value = '无法确认入库结果，请检查登录状态、字段及手册正文长度（最多 3 万字）后重试'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="sheet">
    <header><h3>从数据手册录入</h3><button :disabled="saving" @click="emit('close')">取消</button></header>
    <p v-if="target">关联至 {{ target.name }} · {{ target.model }} {{ target.packageType }}，可仅关联或合并选中项，库存不变。</p>
    <p v-else>识别后按型号查找已有档案。确认后才保存原件、合并更新或新建零库存元件。</p>
    <VisionOptions :disabled="parsing || saving || autoBusy" @ready="value => settings = value" />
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
        <label v-if="scan.mode !== 'off'">手册语言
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
        <small>中文手册请先切换语言。每次最多 OCR 20 页，建议先选引脚表和电气特性页。范围只影响识别，确认时保存完整 PDF。</small>
        <button v-if="file" type="button" @click="retry">
          重新识别
        </button>
      </fieldset>
    </details>
    <label>选择 PDF · 最大 10 MB
      <input type="file" accept="application/pdf,.pdf" :disabled="parsing || saving || autoBusy || settings === undefined"
        @change="event => select((event.target as HTMLInputElement).files?.[0])">
    </label>
    <p role="status">{{ status }}</p>
    <button v-if="matchNotice" type="button" @click="comparison?.show()">{{ matchNotice }} ↓</button>
    <p v-if="scanNote" class="warn">{{ scanNote }}</p>
    <button v-if="sheet && !preview" @click="preview = true">对照 PDF 原件</button>
    <Reader v-if="preview" :url="url" :name="title" @close="preview = false" />
    <AutoVision v-if="sheet && plan" :file="file" :sheet="sheet" :plan="plan" :disabled="saving"
      @busy="value => autoBusy = value" @update="updateDraft" />
    <VisionReview v-if="sheet" :file="file" :sheet="sheet" :language="scan.language" :first="scan.from || 1"
      :disabled="saving" @update="updateDraft" />
    <details v-if="sheet && source.length" @toggle="event => {
      if ((event.target as HTMLDetailsElement).open) prompt = instructions(source)
    }">
      <summary>用 Codex 补充识别</summary>
      <p>可选。下方包含提取的手册文字，复制给 Codex 前请确认允许分享。长文可分段发送，保留行号。不会自动发送。</p>
      <label>给 Codex 的指令与原文<textarea :value="prompt" readonly rows="4"
        @focus="($event.target as HTMLTextAreaElement).select()" /></label>
      <label>粘贴 Codex 返回的 JSON<textarea v-model="answer" rows="3" maxlength="200000" :disabled="saving" /></label>
      <button :disabled="!answer.trim() || saving" @click="supplement">校验并补充草稿</button>
    </details>
    <form v-if="sheet" @submit.prevent="save">
      <fieldset :disabled="saving" @input="checked = false" @click="event => {
        if ((event.target as HTMLElement).closest('button')) checked = false
      }">
        <label>手册标题<input v-model="title" required maxlength="160"></label>
        <label v-if="!target">元件名称<input v-model="name" :required="!decision?.componentId" maxlength="160"></label>
        <label>型号<input v-model="sheet.model" required maxlength="160">
          <small v-if="sheet.modelSource">第 {{ sheet.modelPage }} 页 · {{ sheet.modelSource }}</small>
        </label>
        <label>封装<input v-model="sheet.packageType" maxlength="80">
          <small v-if="sheet.packageSource">第 {{ sheet.packagePage }} 页 · {{ sheet.packageSource }}</small>
        </label>
        <strong>电气参数 · {{ sheet.parameters.length }} / 40</strong>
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
      <p v-if="target && (target.model !== sheet.model || target.packageType !== sheet.packageType)" class="warn">
        型号或封装与已有档案不一致，请核对适用版本。
      </p>
      <p v-if="draftIssues.some(row => row.length)" class="warn" role="status">
        草稿有 {{ draftIssues.filter(row => row.length).length }} 行参数存在冲突。请核对单位、列位和测试条件。
      </p>
      <ArchiveMerge ref="comparison" :sheet="sheet" :target-id="target?.id" :disabled="saving"
        @rules="value => rules = value" @notice="value => matchNotice = value" @decision="value => { decision = value; checked = false }" />
      <label class="check"><input v-model="checked" type="checkbox" required :disabled="saving || !decision || autoBusy">
        我已核对型号、封装、参数条件和引脚，确认保存这些内容及原件
      </label>
      <button :disabled="!checked || !decision || saving || autoBusy">{{ saving ? '正在保存…' : decision?.merge ? '确认合并更新' : decision?.componentId ? '确认关联手册' : '确认入库' }}</button>
    </form>
    <p v-if="error" role="alert">{{ error }}</p>
  </div>
</template>

<style scoped>
:global(main:has(.sheet .vision[open] .compare)) { max-width: 85rem; }
.sheet { margin: 1rem 0; padding: 1rem; background: #f5f9fc; border-top: 3px solid #26726f; overflow-wrap: anywhere; }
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
  .sheet { padding: .7rem; }
  .row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
