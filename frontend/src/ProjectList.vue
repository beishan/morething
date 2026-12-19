<script setup lang="ts">
import { readDetail } from './detail'
import Glyph from './Glyph.vue'
import ModuleHeading from './ModuleHeading.vue'
import { ref, useId, watch } from 'vue'
import { csrfHeaders } from './auth'
import ProjectTasks from './ProjectTasks.vue'
import ProjectLogs from './ProjectLogs.vue'
import ProjectRequirements from './ProjectRequirements.vue'
import ProjectProfileForm from './ProjectProfileForm.vue'
import ProjectVersions from './ProjectVersions.vue'
import IdeaInbox from './IdeaInbox.vue'
import { projectStatuses as labels, type Project, type ProjectStatus } from './project'

const props = defineProps<{ timeZone: string; revision: number; entryId?: string }>()
const emit = defineEmits<{ tasksChanged: []; ideaUnassigned: []; ideaConverted: [] }>()

const headingId = useId()
const projects = ref<Project[]>([])
const current = ref<string | null>(null)
const visited = ref(new Set<string>())

function openProject(id: string | null) {
  if (id) visited.value.add(id)
  current.value = id
  window.scrollTo(0, 0)
}

const archived = ref(false)
const keyword = ref('')
const query = ref('')
let listRequest = 0
const creating = ref(false)
const editing = ref<string | null>(null)
const pausing = ref<string | null>(null)
const pauseReason = ref('')
const resumeNote = ref('')
const logRevisions = ref<Record<string, number>>({})

function saveProfile(project: Project) {
  if (creating.value) {
    keyword.value = ''
    query.value = ''
    projects.value = [project, ...projects.value.filter(item => item.id !== project.id)]
    void load()
  } else {
    projects.value = projects.value.map(item => item.id === project.id ? project : item)
  }
  creating.value = false
  editing.value = null
  emit('tasksChanged')
}
const openedVersions = ref<string[]>([])
const versionRevisions = ref<Record<string, number>>({})
function refreshVersions(projectId: string) {
  versionRevisions.value[projectId] = (versionRevisions.value[projectId] ?? 0) + 1
}
const ideaRevisions = ref<Record<string, number>>({})
function refreshConvertedRequirement(projectId: string) {
  ideaRevisions.value[projectId] = (ideaRevisions.value[projectId] ?? 0) + 1
  refreshRequirements(projectId)
}
const openedIdeas = ref<string[]>([])
const openedLogs = ref<string[]>([])
const openedTasks = ref<string[]>([])
const openedRequirements = ref<string[]>([])
const requirementRevisions = ref<Record<string, number>>({})

function refreshRequirements(projectId: string) {
  requirementRevisions.value[projectId] = (requirementRevisions.value[projectId] ?? 0) + 1
}
const loading = ref(false)
const more = ref(false)
const error = ref('')
const pageSize = 20

async function load(append = false) {
  const request = ++listRequest
  loading.value = true
  error.value = ''
  try {
    if (props.entryId) {
      const project = await readDetail<Project>('projects', props.entryId)
      projects.value = [project]
      archived.value = !!project.archivedAt
      openProject(project.id)
      return
    }
    const last = append ? projects.value.at(-1) : undefined
    const params = new URLSearchParams({ archived: String(archived.value), keyword: query.value })
    if (last) params.set('before', last.id)
    const response = await fetch(`/api/v1/projects?${params}`)
    if (!response.ok) throw new Error('读取项目失败')
    const page: Project[] = await response.json()
    if (request !== listRequest) return
    more.value = page.length > pageSize
    projects.value = [...(append ? projects.value : []), ...page.slice(0, pageSize)]
    if (!projects.value.some(project => project.id === current.value)) current.value = null
  } catch (failure) {
    if (request === listRequest) {
      error.value = props.entryId && failure instanceof Error ? failure.message : '读取项目失败，请重试'
    }
  } finally {
    if (request === listRequest) loading.value = false
  }
}

function selectArchive(value: boolean) {
  archived.value = value
  projects.value = []
  more.value = false
  void load()
}

function search() {
  query.value = keyword.value.trim()
  selectArchive(archived.value)
}

async function setArchived(project: Project, value: boolean) {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(`/api/v1/projects/${project.id}/archive`, {
      method: 'PUT',
      headers,
      body: JSON.stringify({ archived: value }),
    })
    if (!response.ok) throw new Error('更新归档失败')
    if (props.entryId) {
      archived.value = value
      emit('tasksChanged')
      return
    }
    current.value = null
    projects.value = projects.value.filter(item => item.id !== project.id)
    emit('tasksChanged')
    if (!projects.value.length) await load()
  } catch {
    error.value = '更新归档失败，请重试'
  } finally {
    loading.value = false
  }
}

function selectStatus(project: Project, event: Event) {
  const select = event.target as HTMLSelectElement
  const status = select.value as ProjectStatus
  select.value = project.status
  if (status === 'PAUSED') {
    pausing.value = project.id
    pauseReason.value = ''
    resumeNote.value = ''
    error.value = ''
    return
  }
  void updateStatus(project, status)
}

async function updateStatus(project: Project, status: ProjectStatus) {
  if (loading.value) return
  loading.value = true
  error.value = ''
  const handoff = status === 'PAUSED'
    ? { pauseReason: pauseReason.value.trim(), resumeNote: resumeNote.value.trim() }
    : null
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(`/api/v1/projects/${project.id}/status`, {
      method: 'PUT',
      headers,
      body: JSON.stringify({ status, ...handoff }),
    })
    if (!response.ok) throw new Error('更新项目状态失败')
    project.status = status
    if (handoff) {
      Object.assign(project, handoff)
      pausing.value = null
      logRevisions.value[project.id] = (logRevisions.value[project.id] ?? 0) + 1
    }
    emit('tasksChanged')
  } catch {
    error.value = '更新项目状态失败，请重试'
  } finally {
    loading.value = false
  }
}

watch(() => props.revision, () => void load(), { immediate: true })
</script>

<template>
  <section :aria-labelledby="headingId">
    <ModuleHeading :id="headingId" icon="projects" title="我的项目" subtitle="跟踪项目进度、任务与版本">
      <button v-if="!entryId && !archived && !creating && !current" :disabled="loading" @click="creating = true">＋ 新建项目</button>
      <button v-if="!entryId && current" :disabled="loading || !!editing || !!pausing" @click="openProject(null)">← 返回项目列表</button>
    </ModuleHeading>
    <template v-if="!entryId && !creating && !current">
      <div class="switches">
        <button :aria-pressed="!archived" :disabled="loading" @click="selectArchive(false)">当前项目</button>
        <button :aria-pressed="archived" :disabled="loading" @click="selectArchive(true)">已归档</button>
      </div>
      <form class="lookup" @submit.prevent="search">
        <input v-model="keyword" maxlength="120" type="search" aria-label="按项目名称搜索" placeholder="按项目名称搜索">
        <button type="submit" :disabled="loading">搜索</button>
      </form>
      <div class="project-grid">
        <button v-for="project in projects" :key="project.id" class="project-card" @click="openProject(project.id)">
          <span class="pill" :class="project.status">{{ labels[project.status] }}</span>
          <Glyph name="projects"/>
          <strong>{{ project.name }}</strong>
          <span class="muted">{{ project.goal || project.background || '暂无项目目标' }}</span>
          <span class="foot">{{ project.plannedEnd ? project.plannedEnd + ' 计划完成' : '查看项目' }}<Glyph name="arrow"/></span>
        </button>
      </div>
    </template>
    <ProjectProfileForm v-if="creating" @saved="saveProfile" @cancel="creating = false" />
    <p v-if="error" role="alert">{{ error }} <button :disabled="loading" @click="load()">重新读取</button></p>
    <p v-else-if="!creating && !projects.length" role="status">{{ loading ? '正在读取项目' : (query ? '没有找到匹配的项目' : archived ? '暂无已归档项目' : '还没有项目') }}</p>
    <template v-for="project in projects" :key="project.id">
      <article v-if="visited.has(project.id)" v-show="current === project.id">
        <h3>{{ project.name }}</h3>
        <ProjectProfileForm v-if="editing === project.id" :project="project"
          @saved="saveProfile" @cancel="editing = null" />
        <template v-else>
          <p v-if="!project.sourceIdeaId && project.background">{{ project.background }}</p>
          <p v-if="project.goal"><strong>目标</strong> {{ project.goal }}</p>
          <p v-if="project.plannedStart || project.plannedEnd" class="dates">
            <time v-if="project.plannedStart" :datetime="project.plannedStart">{{ project.plannedStart }} 开始</time>
            <time v-if="project.plannedEnd" :datetime="project.plannedEnd">{{ project.plannedEnd }} 完成</time>
          </p>
          <div class="actions">
            <button :disabled="loading || creating || !!editing || !!pausing" @click="editing = project.id">编辑档案</button>
            <button :disabled="loading || creating || !!editing || !!pausing" @click="setArchived(project, !archived)">
              {{ archived ? '取消归档' : '归档项目' }}
            </button>
          </div>
        </template>
        <label>
          项目状态
          <select :value="project.status" :disabled="loading || editing === project.id || !!pausing" @change="selectStatus(project, $event)">
            <option v-for="(label, value) in labels" :key="value" :value="value">{{ label }}</option>
          </select>
        </label>
        <form v-if="pausing === project.id" @submit.prevent="updateStatus(project, 'PAUSED')">
          <label>暂停原因<textarea v-model="pauseReason" maxlength="1000" rows="2" :disabled="loading" /></label>
          <label>恢复后的第一步<textarea v-model="resumeNote" maxlength="1000" rows="2" :disabled="loading" /></label>
          <div class="actions">
            <button type="submit" :disabled="loading">确认暂停</button>
            <button type="button" :disabled="loading" @click="pausing = null">取消</button>
          </div>
        </form>
        <p v-if="project.status === 'PAUSED' && project.pauseReason"><strong>暂停原因</strong> {{ project.pauseReason }}</p>
        <p v-if="project.resumeNote && project.status !== 'COMPLETED'">
          <strong>恢复后的第一步</strong> {{ project.resumeNote }}
        </p>
        <button v-if="project.status === 'PAUSED'" :disabled="loading || !!pausing || !!editing"
          @click="updateStatus(project, 'ACTIVE')">恢复项目</button>
        <details v-if="project.sourceContent">
          <summary>查看来源灵感</summary>
          <p>{{ project.background }}</p>
          <template v-if="project.sourceContent !== project.background">
            <h4>来源灵感的当前内容</h4>
            <p>{{ project.sourceContent }}</p>
          </template>
        </details>
        <details :name="headingId + '-' + project.id" @toggle="event => {
          if ((event.target as HTMLDetailsElement).open && !openedTasks.includes(project.id)) {
            openedTasks.push(project.id)
          }
        }">
          <summary>项目任务</summary>
          <ProjectTasks v-if="openedTasks.includes(project.id)" :project-id="project.id"
            :requirements-revision="requirementRevisions[project.id] ?? 0"
            @saved="emit('tasksChanged')" />
        </details>
        <details :name="headingId + '-' + project.id" @toggle="event => {
          if ((event.target as HTMLDetailsElement).open && !openedRequirements.includes(project.id)) {
            openedRequirements.push(project.id)
          }
        }">
          <summary>项目需求</summary>
          <ProjectRequirements v-if="openedRequirements.includes(project.id)" :project-id="project.id"
            :versions-revision="versionRevisions[project.id] ?? 0"
            :ideas-revision="ideaRevisions[project.id] ?? 0" @saved="refreshRequirements(project.id)" />
        </details>
        <details :name="headingId + '-' + project.id" @toggle="event => {
          if ((event.target as HTMLDetailsElement).open && !openedLogs.includes(project.id)) {
            openedLogs.push(project.id)
          }
        }">
          <summary>项目日志</summary>
          <ProjectLogs v-if="openedLogs.includes(project.id)" :project-id="project.id" :time-zone="timeZone"
            :revision="logRevisions[project.id] ?? 0" />
        </details>
        <details :name="headingId + '-' + project.id" @toggle="event => {
          if ((event.target as HTMLDetailsElement).open && !openedVersions.includes(project.id)) {
            openedVersions.push(project.id)
          }
        }">
          <summary>项目版本</summary>
          <ProjectVersions v-if="openedVersions.includes(project.id)" :project-id="project.id"
            @saved="refreshVersions(project.id)" />
        </details>
        <details :name="headingId + '-' + project.id" @toggle="event => {
          if ((event.target as HTMLDetailsElement).open && !openedIdeas.includes(project.id)) {
            openedIdeas.push(project.id)
          }
        }">
          <summary>项目灵感</summary>
          <IdeaInbox v-if="openedIdeas.includes(project.id)" :project-id="project.id"
            @converted="emit('ideaConverted')" @requirement-created="refreshConvertedRequirement(project.id)"
            @unassigned="emit('ideaUnassigned')" />
        </details>
      </article>
    </template>
    <button v-if="more && !current && !creating" :disabled="loading" @click="load(true)">加载更多</button>
  </section>
</template>

<style scoped>
article { border-top: 1px solid #d5dfea; padding-bottom: 1rem; }
article p { white-space: pre-wrap; overflow-wrap: anywhere; }
select { font: inherit; padding: .5rem; width: fit-content; }
details { margin-top: .75rem; }
textarea { font: inherit; }
.project-grid { display: grid; grid-template-columns: repeat(auto-fill,minmax(min(280px,100%),1fr)); gap: 16px; margin-bottom: 16px; }
.project-grid .project-card {
  display: block;
  text-align: left;
  padding: 20px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 16px;
  color: var(--ink);
  overflow-wrap: anywhere;
}
.project-grid .project-card:hover { border-color: #93b5ff; filter: none; box-shadow: 0 5px 18px #275cff0d; }
.project-card > svg { color: #255de9; width: 26px; height: 26px; }
.project-card .pill { float: right; }
.project-card strong, .project-card .muted { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.project-card strong { margin: 10px 0 4px; font-size: 17px; }
.foot { display: flex; justify-content: space-between; align-items: center; margin-top: 16px; padding-top: 12px; border-top: 1px solid var(--line); color: #2755c3; }
article > label { margin-top: 16px; max-width: 300px; }
button[aria-pressed="false"] { background: #e6eef7; color: #214b78; }
.actions, .dates { display: flex; gap: .75rem; flex-wrap: wrap; }
</style>
