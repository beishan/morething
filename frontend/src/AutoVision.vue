<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import VisionReview from './VisionReview.vue'
import { predict, type VisionPlan } from './visionService'
import type { Candidate, VisionPage } from './vision'
import type { Sheet } from './datasheet'

const props = defineProps<{ plan: VisionPlan; file: File; sheet: Sheet; disabled: boolean }>()
const emit = defineEmits<{ busy: [value: boolean]; update: [value: Pick<Sheet, 'pins' | 'parameters'>] }>()
const results = shallowRef<{ data: VisionPage; rows: Candidate[] }[]>([])
const errors = ref<string[]>([])
const running = ref(false)
const message = ref('')
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())

async function run() {
  const signal = controller.signal
  running.value = true
  emit('busy', true)
  try {
    const { readVisionPage } = await import('./readDatasheet')
    for (const [i, page] of props.plan.pages.entries()) {
      signal.throwIfAborted()
      message.value = '正在识别第 ' + page + ' 页（' + (i + 1) + '/' + props.plan.pages.length + '）'
      try {
        const data = await readVisionPage(props.file, page, props.plan.language, signal)
        const rows = await predict(props.plan.settings, data, i + 1, signal)
        signal.throwIfAborted()
        results.value = [...results.value, { data, rows }]
      } catch (failure) {
        signal.throwIfAborted()
        errors.value.push('第 ' + page + ' 页 · ' + (failure instanceof Error ? failure.message : '识别失败'))
        if (errors.value.length >= 2 || (failure instanceof Error && failure.message.includes('配置已更改'))) break
      }
    }
    message.value = '自动识别已结束，收到 ' + results.value.length + ' / ' + props.plan.pages.length + ' 页结果'
  } catch {
    message.value = signal.aborted ? '已停止后续识别，已发出的请求可能计费' : '无法启动自动识别'
  } finally {
    running.value = false
    emit('busy', false)
  }
}
onMounted(run)
</script>

<template>
  <div class="auto">
    <strong>自动读图 · {{ plan.settings.model }}</strong>
    <p role="status">{{ message }}</p>
    <button v-if="running" @click="controller.abort()">停止识别</button>
    <p v-for="error in errors" :key="error" role="alert">{{ error }}</p>
    <p v-if="errors.length">已保留本机草稿。检查配置后可重新识别，或用下方单页工具复核。</p>
    <VisionReview v-for="result in results" :key="result.data.page" :file="file"
      :sheet="sheet" :first="result.data.page" :language="plan.language" :initial="result"
      :peers="results.filter(r => r !== result).flatMap(r => r.rows)" :disabled="disabled"
      @update="value => { result.rows = result.rows.filter(row => !row.selected); emit('update', value) }" />
  </div>
</template>

<style scoped>
.auto { margin-block: 1rem; padding-top: .75rem; border-top: 2px solid #26726f; }
[role=alert] { color: #903816; }
</style>
