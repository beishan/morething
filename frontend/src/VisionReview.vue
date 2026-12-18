<script setup lang="ts">
import { computed, inject, type ComputedRef, onBeforeUnmount, ref, shallowRef } from 'vue'
import type { ScanOptions } from './readDatasheet'
import type { Sheet } from './datasheet'
import { assess, type SpecComparison } from './visionReview'
import { applyRows, candidates, recognizeImage, visionPrompt, type Candidate, type VisionPage } from './vision'

const props = defineProps<{
  peers?: Candidate[]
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
const filter = ref('all')
const zoom = ref(100)
const compareElectrical = inject<ComputedRef<SpecComparison | undefined>>('compareElectrical')
const reviewed = computed(() => assess(rows.value, props.sheet, props.peers, compareElectrical?.value))
const visible = computed(() => reviewed.value.filter(r => {
  if (filter.value === 'conflict') return r.issues.length
  if (filter.value === 'low') return r.confidence === '低'
  if (filter.value === 'selected') return rows.value[r.index].selected
  return true
}))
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
  filter.value = 'all'
  zoom.value = 100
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
    filter.value = 'all'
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
    filter.value = 'all'
    error.value = ''
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '无法加入草稿'
  }
}
</script>

<template>
  <details class="vision" :open="!!initial">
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
      <details v-if="!initial" :open="!busy && !rows.length">
        <summary>交给 Codex 读图</summary>
        <p>确认允许分享后，下载原图并连同指令发给 Codex。指令含本页 OCR 文字。</p>
        <a :href="url" :download="'datasheet-page-' + page.page + '.png'">下载本页 PNG</a>
        <label>读图指令与 OCR 行<textarea :value="visionPrompt(page)" readonly rows="4"
          @focus="($event.target as HTMLTextAreaElement).select()" /></label>
        <label>图像识别结果<textarea v-model="answer" rows="4" maxlength="200000" :disabled="busy || disabled" /></label>
        <button :disabled="busy || disabled || !answer.trim()" @click="parse">与 OCR 交叉核对</button>
      </details>
      <div class="compare" :key="page.page">
        <div class="original">
          <div class="bar">
            <strong>原图 · 第 {{ page.page }} 页</strong>
            <button aria-label="缩小" :disabled="zoom <= 75" @click="zoom -= 25">−</button>
            <button aria-label="重置缩放" @click="zoom = 100">{{ zoom }}%</button>
            <button aria-label="放大" :disabled="zoom >= 300" @click="zoom += 25">＋</button>
            <a :href="url" target="_blank" rel="noopener">新窗口</a>
          </div>
          <div class="viewport" tabindex="0" aria-label="原图滚动区域">
            <img :src="url" :alt="'第 ' + page.page + ' 页原图'" :style="{ width: zoom + '%' }">
          </div>
        </div>
        <div class="review">
          <div class="bar">
            <strong>识别结果 · {{ rows.length }} 行</strong>
            <select v-model="filter" aria-label="筛选审核行">
              <option value="all">全部</option>
              <option value="conflict">冲突 {{ reviewed.filter(r => r.issues.length).length }}</option>
              <option value="low">低可信度 {{ reviewed.filter(r => r.confidence === '低').length }}</option>
              <option value="selected">已选 {{ selected }}</option>
            </select>
          </div>
          <small>可信度按 OCR 文字匹配及冲突判断，仍需核对表头和列位。</small>
          <div class="list" tabindex="0" aria-label="候选行">
            <p v-if="!visible.length">{{ rows.length ? '当前筛选没有匹配行' : '暂无待核对行' }}</p>
            <label v-for="{ item, warnings, index, issues, confidence } in visible" :key="index" class="candidate"
              :class="{ chosen: rows[index].selected }">
              <input v-model="rows[index].selected" type="checkbox" :disabled="disabled">
              <span>
                <small class="grade" :data-level="confidence">可信度 {{ confidence }}</small>
                <small v-if="issues.length" class="issue">冲突 · {{ issues.join(' · ') }}</small>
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
          </div>
          <button v-if="rows.length" :disabled="disabled || !selected" @click="accept">将选中 {{ selected }} 行加入草稿</button>
          <small v-if="selected > visible.filter(r => rows[r.index].selected).length">包含筛选隐藏的已选行</small>
        </div>
      </div>
    </template>
    <p v-if="error" role="alert">{{ error }}</p>
  </details>
</template>

<style scoped>
.vision { margin-block: 1rem; padding: .85rem; border: 1px solid #a9cbca; background: #fff; }
summary { color: #205857; font-weight: 600; cursor: pointer; }
form { display: flex; flex-wrap: wrap; align-items: end; gap: .6rem; }
form label { width: 7rem; }
.vision { container-type: inline-size; }
.compare { display: grid; gap: 1rem; grid-template-columns: minmax(0, 3fr) minmax(0, 2fr); }
.original, .review { min-width: 0; display: flex; flex-direction: column; gap: .55rem; height: 72vh; }
.bar { display: flex; align-items: center; gap: .4rem; flex-wrap: wrap; min-height: 2.3rem; color: #164f53; }
.bar strong { margin-right: auto; }
.bar button, select { padding: .35rem .55rem; color: #154f57; background: #e1f1ef; font: inherit; border: 0; }
.bar a { font-size: .88rem; color: #214b78; }
.viewport, .list { overflow: auto; flex: 1; overscroll-behavior: contain; min-height: 0; }
.viewport { background: #e6edf2; border: 1px solid #cedde6; }
img { display: block; margin: auto; max-width: none; }
.list .candidate { padding: .7rem .45rem; margin: 0; cursor: pointer; }
.candidate:hover { background: #f4f8fb; }
.candidate.chosen { background: #e5f4f0; box-shadow: inset 3px 0 #26726f; }
.grade { display: inline-block; padding: .05rem .45rem; color: #175749; background: #d9f2ea; border-radius: .25rem; }
.grade[data-level="中"] { background: #fff2d3; color: #795000; }
.grade[data-level="低"], .issue { background: #fce8e2; color: #8c2d17; }
.candidate strong { display: block; margin-block: .25rem; }
@container (max-width: 48rem) {
  .compare { grid-template-columns: minmax(0, 1fr); }
  .original { height: 36vh; }
  .review { height: 52vh; }
  .bar { font-size: .85rem; }
  .viewport, .list { overscroll-behavior: auto; }
}
details details, label { margin-block: .75rem; }
.candidate { display: grid; grid-template-columns: auto minmax(0, 1fr); align-items: start; padding-top: .75rem; border-top: 1px solid #d1e1e7; }
.candidate input { width: auto; }
span, small { display: block; line-height: 1.6; }
small { color: #425c74; }
.caution, [role=alert] { color: #903816; }
.limits { color: #205857; font-variant-numeric: tabular-nums; }
textarea { min-width: 0; font: inherit; }
</style>
