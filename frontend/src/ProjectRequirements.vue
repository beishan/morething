<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { csrfHeaders } from './auth'

const emit = defineEmits<{ saved: [] }>()
const props = defineProps<{ projectId: string; versionsRevision: number; ideasRevision: number }>()
const priorities = { REQUIRED: '必须', IMPORTANT: '重要', OPTIONAL: '可选' }
const statuses = {
  DRAFT: '待评估', PLANNED: '已计划', ACTIVE: '开发中', REVIEW: '待验收',
  DONE: '已完成', SHELVED: '暂缓', CANCELLED: '已取消',
}
type Status = keyof typeof statuses
type Priority = keyof typeof priorities
interface Criterion { text: string; passed: boolean }
interface Requirement {
  id: string
  title: string
  description: string
  priority: Priority
  status: Status
  criteria: Criterion[]
  projectVersionId: string | null
  sourceIdeaId: string | null
  version: number
}

const path = `/api/v1/projects/${props.projectId}/requirements`
const requirements = ref<Requirement[]>([])
const versions = ref<{ id: string; name: string }[]>([])
const versionNames = computed(() => new Map(versions.value.map(item => [item.id, item.name])))
const versionsError = ref(false)
const projectVersionId = ref('')
const editing = ref<Requirement | null>(null)
const busy = ref(false)
const ready = ref(false)
const error = ref('')
const title = ref('')
const description = ref('')
const priority = ref<Priority>('REQUIRED')
const status = ref<Status>('DRAFT')
const statusFilter = ref<Status | ''>('')
const visibleRequirements = computed(() => requirements.value.filter(
  item => !statusFilter.value || item.status === statusFilter.value,
))
const criteria = ref<Criterion[]>([])
const pendingAcceptance = computed(() => status.value === 'DONE' && criteria.value.some(item => !item.passed))

async function load(keepDraft = false) {
  busy.value = true
  error.value = ''
  try {
    const response = await fetch(path)
    if (!response.ok) throw new Error('读取需求失败')
    requirements.value = await response.json()
    ready.value = true
    if (keepDraft && editing.value) {
      const latest = requirements.value.find(item => item.id === editing.value?.id)
      if (latest) {
        // Show the latest source alongside the draft before the user retries.
        editing.value = latest
      }
    }
  } catch {
    error.value = '读取需求失败，请重试'
  } finally {
    busy.value = false
  }
}

async function loadVersions() {
  versionsError.value = false
  try {
    const response = await fetch(`/api/v1/projects/${props.projectId}/versions`)
    if (!response.ok) throw new Error()
    versions.value = await response.json()
  } catch {
    versionsError.value = true
  }
}

function edit(item: Requirement | null) {
  editing.value = item
  projectVersionId.value = item?.projectVersionId ?? ''
  title.value = item?.title ?? ''
  description.value = item?.description ?? ''
  priority.value = item?.priority ?? 'REQUIRED'
  status.value = item?.status ?? 'DRAFT'
  criteria.value = item?.criteria.map(criterion => ({ ...criterion })) ?? []
  error.value = ''
}

async function save() {
  if (busy.value || pendingAcceptance.value || !title.value.trim() || criteria.value.some(item => !item.text.trim())) return
  busy.value = true
  error.value = ''
  const target = editing.value
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(target ? `${path}/${target.id}` : path, {
      method: target ? 'PUT' : 'POST',
      headers,
      body: JSON.stringify({
        title: title.value,
        description: description.value,
        priority: priority.value,
        status: target ? status.value : undefined,
        criteria: criteria.value,
        version: target?.version,
        projectVersionId: projectVersionId.value || null,
      }),
    })
    if (response.status === 409) {
      error.value = '这条需求已在别处修改。重新读取后可在下方比对最新内容，再决定是否保存当前草稿。'
      return
    }
    if (response.status === 422) {
      error.value = '还有待验收的条件，通过全部条件后才能完成需求。'
      return
    }
    if (!response.ok) throw new Error('保存失败')
    const saved: Requirement = await response.json()
    requirements.value = target
      ? requirements.value.map(item => item.id === saved.id ? saved : item)
      : [...requirements.value, saved]
    if (statusFilter.value && statusFilter.value !== saved.status) statusFilter.value = ''
    edit(null)
    emit('saved')
  } catch {
    error.value = '保存需求失败，请重试'
  } finally {
    busy.value = false
  }
}

onMounted(() => void load())
watch(() => props.ideasRevision, () => {
  if (!busy.value) void load()
})
watch(() => props.versionsRevision, loadVersions, { immediate: true })
</script>

<template>
  <div class="requirements">
    <h4>功能需求与验收</h4>
    <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="load(true)">重新读取</button></p>
    <p v-if="busy && !ready" role="status">正在读取需求</p>
    <template v-if="ready">
      <p v-if="!requirements.length">暂无需求</p>
      <label v-if="requirements.length">
        按状态筛选需求
        <select v-model="statusFilter">
          <option value="">全部需求</option>
          <option v-for="(label, value) in statuses" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <p v-if="requirements.length && !visibleRequirements.length">没有符合此状态的需求</p>
      <article v-for="item in visibleRequirements" :key="item.id">
        <h5>{{ item.title }} · {{ priorities[item.priority] }} · {{ statuses[item.status] }}</h5>
        <p v-if="item.sourceIdeaId">来源 · 项目灵感</p>
        <p v-if="item.projectVersionId">目标版本 · {{ versionNames.get(item.projectVersionId) ?? '已关联' }}</p>
        <p v-if="item.description">{{ item.description }}</p>
        <p v-if="item.criteria.length">
          验收 {{ item.criteria.filter(criterion => criterion.passed).length }} / {{ item.criteria.length }}
        </p>
        <ul v-if="item.criteria.length">
          <li v-for="(criterion, index) in item.criteria" :key="index">
            {{ criterion.passed ? '已通过' : '待验收' }} · {{ criterion.text }}
          </li>
        </ul>
        <button :disabled="busy || !!editing || !!title || !!description || criteria.length > 0"
          @click="edit(item)">编辑与验收</button>
      </article>
      <form @submit.prevent="save">
        <label>{{ editing ? '编辑需求' : '新需求' }}<input v-model="title" maxlength="160" required :disabled="busy"></label>
        <label>预期效果<textarea v-model="description" maxlength="10000" rows="3" :disabled="busy" /></label>
        <label>
          优先级
          <select v-model="priority" :disabled="busy">
            <option v-for="(label, value) in priorities" :key="value" :value="value">{{ label }}</option>
          </select>
        </label>
        <p v-if="versionsError" role="alert">版本列表暂不可用 <button type="button" @click="loadVersions">重试</button></p>
        <label>
          目标版本
          <select v-model="projectVersionId" :disabled="busy || versionsError">
            <option value="">未安排</option>
            <option v-if="projectVersionId && !versionNames.has(projectVersionId)" :value="projectVersionId">保留当前版本</option>
            <option v-for="version in versions" :key="version.id" :value="version.id">{{ version.name }}</option>
          </select>
        </label>
        <label v-if="editing">
          需求状态
          <select v-model="status" :disabled="busy">
            <option v-for="(label, value) in statuses" :key="value" :value="value">{{ label }}</option>
          </select>
        </label>
        <p v-if="pendingAcceptance" role="alert">通过全部验收条件后才能标记为已完成</p>
        <fieldset v-if="criteria.length">
          <legend>验收清单</legend>
          <div v-for="(criterion, index) in criteria" :key="index" class="criterion">
            <label>
              验收条件 {{ index + 1 }}
              <input v-model="criterion.text" maxlength="500" required :disabled="busy"
                @input="criterion.passed = false">
            </label>
            <label v-if="editing" class="passed">
              <input v-model="criterion.passed" type="checkbox" :disabled="busy">已通过
            </label>
            <button type="button" :disabled="busy" @click="criteria.splice(index, 1)">移除</button>
          </div>
        </fieldset>
        <div class="actions">
          <button type="button" :disabled="busy || criteria.length >= 40"
            @click="criteria.push({ text: '', passed: false })">添加验收条件</button>
          <button type="submit" :disabled="busy || pendingAcceptance || !title.trim() || criteria.some(item => !item.text.trim())">
            {{ editing ? '保存修改' : '创建需求' }}
          </button>
          <button v-if="editing" type="button" :disabled="busy" @click="edit(null)">取消</button>
        </div>
      </form>
    </template>
  </div>
</template>

<style scoped>
article { border-block-start: 1px solid #d5dfea; padding-bottom: 1rem; }
article p, article li { white-space: pre-wrap; overflow-wrap: anywhere; }
textarea, select { padding: .5rem; font: inherit; }
.criterion { display: grid; gap: .5rem; margin-block: .75rem; }
.passed, .actions { display: flex; align-items: center; flex-wrap: wrap; gap: .5rem; }
.passed input { width: auto; }
</style>
