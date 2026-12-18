<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import type { ScanOptions } from './readDatasheet'
import type { Sheet } from './datasheet'
import { applyRows, candidates, recognizeImage, visionPrompt, type Candidate, type VisionPage } from './vision'

const props = defineProps<{
  initial?: { data: VisionPage; rows: Candidate[] }
  file: File; sheet: Sheet; language: ScanOptions['language']; first: number; disabled: boolean
}>()
const emit = defineEmits<{ update: [result: Pick<Sheet, 'pins' | 'parameters'>] }>()
const number = ref(props.first || 1)
const page = shallowRef<VisionPage>()
const url = ref('')
const busy = ref(false)
const rows = ref<Candidate[]>([])
const answer = ref('')
const message = ref('')
const error = ref('')
const selected = computed(() => rows.value.filter(row => row.selected).length)
const controller = new AbortController()
if (props.initial) {
  page.value = props.initial.data
  url.value = URL.createObjectURL(props.initial.data.image)
  rows.value = props.initial.rows
  message.value = rows.value.length ? '已与本页 OCR 核对，勾选后才能加入草稿。' : '此页未返回表格行。'
}
onBeforeUnmount(() => {
  controller.abort()
  URL.revokeObjectURL(url.value)
})

async function read() {
  if (busy.value || props.disabled) return
  if (selected.value && !window.confirm('重新读取会清空尚未采用的候选，继续吗？')) return
  busy.value = true
  error.value = ''
  answer.value = ''
  rows.value = []
  page.value = undefined
  URL.revokeObjectURL(url.value)
  const target = number.value
  message.value = '正在渲染第 ' + target + ' 页并独立运行 OCR…'
  try {
    const { readVisionPage } = await import('./readDatasheet')
    const current = await readVisionPage(props.file, target, props.language, controller.signal)
    controller.signal.throwIfAborted()
    page.value = current
    url.value = URL.createObjectURL(current.image)
    message.value = '正在检查本机图像模型…'
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(90000)])
    const result = await recognizeImage(current, signal)
    if (!result) {
      message.value = '本机图像模型不可用，可将下方原图和指令交给 Codex。'
      return
    }
    rows.value = result
    message.value = '本机图像模型已返回候选。'
  } catch (failure) {
    message.value = ''
    error.value = page.value ? '本机图像识别未完成，可改用下方 Codex 入口。'
      : failure instanceof Error ? failure.message : '读取失败，请重试'
  } finally {
    busy.value = false
  }
}

function parse() {
  if (!page.value) return
  try {
    rows.value = candidates(answer.value, page.value)
    message.value = '已读取结果，请逐行核对。'
    answer.value = ''
    error.value = ''
  } catch {
    error.value = '请检查 JSON、页码、行号与字段格式，保留当前候选。'
  }
}

function accept() {
  try {
    const result = applyRows(props.sheet, rows.value)
    emit('update', result)
    message.value = '已采用 ' + selected.value + ' 行，请在下方草稿复查后确认入库。'
    rows.value = rows.value.filter(row => !row.selected)
    error.value = ''
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '无法加入草稿'
  }
}
</script>

<template>
  <details class="vision" :open="!!initial && rows.length > 0">
    <summary v-if="initial">第 {{ first }} 页 · {{ rows.length }} 条待核对</summary>
    <summary v-else>AI 读原图 · 核对封装与电气参数</summary>
    <p v-if="!initial">一次读取一页。图像保留表头与网格线，OCR 独立识别文字。原件只在本机处理。</p>
    <form v-if="!initial" @submit.prevent="read">
      <label>PDF 页码<input v-model.number="number" type="number" required min="1" max="100000" :disabled="busy || disabled"></label>
      <button :disabled="busy || disabled">读取原图并核对</button>
    </form>
    <p v-if="message" role="status">{{ message }}</p>
    <template v-if="page">
      <p v-if="!page.lines.length" class="caution">本页没有可用的 OCR 文字，所有候选均需对照原图。</p>
      <a :href="url" target="_blank" rel="noopener">
        <img :src="url" :alt="'第 ' + page.page + ' 页原图，点击放大'">
        放大第 {{ page.page }} 页
      </a>
      <details v-if="!initial" :open="!busy && !rows.length">
        <summary>交给 Codex 读图</summary>
        <p>确认允许分享后，下载原图并连同指令发给 Codex。指令含本页 OCR 文字。</p>
        <a :href="url" :download="'datasheet-page-' + page.page + '.png'">下载本页 PNG</a>
        <label>读图指令与 OCR 行<textarea :value="visionPrompt(page)" readonly rows="4"
          @focus="($event.target as HTMLTextAreaElement).select()" /></label>
        <label>图像识别结果<textarea v-model="answer" rows="4" maxlength="200000" :disabled="busy || disabled" /></label>
        <button :disabled="busy || disabled || !answer.trim()" @click="parse">与 OCR 交叉核对</button>
      </details>
      <template v-if="rows.length">
        <h4>第 {{ page.page }} 页 · {{ rows.length }} 行候选</h4>
        <p>请先对照表头。勾选采用后，同一 OCR 行的原始提取会被替换。未匹配的行会追加，请检查重复项。</p>
        <label v-for="({ item, warnings }, i) in rows" :key="i" class="candidate">
          <input v-model="rows[i].selected" type="checkbox" :disabled="disabled">
          <span>
            <template v-if="'number' in item">
              <strong>{{ item.packageType || '未标明封装' }} · {{ item.number }} · {{ item.name }}</strong>
              <span>{{ item.description }}</span>
            </template>
            <template v-else>
              <strong>{{ item.variant }} {{ item.name }} · {{ item.unit }}</strong>
              <span class="limits">最小 {{ item.min || '—' }}　标称 {{ item.nom || '—' }}　典型 {{ item.typ || '—' }}　最大 {{ item.max || '—' }}</span>
              <span>条件 {{ item.conditions || '未注明' }}</span>
            </template>
            <small>OCR　{{ item.source || '未匹配' }}</small>
            <small :class="{ caution: warnings.length }">{{ warnings.join(' · ') || '文字可对应，列位仍需复核' }}</small>
          </span>
        </label>
        <button :disabled="disabled || !selected" @click="accept">将选中 {{ selected }} 行加入草稿</button>
      </template>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
  </details>
</template>

<style scoped>
.vision { margin-block: 1rem; padding: .85rem; border: 1px solid #a9cbca; background: #fff; }
summary { color: #205857; font-weight: 600; cursor: pointer; }
form { display: flex; flex-wrap: wrap; align-items: end; gap: .6rem; }
form label { width: 7rem; }
img { display: block; width: 100%; max-height: 18rem; object-fit: contain; background: #edf3f8; }
details details, label { margin-block: .75rem; }
.candidate { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: start; padding-top: .75rem; border-top: 1px solid #d1e1e7; }
.candidate input { width: auto; }
span, small { display: block; line-height: 1.6; }
small { color: #425c74; }
.caution, [role=alert] { color: #903816; }
.limits { color: #205857; font-variant-numeric: tabular-nums; }
textarea { min-width: 0; font: inherit; }
</style>
