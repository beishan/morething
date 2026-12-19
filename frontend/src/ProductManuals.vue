<script setup lang="ts">
import { onMounted, ref } from 'vue'
import AttachmentList from './AttachmentList.vue'
import { saveManualResource } from './manuals'

const props = defineProps<{ productId: string }>()
interface Manual { id: string; title: string; content: string }
const path = `/api/v1/products/${props.productId}/manuals`
const manuals = ref<Manual[]>([])
const opened = ref<string[]>([])
const selected = ref<Manual | null>(null)
const title = ref('')
const content = ref('')
const ready = ref(false)
const busy = ref(false)
const error = ref('')

async function load() {
  busy.value = true
  error.value = ''
  try {
    const response = await fetch(path)
    if (!response.ok) throw new Error()
    manuals.value = await response.json()
    ready.value = true
  } catch {
    error.value = '读取说明书失败，请重试'
  } finally {
    busy.value = false
  }
}

function edit(manual?: Manual) {
  selected.value = manual ?? null
  title.value = manual?.title ?? ''
  content.value = manual?.content ?? ''
}

async function save() {
  if (busy.value || !title.value.trim()) return
  busy.value = true
  error.value = ''
  const current = selected.value
  try {
    const saved = await saveManualResource<Manual>(current ? `${path}/${current.id}` : path,
      current ? 'PUT' : 'POST', { title: title.value, content: content.value })
    manuals.value = current
      ? manuals.value.map(manual => manual.id === saved.id ? saved : manual)
      : [...manuals.value, saved]
    edit()
  } catch {
    error.value = '保存说明书失败，请重试'
  } finally {
    busy.value = false
  }
}

onMounted(() => void load())
</script>

<template>
  <p v-if="error" role="alert">{{ error }} <button v-if="!ready" :disabled="busy" @click="load">重新读取</button></p>
  <p v-if="busy && !ready" role="status">正在读取说明书</p>
  <template v-if="ready">
    <p v-if="!manuals.length">暂无说明书</p>
    <details v-for="manual in manuals" :key="manual.id" @toggle="event => {
      if ((event.target as HTMLDetailsElement).open && !opened.includes(manual.id)) opened.push(manual.id)
    }">
      <summary>{{ manual.title }}</summary>
      <p v-if="manual.content" class="body-copy">{{ manual.content }}</p>
      <AttachmentList v-if="opened.includes(manual.id)" ordered :path="`${path}/${manual.id}/files`" />
      <button :disabled="busy || !!selected || !!title || !!content" @click="edit(manual)">编辑说明书</button>
    </details>
    <form @submit.prevent="save">
      <label>{{ selected ? '编辑标题' : '新说明书标题' }}
        <input v-model="title" maxlength="160" required :disabled="busy">
      </label>
      <label>说明书正文
        <textarea v-model="content" maxlength="50000" rows="6" :disabled="busy" />
      </label>
      <div class="actions">
        <button type="submit" :disabled="busy || !title.trim()">
          {{ selected ? '保存修改' : '添加说明书' }}
        </button>
        <button v-if="selected || title || content" type="button" :disabled="busy" @click="edit()">取消</button>
      </div>
    </form>
  </template>
</template>

<style scoped>
form { margin-top: 1rem; }
details { margin-block: .75rem; }
.body-copy { white-space: pre-wrap; overflow-wrap: anywhere; }
textarea { font: inherit; padding: .65rem; }
.actions { display: flex; flex-wrap: wrap; gap: .5rem; }
</style>
