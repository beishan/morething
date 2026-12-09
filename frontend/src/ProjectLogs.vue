<script setup lang="ts">
import { ref, watch } from 'vue'
import { csrfHeaders } from './auth'

const props = defineProps<{ projectId: string; timeZone: string; revision: number }>()
const kinds = { NOTE: '随记', PROGRESS: '进展', ISSUE: '问题', DECISION: '技术决策', TEST: '测试', SUMMARY: '阶段总结' }
type Kind = keyof typeof kinds
interface Entry {
  id: string
  occurredOn: string
  kind: Kind
  content: string
  nextStep: string
}

const entries = ref<Entry[]>([])
const occurredOn = ref(today())
const kind = ref<Kind>('NOTE')
const content = ref('')
const nextStep = ref('')
const busy = ref(false)
const error = ref('')
const ready = ref(false)
const more = ref(false)
const pageSize = 20
const path = `/api/v1/projects/${props.projectId}/logs`

function today() {
  const parts = new Intl.DateTimeFormat('en', {
    timeZone: props.timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts()
  return ['year', 'month', 'day'].map(type => parts.find(part => part.type === type)?.value).join('-')
}

async function fetchPage(append: boolean) {
  const last = append ? entries.value.at(-1) : undefined
  const query = last ? `?beforeDate=${last.occurredOn}&beforeId=${last.id}` : ''
  const response = await fetch(path + query)
  if (!response.ok) throw new Error('读取日志失败，请重试')
  const page: Entry[] = await response.json()
  entries.value = [...(append ? entries.value : []), ...page.slice(0, pageSize)]
  more.value = page.length > pageSize
  ready.value = true
}

async function load(append = false) {
  busy.value = true
  error.value = ''
  try {
    await fetchPage(append)
  } catch {
    error.value = '读取日志失败，请重试'
  } finally {
    busy.value = false
  }
}

async function save() {
  if (busy.value || !content.value.trim()) return
  busy.value = true
  error.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(path, {
      method: 'POST',
      headers,
      body: JSON.stringify({
        occurredOn: occurredOn.value, kind: kind.value, content: content.value, nextStep: nextStep.value,
      }),
    })
    if (!response.ok) throw new Error('保存日志失败，请重试')
    content.value = ''
    nextStep.value = ''
    occurredOn.value = today()
    kind.value = 'NOTE'
    await fetchPage(false)
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '操作失败，请重试'
  } finally {
    busy.value = false
  }
}

watch(() => props.revision, () => void load(), { immediate: true })
</script>

<template>
  <div class="logs">
    <h4>项目日志</h4>
    <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="load()">重新读取</button></p>
    <form @submit.prevent="save">
      <div class="metadata">
        <label>发生日期<input v-model="occurredOn" type="date" required :disabled="busy"></label>
        <label>
          类型
          <select v-model="kind" :disabled="busy">
            <option v-for="(label, value) in kinds" :key="value" :value="value">{{ label }}</option>
          </select>
        </label>
      </div>
      <label>记录内容<textarea v-model="content" required maxlength="10000" rows="3" :disabled="busy" /></label>
      <label>下一步<textarea v-model="nextStep" maxlength="1000" rows="2" :disabled="busy" /></label>
      <button type="submit" :disabled="busy || !content.trim()">保存日志</button>
    </form>
    <p v-if="ready && !entries.length">暂无日志</p>
    <ol v-if="entries.length">
      <li v-for="entry in entries" :key="entry.id">
        <h5><time :datetime="entry.occurredOn">{{ entry.occurredOn }}</time> · {{ kinds[entry.kind] }}</h5>
        <p>{{ entry.content }}</p>
        <template v-if="entry.nextStep">
          <strong>下一步</strong>
          <p>{{ entry.nextStep }}</p>
        </template>
      </li>
    </ol>
    <button v-if="more" :disabled="busy" @click="load(true)">加载更多</button>
  </div>
</template>

<style scoped>
.metadata { display: flex; flex-wrap: wrap; gap: .75rem; }
textarea, select { font: inherit; padding: .5rem; box-sizing: border-box; }
ol { list-style: none; padding: 0; }
li { border-top: 1px solid #d5dfea; }
li p { white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
