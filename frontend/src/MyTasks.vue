<script setup lang="ts">
import ModuleHeading from './ModuleHeading.vue'
import { ref, watch } from 'vue'

const props = defineProps<{ revision: number }>()
const windows = { TODAY: '今天', OVERDUE: '逾期', UPCOMING: '未来七天', UNSCHEDULED: '未排期' }
const statuses = { TODO: '待办', ACTIVE: '进行中', BLOCKED: '阻塞' }
type Window = keyof typeof windows
interface Task {
  id: string
  title: string
  projectName: string
  startDate: string | null
  dueDate: string | null
  status: keyof typeof statuses
}

const selected = ref<Window>('TODAY')
const tasks = ref<Task[]>([])
const busy = ref(false)
const failed = ref(false)
const more = ref(false)
const pageSize = 20
let requestNumber = 0

async function load(append = false) {
  const request = ++requestNumber
  const offset = append ? tasks.value.length : 0
  busy.value = true
  failed.value = false
  try {
    const response = await fetch(`/api/v1/tasks?window=${selected.value}&offset=${offset}`)
    if (!response.ok) throw new Error('读取任务失败')
    const page: Task[] = await response.json()
    if (request !== requestNumber) return
    tasks.value = [...tasks.value.slice(0, offset), ...page.slice(0, pageSize)]
    more.value = page.length > pageSize
  } catch {
    if (request === requestNumber) failed.value = true
  } finally {
    if (request === requestNumber) busy.value = false
  }
}

function select(value: Window) {
  selected.value = value
  tasks.value = []
  more.value = false
  void load()
}

watch(() => props.revision, () => void load(), { immediate: true })
</script>

<template>
  <section aria-labelledby="my-tasks-title">
    <ModuleHeading id="my-tasks-title" icon="tasks" title="我的待办" subtitle="按日程查看项目任务">
      <button :disabled="busy" @click="load()">刷新待办</button>
    </ModuleHeading>
    <div class="switches">
      <button v-for="(label, value) in windows" :key="value" :aria-pressed="selected === value"
        @click="select(value)">{{ label }}</button>
    </div>
    <p v-if="failed" role="alert">读取任务失败 <button @click="load()">重试</button></p>
    <p v-else-if="!tasks.length" role="status">{{ busy ? '正在读取任务' : '没有符合条件的待办' }}</p>
    <ul v-if="tasks.length">
      <li v-for="task in tasks" :key="task.id">
        <span class="pill" :class="task.status">{{ statuses[task.status] }}</span>
        <strong>{{ task.title }}</strong>
        <p class="muted">{{ task.projectName }}</p>
        <p v-if="task.startDate || task.dueDate" class="dates">
          <time v-if="task.startDate" :datetime="task.startDate">{{ task.startDate }} 开始</time>
          <time v-if="task.dueDate" :datetime="task.dueDate">{{ task.dueDate }} 截止</time>
        </p>
      </li>
    </ul>
    <button v-if="more" :disabled="busy" @click="load(true)">加载更多</button>
  </section>
</template>

<style scoped>
.dates { display: flex; flex-wrap: wrap; gap: .5rem; }
.pill { float: right; margin-left: 12px; }
.dates { font-size: 13px; }
li:last-child { border: 0; }
ul { list-style: none; padding: 0; }
li { display: flow-root; border-bottom: 1px solid #d5dfea; padding: .75rem 0; overflow-wrap: anywhere; }
li p { margin: .35rem 0 0; }
</style>
