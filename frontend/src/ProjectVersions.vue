<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { csrfHeaders } from './auth'

const props = defineProps<{ projectId: string }>()
const emit = defineEmits<{ saved: [] }>()
const path = `/api/v1/projects/${props.projectId}/versions`
const statuses = { PLANNED: '计划中', RELEASED: '已发布' }
type Status = keyof typeof statuses
interface Version {
  id: string
  name: string
  notes: string
  targetDate: string | null
  status: Status
  releasedAt: string | null
}

const versions = ref<Version[]>([])
const selected = ref<string | null>(null)
const name = ref('')
const notes = ref('')
const date = ref('')
const status = ref<Status>('PLANNED')
const busy = ref(false)
const error = ref('')

async function load() {
  busy.value = true
  error.value = ''
  try {
    const response = await fetch(path)
    if (!response.ok) throw new Error()
    versions.value = await response.json()
  } catch {
    error.value = '读取项目版本失败，请重试'
  } finally {
    busy.value = false
  }
}

function edit(version?: Version) {
  selected.value = version?.id ?? null
  name.value = version?.name ?? ''
  notes.value = version?.notes ?? ''
  date.value = version?.targetDate ?? ''
  status.value = version?.status ?? 'PLANNED'
}

async function save() {
  busy.value = true
  error.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(selected.value ? `${path}/${selected.value}` : path, {
      method: selected.value ? 'PUT' : 'POST',
      headers,
      body: JSON.stringify({ name: name.value, notes: notes.value, targetDate: date.value || null, status: status.value }),
    })
    if (response.status === 409) {
      error.value = '该项目已存在同名版本'
      return
    }
    if (!response.ok) throw new Error()
    edit()
    emit('saved')
    await load()
  } catch {
    error.value = '保存版本失败，请重试'
  } finally {
    busy.value = false
  }
}

onMounted(() => void load())
</script>

<template>
  <div>
    <h4>版本计划</h4>
    <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="load">重新读取</button></p>
    <p v-else-if="!versions.length" role="status">{{ busy ? '正在读取版本' : '暂无版本' }}</p>
    <article v-for="version in versions" :key="version.id">
      <h5>{{ version.name }} · {{ statuses[version.status] }}</h5>
      <p v-if="version.targetDate">目标日期 <time :datetime="version.targetDate">{{ version.targetDate }}</time></p>
      <p v-if="version.releasedAt">实际发布 {{ new Date(version.releasedAt).toLocaleDateString() }}</p>
      <p v-if="version.notes">{{ version.notes }}</p>
      <button type="button" :disabled="busy || !!selected || !!name || !!notes || !!date" @click="edit(version)">编辑版本</button>
    </article>
    <form @submit.prevent="save">
      <label>版本名称<input v-model="name" maxlength="80" required :disabled="busy"></label>
      <label>目标日期<input v-model="date" type="date" :disabled="busy"></label>
      <label>范围与发布说明<textarea v-model="notes" rows="3" maxlength="10000" :disabled="busy" /></label>
      <label v-if="selected">
        状态
        <select v-model="status" :disabled="busy">
          <option v-for="(label, value) in statuses" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <div class="actions">
        <button type="submit" :disabled="busy || !name.trim()">{{ selected ? '保存版本' : '添加版本' }}</button>
        <button v-if="selected" type="button" :disabled="busy" @click="edit()">取消</button>
      </div>
    </form>
  </div>
</template>

<style scoped>
article { border-top: 1px solid #d5dfea; padding-bottom: .75rem; }
article p { white-space: pre-wrap; overflow-wrap: anywhere; }
textarea, select { font: inherit; padding: .5rem; }
.actions { display: flex; gap: .5rem; flex-wrap: wrap; }
</style>
