<script setup lang="ts">
import RichNoteEditor from './RichNoteEditor.vue'
import RichNoteView from './RichNoteView.vue'
import type { Block } from './richNote'
import ModuleHeading from './ModuleHeading.vue'
import { nextTick, onMounted, ref } from 'vue'
import { csrfHeaders } from './auth'
import AttachmentList from './AttachmentList.vue'
import PhotoBatch from './PhotoBatch.vue'
const photos = ref<InstanceType<typeof PhotoBatch>>()
const album = ref('')

function uploadPhotos() {
  void run(async () => {
    if (!props.componentId) return
    const id = await photos.value?.upload(props.componentId)
    if (!id) return
    keyword.value = query.value = kind.value = selectedKind.value = ''
    emit('changed')
    album.value = id
    openedFiles.value.push(id)
    await load()
  })
}

const emit = defineEmits<{ changed: [] }>()
const props = defineProps<{ componentId?: string }>()
const labels = {
  NOTE: '技术笔记', DIMENSIONS: '尺寸与测量', PINOUT: '引脚与接线',
  DATASHEET: '数据手册', REFERENCE_MODEL: '参考模型', PHOTOS: '视图照片',
}
type Kind = keyof typeof labels
interface Draft { title: string; kind: Kind; model: string; content: string; sourceUrl: string }
interface TechnicalResource extends Draft { id: string; blocks?: Block[] }
const editForm = ref<HTMLFormElement>()
const editor = ref<InstanceType<typeof RichNoteEditor>>()
const initialBlocks = ref<Block[]>()
const expanded = ref('')

const openedFiles = ref<string[]>([])
const resources = ref<TechnicalResource[]>([])
const draft = ref<Draft>(blank())
const editing = ref<string | null>(null)
const formVisible = ref(false)
const picking = ref(false)
const keyword = ref('')
const kind = ref<Kind | ''>('')
const query = ref('')
const selectedKind = ref<Kind | ''>('')
const busy = ref(false)
const error = ref('')
const more = ref(false)
const pageSize = 20
const path = '/api/v1/resources'

function blank(): Draft {
  return { title: '', kind: 'NOTE', model: '', content: '', sourceUrl: '' }
}

async function run(operation: () => Promise<void>) {
  if (busy.value) return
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

async function load(append = false) {
  const params = new URLSearchParams({ keyword: query.value })
  if (selectedKind.value) params.set('kind', selectedKind.value)
  if (props.componentId && !picking.value) params.set('componentId', props.componentId)
  const last = append ? resources.value.at(-1) : undefined
  if (last) params.set('before', last.id)
  const response = await fetch(`${path}?${params}`)
  if (!response.ok) throw new Error('读取资料失败，请重试')
  const page: TechnicalResource[] = await response.json()
  resources.value = [...(append ? resources.value : []), ...page.slice(0, pageSize)]
  more.value = page.length > pageSize
}

function search() {
  query.value = keyword.value.trim()
  selectedKind.value = kind.value
  void run(() => load())
}

function togglePicker() {
  picking.value = !picking.value
  resources.value = []
  more.value = false
  query.value = ''
  selectedKind.value = ''
  keyword.value = ''
  kind.value = ''
  void run(() => load())
}

function edit(item?: TechnicalResource) {
  initialBlocks.value = item?.blocks
  editing.value = item?.id ?? null
  draft.value = item ? { title: item.title, kind: item.kind, model: item.model,
    content: item.content, sourceUrl: item.sourceUrl } : blank()
  formVisible.value = true
  void nextTick(() => editForm.value?.scrollIntoView({ block: 'start' }))
}

function save() {
  if (!draft.value.title.trim()) return
  void run(async () => {
    const saved = await editor.value!.save(draft.value, props.componentId)
    formVisible.value = false
    expanded.value = saved.id
    if (props.componentId) {
      emit('changed')
      album.value = saved.id
      openedFiles.value.push(album.value)
    }
    keyword.value = query.value = kind.value = selectedKind.value = ''
    await load()
  })
}

function changeLink(item: TechnicalResource) {
  void run(async () => {
    const response = await fetch(`${path}/${item.id}/components/${props.componentId}`, {
      method: picking.value ? 'PUT' : 'DELETE', headers: await csrfHeaders(),
    })
    if (!response.ok) throw new Error('保存关联失败，请重试')
    emit('changed')
    if (picking.value) {
      picking.value = false
      keyword.value = query.value = kind.value = selectedKind.value = ''
    }
    await load()
  })
}

onMounted(() => void run(() => load()))
</script>

<template>
  <div class="resources">
    <ModuleHeading v-if="!componentId" icon="resources" title="技术资料库" subtitle="技术笔记、接线图与数据手册">
      <button v-if="!formVisible" :disabled="busy" @click="edit()">＋ 添加资料</button>
    </ModuleHeading>
    <h4 v-if="componentId">{{ picking ? '从资料库选择' : '相关技术资料' }}</h4>
    <button v-if="componentId && !picking && !formVisible" :disabled="busy" @click="edit()">＋ 写笔记 / 添加资料</button>
    <PhotoBatch v-if="componentId" v-show="!picking && !formVisible" ref="photos" standalone :disabled="busy" @submit="uploadPhotos" />
    <button v-if="componentId && !formVisible" :disabled="busy" @click="togglePicker">
      {{ picking ? '返回相关资料' : '关联已有资料' }}
    </button>
    <form v-if="formVisible" ref="editForm" @submit.prevent="save">
      <h4>{{ editing ? '编辑资料' : '新资料' }}</h4>
      <label>资料标题<input v-model="draft.title" maxlength="160" required :disabled="busy"></label>
      <label>资料类型
        <select v-model="draft.kind" :disabled="busy">
          <option v-for="(label, value) in labels" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <label>适用型号或版本<input v-model="draft.model" maxlength="160" :disabled="busy"></label>
      <RichNoteEditor ref="editor" label="资料正文" :disabled="busy" :initial="initialBlocks" :content="draft.content" :id="editing || undefined" />
      <label>来源链接<input v-model="draft.sourceUrl" type="url" maxlength="2048" :disabled="busy"></label>
      <div class="actions">
        <button :disabled="busy || !draft.title.trim()" type="submit">保存资料</button>
        <button :disabled="busy" type="button" @click="formVisible = false">取消</button>
      </div>
    </form>
    <form v-show="!formVisible" class="lookup with-filter" @submit.prevent="search">
      <label>搜索标题、型号或正文<input v-model="keyword" type="search" maxlength="160" :disabled="busy"></label>
      <label>资料类型
        <select v-model="kind" :disabled="busy">
          <option value="">全部类型</option>
          <option v-for="(label, value) in labels" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <button :disabled="busy" type="submit">搜索</button>
    </form>
    <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="run(() => load())">重新读取</button></p>
    <p v-else-if="!formVisible && !resources.length" class="blank" role="status">{{ busy ? '正在读取资料' : '暂无符合条件的资料' }}</p>
    <article v-for="item in resources" v-show="!formVisible" :key="item.id">
      <h4>{{ item.title }}</h4>
      <p><span class="pill">{{ labels[item.kind] }}</span><template v-if="item.model"> · {{ item.model }}</template></p>
      <details v-if="item.content || item.blocks?.length" :open="item.id === expanded">
        <summary>查看正文</summary>
        <RichNoteView v-if="item.blocks?.length" :id="item.id" :blocks="item.blocks" />
        <p v-else class="body-copy">{{ item.content }}</p>
      </details>
      <p v-if="item.sourceUrl"><a :href="item.sourceUrl" target="_blank" rel="noopener noreferrer">打开资料来源</a></p>
      <details v-if="!picking" :open="item.id === album" @toggle="event => {
        if ((event.target as HTMLDetailsElement).open && !openedFiles.includes(item.id)) openedFiles.push(item.id)
      }">
        <summary>资料附件</summary>
        <AttachmentList v-if="openedFiles.includes(item.id)" technical :component-id="componentId" @changed="emit('changed')" :path="`${path}/${item.id}/files`" />
      </details>
      <button v-if="componentId" :disabled="busy" @click="changeLink(item)">
        {{ picking ? '关联到此元器件' : '解除关联' }}
      </button>
      <button v-if="!picking" :disabled="busy || formVisible" @click="edit(item)">编辑</button>
    </article>
    <button v-if="more && !formVisible" :disabled="busy" @click="run(() => load(true))">加载更多</button>
  </div>
</template>

<style scoped>
form, details { margin-block: .75rem; }
article { border-top: 1px solid #d5dfea; padding-block: .75rem; overflow-wrap: anywhere; }
article h4 { margin-block: .25rem; }
textarea, select { font: inherit; padding: .5rem; }
.body-copy { white-space: pre-wrap; }
.actions { display: flex; flex-wrap: wrap; gap: .5rem; }
</style>
