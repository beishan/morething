<script setup lang="ts">
import { readDetail } from './detail'
import ModuleHeading from './ModuleHeading.vue'
import { ref, useId, watch } from 'vue'
import { csrfHeaders } from './auth'

const props = defineProps<{ projectId?: string; revision?: number; entryId?: string }>()
const emit = defineEmits<{ converted: []; changed: []; requirementCreated: []; unassigned: [] }>()
const headingId = useId()
const labels = { INBOX: '待整理', SHELVED: '暂存', DISCARDED: '已放弃', ADOPTED: '已采纳' }
const conversion = ref<Idea | null>(null)
const conversionTarget = ref<'project' | 'requirement'>('project')
const conversionName = ref('')
type Status = keyof typeof labels
interface Idea {
  id: string
  content: string
  status: Status
  createdAt: string
}

const status = ref<Status>('INBOX')
const ideas = ref<Idea[]>([])
const draft = ref('')
const editing = ref<Idea | null>(null)
const editContent = ref('')
const editStatus = ref<Status>('INBOX')
const busy = ref(false)
const error = ref('')
const hasMore = ref(false)
const pageSize = 20

async function loadPage(offset = 0) {
  if (props.entryId) {
    ideas.value = [await readDetail<Idea>('ideas', props.entryId)]
    return
  }
  const query = new URLSearchParams({ status: status.value, offset: String(offset) })
  if (props.projectId) query.set('projectId', props.projectId)
  const response = await fetch(`/api/v1/ideas?${query}`)
  if (!response.ok) throw new Error('读取灵感失败，请确认登录状态后重试')
  const page: Idea[] = await response.json()
  hasMore.value = page.length > pageSize
  ideas.value = [...ideas.value.slice(0, offset), ...page.slice(0, pageSize)]
}

async function run(operation: () => Promise<void>) {
  busy.value = true
  error.value = ''
  try {
    await operation()
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '操作失败，请重试'
  } finally {
    busy.value = false
  }
}

function selectStatus(next: Status) {
  if (busy.value) return
  conversion.value = null
  status.value = next
  editing.value = null
  ideas.value = []
  hasMore.value = false
  void run(() => loadPage())
}

function startEdit(idea: Idea) {
  editing.value = idea
  editContent.value = idea.content
  editStatus.value = idea.status === 'ADOPTED' ? 'INBOX' : idea.status
}

async function save() {
  const target = editing.value
  const content = (target ? editContent.value : draft.value).trim()
  if (!content) return
  await run(async () => {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(target ? `/api/v1/ideas/${target.id}` : '/api/v1/ideas', {
      method: target ? 'PUT' : 'POST',
      headers,
      body: JSON.stringify({ content, status: target ? editStatus.value : 'INBOX',
        projectId: target ? undefined : props.projectId }),
    })
    if (!response.ok) throw new Error('保存灵感失败，请重试')
    emit('changed')
    if (target) editing.value = null
    else {
      draft.value = ''
      status.value = 'INBOX'
    }
    await loadPage()
  })
}

function startConversion(idea: Idea, target: 'project' | 'requirement') {
  editing.value = null
  conversion.value = idea
  conversionTarget.value = target
  conversionName.value = idea.content.split('\n')[0].slice(0, target === 'project' ? 120 : 160)
}

async function convertIdea() {
  const idea = conversion.value
  if (!idea || !conversionName.value.trim()) return
  await run(async () => {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const toRequirement = conversionTarget.value === 'requirement'
    const path = toRequirement
      ? `/api/v1/projects/${props.projectId}/requirements/from-idea/${idea.id}`
      : `/api/v1/ideas/${idea.id}/project`
    const title = conversionName.value.trim()
    const response = await fetch(path, {
      method: 'POST',
      headers,
      body: JSON.stringify(toRequirement ? { title } : { name: title }),
    })
    if (!response.ok) throw new Error(toRequirement ? '转为需求失败，请重试' : '立项失败，请重试')
    if (toRequirement) emit('requirementCreated')
    else emit('converted')
    emit('changed')
    conversion.value = null
    status.value = 'ADOPTED'
    ideas.value = []
    hasMore.value = false
    await loadPage()
  })
}

async function unassign(idea: Idea) {
  await run(async () => {
    const response = await fetch(`/api/v1/ideas/${idea.id}/unassign`, {
      method: 'PUT', headers: await csrfHeaders(),
    })
    if (!response.ok) throw new Error('移回全局收集箱失败，请重试')
    ideas.value = ideas.value.filter(item => item.id !== idea.id)
    emit('unassigned')
    await loadPage()
  })
}

watch(() => props.revision, () => void run(() => loadPage()), { immediate: true })
</script>

<template>
  <section :class="{ embedded: projectId }" :aria-labelledby="headingId">
    <h4 v-if="projectId" :id="headingId">项目灵感</h4>
    <ModuleHeading v-else :id="headingId" icon="ideas" :title="entryId ? '灵感详情' : '灵感收集箱'"
      :subtitle="entryId ? '查看、编辑或转为项目' : '记录想法，整理后转为项目'" />
    <form v-if="conversion" @submit.prevent="convertIdea">
      <label>{{ conversionTarget === 'project' ? '项目名称' : '需求标题' }}
        <input v-model="conversionName" :maxlength="conversionTarget === 'project' ? 120 : 160" required :disabled="busy">
      </label>
      <div class="actions">
        <button :disabled="busy || !conversionName.trim()" type="submit">
          {{ conversionTarget === 'project' ? '创建项目' : '创建需求' }}
        </button>
        <button :disabled="busy" type="button" @click="conversion = null">取消</button>
      </div>
    </form>
    <form v-else-if="!editing && !entryId" @submit.prevent="save">
      <label>随手记<textarea v-model="draft" placeholder="记下一个想法…" rows="3" maxlength="10000" required /></label>
      <button :disabled="busy || !draft.trim()" type="submit">保存灵感</button>
    </form>
    <form v-else-if="editing" @submit.prevent="save">
      <label>编辑灵感<textarea v-model="editContent" rows="4" maxlength="10000" required /></label>
      <label v-if="editing.status !== 'ADOPTED'">
        状态
        <select v-model="editStatus">
          <option v-for="value in (['INBOX', 'SHELVED', 'DISCARDED'] as const)" :key="value" :value="value">{{ labels[value] }}</option>
        </select>
      </label>
      <div class="actions">
        <button :disabled="busy || !editContent.trim()" type="submit">保存修改</button>
        <button :disabled="busy" type="button" @click="editing = null">取消</button>
      </div>
    </form>
    <div v-if="!entryId" class="switches" aria-label="筛选灵感">
      <button v-for="(label, value) in labels" :key="value" :disabled="busy"
        :aria-pressed="status === value" @click="selectStatus(value)">{{ label }}</button>
    </div>
    <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="run(() => loadPage())">重新读取</button></p>
    <p v-else-if="!ideas.length" role="status">{{ busy ? '正在读取灵感' : '这个列表里还没有灵感' }}</p>
    <ul v-if="ideas.length">
      <li v-for="idea in ideas" :key="idea.id">
        <span v-if="entryId" class="pill">{{ labels[idea.status] }}</span>
        <p>{{ idea.content }}</p>
        <div class="actions">
          <time :datetime="idea.createdAt">{{ new Date(idea.createdAt).toLocaleString() }}</time>
          <button :disabled="busy || !!conversion || !!editing" @click="startEdit(idea)">编辑</button>
          <button v-if="idea.status !== 'ADOPTED'" :disabled="busy || !!conversion || !!editing"
            @click="startConversion(idea, 'project')">转为项目</button>
          <button v-if="projectId && idea.status !== 'ADOPTED'" :disabled="busy || !!conversion || !!editing"
            @click="startConversion(idea, 'requirement')">转为需求</button>
          <button v-if="projectId" :disabled="busy || !!conversion || !!editing"
            @click="unassign(idea)">移回全局收集箱</button>
        </div>
      </li>
    </ul>
    <button v-if="hasMore" :disabled="busy" @click="run(() => loadPage(ideas.length))">加载更多</button>
  </section>
</template>

<style scoped>
.embedded { border: 0; padding: 0; }
textarea, select {
  box-sizing: border-box;
  width: 100%;
  padding: .65rem;
  border: 1px solid #aebdcd;
  border-radius: .4rem;
  font: inherit;
}
.actions { display: flex; flex-wrap: wrap; gap: .5rem; align-items: center; }
.switches { margin-top: 20px; }
li .actions time { margin-right: auto; }
li p { font-size: 16px; }
li:last-child { padding-bottom: 0; }
ul { list-style: none; padding: 0; }
li { border-top: 1px solid #d5dfea; padding-bottom: .75rem; }
li p { white-space: pre-wrap; overflow-wrap: anywhere; }
time { color: #48596a; font-size: .875rem; }
</style>
