<script setup lang="ts">
import { defineAsyncComponent, onBeforeUnmount, ref } from 'vue'
import { csrfHeaders } from './auth'
import { requestKey } from './inventory'
import { assist, extract, instructions, mergeCandidates, type Line, type Sheet } from './datasheet'

const Reader = defineAsyncComponent(() => import('./ManualPdfReader.vue'))
const props = defineProps<{ target?: { id: string; name: string; model: string; packageType: string } }>()
const emit = defineEmits<{ close: []; saved: [id: string] }>()
const sheet = ref<Sheet>()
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

async function select(event: Event) {
  const input = event.target as HTMLInputElement
  const selected = input.files?.[0]
  if (!selected || parsing.value || saving.value) return
  file = selected
  prompt.value = ''
  answer.value = ''
  key = requestKey()
  checked.value = false
  preview.value = false
  URL.revokeObjectURL(url.value)
  sheet.value = undefined
  parsing.value = true
  error.value = ''
  status.value = '正在本机打开 PDF…'
  try {
    const { readDatasheet } = await import('./readDatasheet')
    const { lines, truncated } = await readDatasheet(file, controller.signal, message => status.value = message)
    controller.signal.throwIfAborted()
    source = lines
    const draft = extract(lines)
    status.value = '正在检查本机 AI…'
    if (lines.length) {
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
    input.value = ''
  } finally {
    parsing.value = false
  }
}

async function save() {
  if (!checked.value || !sheet.value || saving.value) return
  saving.value = true
  error.value = ''
  try {
    const body = new FormData()
    body.append('file', file)
    const draft = JSON.stringify({ confirmed: true, requestKey: key, componentId: props.target?.id,
      name: name.value, title: title.value, sheet: sheet.value },
      (field, value) => ['source', 'modelSource', 'packageSource'].includes(field) ? undefined : value)
    body.append('draft', new Blob([draft], { type: 'application/json' }))
    const response = await fetch('/api/v1/datasheets', { method: 'POST', headers: await csrfHeaders(), body })
    if (response.status === 409) {
      error.value = '此草稿已经入库，请关闭并刷新列表核对'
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
    <p v-if="target">关联至 {{ target.name }} · {{ target.model }} {{ target.packageType }}，保留原档案与库存。</p>
    <p v-else>确认后才上传原件并新建零库存元件。若已建档，请从该元件的「关联数据手册」进入。</p>
    <label>选择 PDF · 最大 10 MB
      <input type="file" accept="application/pdf,.pdf" :disabled="parsing || saving" @change="select">
    </label>
    <p role="status">{{ status }}</p>
    <button v-if="sheet && !preview" @click="preview = true">对照 PDF 原件</button>
    <Reader v-if="preview" :url="url" :name="title" @close="preview = false" />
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
        <label v-if="!target">元件名称<input v-model="name" required maxlength="160"></label>
        <label>型号<input v-model="sheet.model" required maxlength="160">
          <small v-if="sheet.modelSource">第 {{ sheet.modelPage }} 页 · {{ sheet.modelSource }}</small>
        </label>
        <label>封装<input v-model="sheet.packageType" maxlength="80">
          <small v-if="sheet.packageSource">第 {{ sheet.packagePage }} 页 · {{ sheet.packageSource }}</small>
        </label>
        <strong>电气参数 · {{ sheet.parameters.length }} / 40</strong>
        <div v-for="(p, i) in sheet.parameters" :key="i" class="row">
          <label>参数名<input v-model="p.name" required maxlength="80"></label>
          <label>值或范围<input v-model="p.value" required maxlength="240"></label>
          <label>单位<input v-model="p.unit" maxlength="32"></label>
          <button type="button" @click="sheet.parameters.splice(i, 1)">移除</button>
          <small v-if="p.source">第 {{ p.page }} 页 · {{ p.source }}</small>
        </div>
        <button v-if="sheet.parameters.length < 40" type="button"
          @click="sheet.parameters.push({ name: '', value: '', unit: '', page: null, source: '' })">＋ 补充参数</button>
        <strong>引脚定义 · {{ sheet.pins.length }} / 256</strong>
        <div v-for="(pin, i) in sheet.pins" :key="i" class="row pin">
          <label>脚号<input v-model="pin.number" required maxlength="32"></label>
          <label>引脚名<input v-model="pin.name" required maxlength="80"></label>
          <label>功能说明<input v-model="pin.description" maxlength="240"></label>
          <button type="button" @click="sheet.pins.splice(i, 1)">移除</button>
          <small v-if="pin.source">第 {{ pin.page }} 页 · {{ pin.source }}</small>
        </div>
        <button v-if="sheet.pins.length < 256" type="button"
          @click="sheet.pins.push({ number: '', name: '', description: '', page: null, source: '' })">＋ 补充引脚</button>
      </fieldset>
      <p v-if="target && (target.model !== sheet.model || target.packageType !== sheet.packageType)" class="warn">
        型号或封装与已有档案不一致，请核对适用版本。
      </p>
      <label class="check"><input v-model="checked" type="checkbox" required :disabled="saving">
        我已核对型号、封装、参数条件和引脚，确认保存这些内容及原件
      </label>
      <button :disabled="!checked || saving">{{ saving ? '正在保存…' : '确认入库' }}</button>
    </form>
    <p v-if="error" role="alert">{{ error }}</p>
  </div>
</template>

<style scoped>
.sheet { margin: 1rem 0; padding: 1rem; background: #f5f9fc; border-top: 3px solid #26726f; overflow-wrap: anywhere; }
header, .check { display: flex; align-items: center; gap: .75rem; justify-content: space-between; }
h3 { margin: 0; }
details { margin-top: 1rem; }
summary { cursor: pointer; color: #214b78; }
textarea { min-width: 0; font: inherit; margin-bottom: .5rem; }
.check input { width: auto; }
fieldset { display: grid; min-width: 0; gap: .9rem; padding: 1rem 0 0; border: 0; margin: 0; }
strong { color: #205857; border-bottom: 1px solid #ccdce6; padding: .6rem 0; }
.row { display: grid; grid-template-columns: 2fr 2fr 1fr auto; align-items: end; gap: .5rem; }
.pin { grid-template-columns: 1fr 1.5fr 3fr auto; }
label, input { min-width: 0; }
small { grid-column: 1 / -1; color: #415e78; line-height: 1.5; }
header button, fieldset button { background: #e2edf5; color: #214b78; }
.warn, [role=alert] { color: #9b351e; }
@media (max-width: 36rem) {
  .sheet { padding: .7rem; }
  .row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
