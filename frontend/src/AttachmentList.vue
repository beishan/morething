<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, ref } from 'vue'
import { csrfHeaders } from './auth'

const emit = defineEmits<{ changed: [] }>()
const { path, ordered, technical, componentId } = defineProps<{ path: string; ordered?: boolean; technical?: boolean; componentId?: string }>()
const label = ref('')
const accepted = 'image/jpeg,image/png,image/webp,application/pdf'
const acceptedTechnical = accepted + ',.step,.stp,.stl,.obj,.3mf,.fcstd,.scad,.txt,.json,.md,.ino,.py,.h,.cpp,.c,.zip,.docx'
interface Attachment { id: string; name: string; mediaType: string; sizeBytes: number; label?: string }
const files = ref<Attachment[]>([])
const pending = ref<File[]>([])
const busy = ref(false)
const error = ref('')
const ready = ref(false)
const ManualPdfReader = defineAsyncComponent(() => import('./ManualPdfReader.vue'))
const activePdf = ref<Attachment | null>(null)
const activePhotoId = ref<string | null>(null)
const photos = computed(() => files.value.filter(file => file.mediaType.startsWith('image/')))
const photoIndex = computed(() => photos.value.findIndex(file => file.id === activePhotoId.value))
const activePhoto = computed(() => photos.value[photoIndex.value])
const feedback = ref('')

async function setCover(id: string) {
  busy.value = true
  error.value = ''
  try {
    const r = await fetch('/api/v1/components/' + componentId + '/cover/' + id, { method: 'PUT', headers: await csrfHeaders() })
    if (!r.ok) throw new Error()
    emit('changed')
    feedback.value = '已设为元件封面'
  } catch { error.value = '封面设置失败，请重试' }
  finally { busy.value = false }
}

function viewPdf(file: Attachment) {
  activePhotoId.value = null
  activePdf.value = file
}

function viewPhoto(id: string) {
  activePdf.value = null
  activePhotoId.value = id
}

function navigatePhoto(offset: number) {
  const next = photos.value[photoIndex.value + offset]
  if (next) activePhotoId.value = next.id
}

async function load() {
  busy.value = true
  error.value = ''
  try {
    const response = await fetch(componentId && technical ? path + '?componentId=' + componentId : path)
    if (!response.ok) throw new Error()
    files.value = await response.json()
    ready.value = true
  } catch {
    error.value = '读取附件失败，请重试'
  } finally {
    busy.value = false
  }
}

function selectFiles(event: Event) {
  const input = event.target as HTMLInputElement
  pending.value = [...pending.value, ...Array.from(input.files ?? [])]
  input.value = ''
  error.value = ''
}

async function upload() {
  if (busy.value || !pending.value.length) return
  if (pending.value.some(file => file.size > 10 * 1024 * 1024 || !file.size)) {
    error.value = '每个附件须大于 0 字节且不超过 10 MB，请重新选择'
    return
  }
  busy.value = true
  error.value = ''
  try {
    const headers = await csrfHeaders()
    while (pending.value.length) {
      const body = new FormData()
      body.append('file', pending.value[0])
      if (technical && label.value.trim()) body.append('label', label.value.trim())
      const response = await fetch(path, { method: 'POST', headers, body })
      if (response.status === 415) throw new Error(technical
        ? '文件格式不受支持，请检查文件类型和文本编码'
        : '文件格式不受支持，请选择 JPEG、PNG、WebP 或 PDF')
      if (!response.ok) throw new Error('上传失败，剩余附件可重试')
      files.value.push(await response.json())
      emit('changed')
      pending.value.shift()
    }
    label.value = ''
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '上传失败，请重试'
  } finally {
    busy.value = false
  }
}

async function moveFile(index: number, offset: number) {
  const nextIndex = index + offset
  if (busy.value || nextIndex < 0 || nextIndex >= files.value.length) return
  const previous = files.value.map(file => file.id)
  const desired = [...previous]
  const [id] = desired.splice(index, 1)
  desired.splice(nextIndex, 0, id)
  busy.value = true
  error.value = ''
  feedback.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(`${path}/order`, {
      method: 'PUT',
      headers,
      body: JSON.stringify({ previous, desired }),
    })
    if (response.status === 409) {
      await load()
      if (!error.value) feedback.value = '附件顺序已在别处更新，已重新读取。'
      return
    }
    if (!response.ok) throw new Error('调整顺序失败')
    files.value = await response.json()
    feedback.value = `已移至第 ${nextIndex + 1} 项`
  } catch {
    error.value = '调整顺序失败，请重试'
  } finally {
    busy.value = false
  }
}

onMounted(() => void load())
</script>

<template>
  <div class="attachments">
    <p v-if="error" role="alert">{{ error }} <button v-if="!ready" :disabled="busy" @click="load">重试</button></p>
    <p v-if="!ready && busy" role="status">正在读取附件</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>
    <Suspense v-if="activePdf">
      <ManualPdfReader :key="activePdf.id" :url="`${path}/${activePdf.id}`"
        :name="activePdf.name" @close="activePdf = null" />
      <template #fallback><p role="status">正在加载 PDF 阅读器</p></template>
    </Suspense>
    <div v-if="activePhoto" class="viewer">
      <div class="controls">
        <button :disabled="photoIndex <= 0" @click="navigatePhoto(-1)">上一页</button>
        <span aria-live="polite">{{ photoIndex + 1 }} / {{ photos.length }}</span>
        <button :disabled="photoIndex >= photos.length - 1" @click="navigatePhoto(1)">下一页</button>
        <button @click="activePhotoId = null">关闭预览</button>
      </div>
      <a :href="`${path}/${activePhoto.id}`" target="_blank" rel="noopener" aria-label="查看原图">
        <img :src="`${path}/${activePhoto.id}`" :alt="activePhoto.label || activePhoto.name">
      </a>
    </div>
    <ol v-if="files.length">
      <li v-for="(file, index) in files" :key="file.id">
        <button v-if="file.mediaType.startsWith('image/')" type="button" class="photo"
          @click="viewPhoto(file.id)">
          <img :src="`${path}/${file.id}`" alt="" loading="lazy">
          <span>{{ file.label || file.name }} · 预览</span>
        </button>
        <div v-else-if="file.mediaType === 'application/pdf'" class="controls">
          <button type="button" @click="viewPdf(file)">阅读 {{ file.name }}</button>
          <a :href="`${path}/${file.id}`">下载 PDF</a>
        </div>
        <a v-else :href="`${path}/${file.id}`">下载 {{ file.name }}</a>
        <button v-if="componentId && file.mediaType.startsWith('image/')" type="button" class="quiet" :disabled="busy" @click="setCover(file.id)">设为封面</button>
        <p v-if="file.label && file.mediaType.startsWith('image/')">{{ file.name }}</p>
        <div v-if="ordered" class="controls">
          <button type="button" :aria-label="`前移 ${file.name}`" :disabled="busy || index === 0"
            @click="moveFile(index, -1)">前移</button>
          <button type="button" :aria-label="`后移 ${file.name}`" :disabled="busy || index === files.length - 1"
            @click="moveFile(index, 1)">后移</button>
        </div>
      </li>
    </ol>
    <label v-if="ready && technical">附件标注
      <input v-model="label" maxlength="120" placeholder="例如正面、接口侧或安装孔特写" :disabled="busy">
    </label>
    <label v-if="ready">{{ technical ? '选择照片、PDF 或模型文件' : '选择照片或 PDF' }}
      <input type="file" multiple :accept="technical ? acceptedTechnical : accepted"
        :disabled="busy" @change="selectFiles">
    </label>
    <label v-if="ready">{{ technical ? '拍摄实物照片' : '拍一页说明书' }}
      <input type="file" accept="image/*" capture="environment" :disabled="busy" @change="selectFiles">
    </label>
    <button v-if="pending.length && !busy" type="button" @click="pending = []">清空待上传</button>
    <button v-if="pending.length" :disabled="busy" @click="upload">
      {{ busy ? '正在上传' : `上传 ${pending.length} 个附件` }}
    </button>
  </div>
</template>

<style scoped>
.attachments { margin-block: .75rem; }
ol { padding: 0; display: grid; grid-template-columns: repeat(auto-fit, minmax(9rem, 1fr)); gap: .75rem; list-style: none; }
li { overflow-wrap: anywhere; }
label { margin-block: .75rem; }
.controls { display: flex; flex-wrap: wrap; align-items: center; gap: .5rem; margin-block: .5rem; }
.photo { width: 100%; padding: .25rem; text-align: left; background: #e6eef7; color: #214b78; }
.viewer img { height: auto; max-height: 65vh; }
img { display: block; width: 100%; height: 9rem; object-fit: contain; background: #f3f6fa; }
</style>
