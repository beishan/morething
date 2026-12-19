<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { readDetail } from './detail'
import ModuleHeading from './ModuleHeading.vue'
import { csrfHeaders } from './auth'

const emit = defineEmits<{ saved: [] }>()
const props = defineProps<{ projectId?: string; taskId?: string; requirementsRevision: number }>()
const labels = { TODO: '待办', ACTIVE: '进行中', BLOCKED: '阻塞', DONE: '已完成', CANCELLED: '已取消' }
type Status = keyof typeof labels
interface Task {
  id: string
  title: string
  dueDate: string | null
  startDate: string | null
  status: Status
  requirementId: string | null
}
interface RequirementOption { id: string; title: string }

const tasks = ref<Task[]>([])
const view = ref<'list' | 'board'>('list')
const dragging = ref<string | null>(null)
const dropColumn = ref<Status | null>(null)
const movement = ref('')
const boardColumns = computed(() => (Object.keys(labels) as Status[]).map(status => ({
  status,
  title: labels[status],
  tasks: visibleTasks.value.filter(task => task.status === status),
})))
const requirements = ref<RequirementOption[]>([])
const requirementId = ref('')
const filter = ref('all')
const requirementsError = ref(false)
const requirementsLoading = ref(false)
const visibleTasks = computed(() => tasks.value.filter(task => filter.value === 'all'
  || (task.requirementId ?? '') === filter.value))
const requirementNames = computed(() => new Map(requirements.value.map(item => [item.id, item.title])))
const editingId = ref<string | null>(null)
const title = ref('')
const dueDate = ref('')
const startDate = ref('')
const dateError = computed(() => !!startDate.value && !!dueDate.value && startDate.value > dueDate.value)
const status = ref<Status>('TODO')
const busy = ref(false)
const ready = ref(false)
const error = ref('')
const projectId = ref(props.projectId)
const projectName = ref('')
const path = computed(() => `/api/v1/projects/${projectId.value}/tasks`)
const total = computed(() => tasks.value.filter(task => task.status !== 'CANCELLED').length)
const completed = computed(() => tasks.value.filter(task => task.status === 'DONE').length)

async function load() {
  busy.value = true
  error.value = ''
  try {
    if (props.taskId) {
      const task = await readDetail<Task & { projectId: string; projectName: string }>('tasks', props.taskId)
      tasks.value = [task]
      projectName.value = task.projectName
      projectId.value = task.projectId
      ready.value = true
      void loadRequirements()
      return
    }
    const response = await fetch(path.value)
    if (!response.ok) throw new Error('读取任务失败')
    tasks.value = await response.json()
    ready.value = true
  } catch (failure) {
    error.value = props.taskId && failure instanceof Error ? failure.message : '读取任务失败，请重试'
  } finally {
    busy.value = false
  }
}

async function loadRequirements() {
  requirementsLoading.value = true
  requirementsError.value = false
  try {
    const response = await fetch(`/api/v1/projects/${projectId.value}/requirements`)
    if (!response.ok) throw new Error('读取需求失败')
    requirements.value = await response.json()
  } catch {
    requirementsError.value = true
  } finally {
    requirementsLoading.value = false
  }
}

function edit(task?: Task) {
  editingId.value = task?.id ?? null
  title.value = task?.title ?? ''
  dueDate.value = task?.dueDate ?? ''
  startDate.value = task?.startDate ?? ''
  status.value = task?.status ?? 'TODO'
  requirementId.value = task?.requirementId ?? (task || filter.value === 'all' ? '' : filter.value)
}

async function save() {
  if (!title.value.trim() || busy.value || dateError.value) return
  busy.value = true
  error.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const target = editingId.value
    const response = await fetch(target ? `${path.value}/${target}` : path.value, {
      method: target ? 'PUT' : 'POST',
      headers,
      body: JSON.stringify({
        title: title.value.trim(),
        dueDate: dueDate.value || null,
        startDate: startDate.value || null,
        status: status.value,
        requirementId: requirementId.value || null,
      }),
    })
    if (!response.ok) throw new Error('保存失败')
    const saved: Task = await response.json()
    tasks.value = [...tasks.value.filter(task => task.id !== saved.id), saved]
      .sort((a, b) => (a.dueDate ?? '9999-99-99').localeCompare(b.dueDate ?? '9999-99-99')
        || a.id.length - b.id.length || a.id.localeCompare(b.id))
    if (filter.value !== 'all' && (saved.requirementId ?? '') !== filter.value) filter.value = 'all'
    edit()
    emit('saved')
  } catch {
    error.value = '保存失败，请重试'
  } finally {
    busy.value = false
  }
}

function drag(task: Task, event: DragEvent) {
  if (busy.value || editingId.value || !event.dataTransfer) {
    event.preventDefault()
    return
  }
  dragging.value = task.id
  event.dataTransfer.setData('text/plain', task.id)
  event.dataTransfer.effectAllowed = 'move'
}

function clearDrag() {
  dragging.value = null
  dropColumn.value = null
}

function allowDrop(status: Status, event: DragEvent) {
  if (!dragging.value || busy.value) return
  event.preventDefault()
  dropColumn.value = status
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
}

function drop(status: Status) {
  const task = tasks.value.find(item => item.id === dragging.value)
  clearDrag()
  if (task) void move(task, status)
}

function chooseStatus(task: Task, event: Event) {
  const select = event.target as HTMLSelectElement
  const next = select.value as Status
  select.value = task.status
  void move(task, next)
}

async function move(task: Task, next: Status) {
  if (busy.value || editingId.value || task.status === next) return
  busy.value = true
  error.value = ''
  movement.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(`${path.value}/${task.id}/status`, {
      method: 'PATCH',
      headers,
      body: JSON.stringify({ from: task.status, status: next }),
    })
    if (response.status === 409) {
      await load()
      if (!error.value) error.value = '任务状态已在别处修改，已刷新看板。'
      return
    }
    if (!response.ok) throw new Error()
    const updated: Task = await response.json()
    tasks.value = tasks.value.map(item => item.id === updated.id ? updated : item)
    movement.value = `${updated.title}已移至${labels[updated.status]}`
    emit('saved')
  } catch {
    error.value = '移动任务失败，请重试'
  } finally {
    busy.value = false
  }
}

onMounted(() => void load())
watch(() => props.requirementsRevision, loadRequirements, { immediate: !props.taskId })
</script>

<template>
  <div class="tasks">
    <ModuleHeading v-if="taskId" icon="tasks" title="待办详情" :subtitle="projectName || '我的待办'" />
    <h4 v-else>项目任务</h4>
    <p v-if="error" role="alert">{{ error }}</p>
    <button v-if="!ready && !busy" @click="load">重新读取</button>
    <p v-if="!ready && busy" role="status">正在读取任务</p>
    <template v-if="ready">
      <p v-if="requirementsError" role="alert">
        需求列表暂不可用 <button :disabled="requirementsLoading" @click="loadRequirements">重试</button>
      </p>
      <article v-if="taskId" class="surface">
        <span class="pill" :class="tasks[0].status">{{ labels[tasks[0].status] }}</span>
        <h3>{{ tasks[0].title }}</h3>
        <p>所属项目 · {{ projectName }}</p>
        <p v-if="tasks[0].requirementId">所属需求 · {{ requirementNames.get(tasks[0].requirementId) ?? '已关联' }}</p>
        <p>计划开始 · {{ tasks[0].startDate || '未设置' }}</p>
        <p>截止日期 · {{ tasks[0].dueDate || '未设置' }}</p>
        <button v-if="!editingId" :disabled="busy" @click="edit(tasks[0])">编辑任务</button>
      </article>
      <template v-else>
        <div class="actions">
          <button :aria-pressed="view === 'list'" @click="view = 'list'">列表</button>
          <button :aria-pressed="view === 'board'" @click="view = 'board'">看板</button>
        </div>
        <p v-if="movement" role="status">{{ movement }}</p>
        <p v-if="total">{{ completed }} / {{ total }} 已完成 · {{ Math.round(completed / total * 100) }}%</p>
        <p v-else-if="tasks.length">所有任务均已取消</p>
        <p v-else>暂无任务</p>
        <label v-if="requirements.length">
          按需求筛选任务
          <select v-model="filter">
            <option value="all">全部任务</option>
            <option value="">独立任务</option>
            <option v-for="item in requirements" :key="item.id" :value="item.id">{{ item.title }}</option>
          </select>
        </label>
        <p v-if="tasks.length && !visibleTasks.length">没有符合此筛选的任务</p>
        <ul v-if="view === 'list' && visibleTasks.length">
          <li v-for="task in visibleTasks" :key="task.id">
            <span>{{ task.title }} · {{ labels[task.status] }}</span>
            <span v-if="task.requirementId">需求 · {{ requirementNames.get(task.requirementId) ?? '已关联' }}</span>
            <time v-if="task.startDate" :datetime="task.startDate">{{ task.startDate }} 开始</time>
            <time v-if="task.dueDate" :datetime="task.dueDate">{{ task.dueDate }} 截止</time>
            <button :disabled="busy || !!editingId || !!title.trim() || !!dueDate || !!startDate" @click="edit(task)">编辑</button>
          </li>
        </ul>
        <div v-if="view === 'board' && visibleTasks.length" class="board">
          <div v-for="column in boardColumns" :key="column.status" class="column"
            :class="{ 'drop-target': dropColumn === column.status }"
            @dragover="allowDrop(column.status, $event)" @drop.prevent="drop(column.status)">
            <h5>{{ column.title }} <span>{{ column.tasks.length }}</span></h5>
            <ul>
              <li v-for="task in column.tasks" :key="task.id" class="card"
                :draggable="!busy && !editingId" @dragstart="drag(task, $event)" @dragend="clearDrag">
                <strong>{{ task.title }}</strong>
                <span v-if="task.requirementId">{{ requirementNames.get(task.requirementId) ?? '已关联需求' }}</span>
                <time v-if="task.dueDate" :datetime="task.dueDate">{{ task.dueDate }} 截止</time>
                <label>
                  移动任务
                  <select :value="task.status" :disabled="busy || !!editingId"
                    :aria-label="`移动任务 ${task.title}`" @change="chooseStatus(task, $event)">
                    <option v-for="(label, value) in labels" :key="value" :value="value">{{ label }}</option>
                  </select>
                </label>
                <button :disabled="busy || !!editingId || !!title.trim() || !!dueDate || !!startDate"
                  @click="edit(task)">编辑</button>
              </li>
            </ul>
          </div>
        </div>
      </template>
      <form v-if="!taskId || editingId" :class="{ surface: taskId }" @submit.prevent="save">
        <label>{{ editingId ? '编辑任务' : '新任务' }}<input v-model="title" maxlength="160" required :disabled="busy"></label>
        <label>计划开始<input v-model="startDate" type="date" :disabled="busy"></label>
        <label>截止日期<input v-model="dueDate" type="date" :disabled="busy"></label>
        <p v-if="dateError" role="alert">计划开始日期应早于或等于截止日期</p>
        <label v-if="editingId">
          状态
          <select v-model="status" :disabled="busy">
            <option v-for="(label, value) in labels" :key="value" :value="value">{{ label }}</option>
          </select>
        </label>
        <label>
          所属需求
          <select v-model="requirementId" :disabled="busy || requirementsLoading || requirementsError">
            <option value="">独立任务</option>
            <option v-if="requirementId && !requirementNames.has(requirementId)" :value="requirementId">保留当前关联</option>
            <option v-for="item in requirements" :key="item.id" :value="item.id">{{ item.title }}</option>
          </select>
        </label>
        <div class="actions">
          <button type="submit" :disabled="busy || !title.trim() || dateError">{{ editingId ? '保存修改' : '添加任务' }}</button>
          <button v-if="editingId" type="button" :disabled="busy" @click="edit()">取消</button>
        </div>
      </form>
    </template>
  </div>
</template>

<style scoped>
.tasks { margin-top: .75rem; }
ul { padding: 0; list-style: none; }
li, .actions { display: flex; flex-wrap: wrap; align-items: center; gap: .5rem; }
li { padding-block: .5rem; border-bottom: 1px solid #d5dfea; }
li span { overflow-wrap: anywhere; }
time { color: #48596a; }
select { font: inherit; padding: .5rem; }
button[aria-pressed="false"] { background: #e6eef7; color: #214b78; }
.board { display: grid; grid-auto-flow: column; grid-auto-columns: minmax(10rem, 1fr); gap: .75rem; overflow-x: auto; margin: 1rem 0; padding-bottom: .5rem; }
.column { min-height: 8rem; padding: .6rem; background: #f3f6fa; border: 1px solid #d5dfea; border-radius: .6rem; }
.column.drop-target { border-color: #214b78; background: #e6eef7; }
.column h5 { display: flex; justify-content: space-between; gap: .5rem; margin: 0; font-size: .95rem; }
.column ul { margin-bottom: 0; }
.card { display: grid; align-items: start; padding: .6rem; margin-top: .5rem; background: white; border: 1px solid #d5dfea; border-radius: .4rem; overflow-wrap: anywhere; }
.card[draggable="true"] { cursor: grab; }
</style>
