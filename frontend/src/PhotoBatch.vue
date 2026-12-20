<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { csrfHeaders } from './auth'
import { write } from './inventory'
import { sourceKind } from './productSource'

const props = defineProps<{ disabled: boolean; standalone?: boolean; chooseCover?: boolean; editing?: { id: string; cover: string | null } }>()
const emit = defineEmits<{ submit: []; change: [] }>()
const panel = ref<HTMLElement>()
const reading = ref(false)
const picker = ref<HTMLInputElement>()
const dialog = ref<HTMLDialogElement>()
const queue = ref<{ file: File; url: string }[]>([])
interface Photo { id: string; name: string; url: string }
const existing = ref<Photo[]>([])
const removed = ref(new Set<string>())
const selectedUrl = ref('')
const loading = ref(!!props.editing)
const loadError = ref(false)
const submitted = ref(false)
const locked = computed(() => props.disabled || loading.value || loadError.value || submitted.value)
const gallery = computed<Photo[]>(() => [...existing.value,
  ...queue.value.map(item => ({ id: '', name: item.file.name, url: item.url }))])
const remaining = computed(() => existing.value.filter(item => !removed.value.has(item.id)))
const coverUrl = computed(() => {
  const preferred = selectedUrl.value || props.editing?.cover
  return remaining.value.find(p => p.url === preferred)?.url
    || queue.value.find(p => p.url === preferred)?.url || remaining.value[0]?.url || queue.value[0]?.url
})

async function loadPhotos() {
  if (!props.editing) return
  loading.value = true
  loadError.value = false
  const photos: Photo[] = []
  try {
    let after = '0'
    while (panel.value) {
      const response = await fetch('/api/v1/components/' + props.editing.id + '/photos?after=' + after)
      if (!response.ok) throw new Error()
      const page: Photo[] = await response.json()
      photos.push(...page)
      if (page.length < 100) break
      after = page[page.length - 1].id
    }
    existing.value = photos
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}
onMounted(loadPhotos)

function togglePhoto(item: Photo) {
  if (!item.id) return remove(queue.value.findIndex(p => p.url === item.url))
  warning.value = ''
  if (!removed.value.delete(item.id)) {
    if (removed.value.size >= 1000) {
      warning.value = '一次最多移除 1000 张图片，请保存后再继续。'
      return
    }
    removed.value.add(item.id)
  }
  emit('change')
}

let pendingCover: { album: string } | { fileId: string } | undefined
const warning = ref('')
const total = ref(0)
const failed = ref('')
let decide: (retry: boolean) => void

function available() {
  const el = panel.value
  if (!el?.getClientRects().length || locked.value || dialog.value?.open) return false
  const owner = el.closest('dialog[open]')
  const active = document.activeElement?.closest('dialog[open]')
  return active ? owner === active : !!owner || !document.querySelector('dialog[open]')
}

function paste(event: ClipboardEvent) {
  if (event.defaultPrevented || !available() || reading.value) return
  if (event.target instanceof Element && event.target.closest('.rich, [contenteditable="true"]')) return
  const images = Array.from(event.clipboardData?.files ?? []).filter(file => file.type.startsWith('image/'))
  if (!images.length) return
  event.preventDefault()
  add(images)
}

async function readImages() {
  if (!available() || reading.value) return
  reading.value = true
  warning.value = ''
  try {
    const images: File[] = []
    for (const item of await navigator.clipboard.read()) {
      const type = item.types.find(t => /^image\/(png|jpeg|webp)$/.test(t))
      if (!type) continue
      const blob = await item.getType(type)
      images.push(new File([blob], `粘贴图片-${Date.now()}-${images.length + 1}.${type.slice(6)}`, { type }))
    }
    if (!available()) return
    if (images.length) add(images)
    else warning.value = '剪贴板中没有 JPG、PNG 或 WebP 图片，请先复制图片或截图。'
  } catch {
    warning.value = '无法读取剪贴板，请按 Ctrl+V 或 ⌘V 粘贴，或选择图片文件。'
  } finally {
    reading.value = false
  }
}

onMounted(() => document.addEventListener('paste', paste))
onBeforeUnmount(() => document.removeEventListener('paste', paste))

function add(files: File[]) {
  const rejected: string[] = []
  for (const file of files) {
    if (!file.size || file.size > 10 * 1024 * 1024 || !/\.(png|jpe?g|webp)$/i.test(file.name) && !/^image\/(png|jpeg|webp)$/.test(file.type)) {
      rejected.push(file.name)
    } else {
      // Never open an untrusted upload as HTML or SVG in the application origin.
      const type = /^image\/(png|jpeg|webp)$/.test(file.type) ? file.type : 'application/octet-stream'
      queue.value.push({ file, url: URL.createObjectURL(file.slice(0, file.size, type)) })
    }
  }
  warning.value = rejected.length ? '未加入（请检查格式或大小）' + rejected.join('、') : ''
  if (files.length > rejected.length) emit('change')
}

function remove(index: number) {
  const [item] = queue.value.splice(index, 1)
  if (selectedUrl.value === item.url) selectedUrl.value = ''
  URL.revokeObjectURL(item.url)
  emit('change')
}

function clear() {
  for (const item of queue.value) URL.revokeObjectURL(item.url)
  queue.value = []
  selectedUrl.value = ''
  pendingCover = undefined
  warning.value = ''
}

onBeforeUnmount(clear)

async function saveCover(componentId: string) {
  if (!pendingCover && !removed.value.size) return
  submitted.value = true
  try {
    // Creating an album returns only its ID. Its files are listed in ascending ID order.
    if (pendingCover && 'album' in pendingCover) {
      const response = await fetch('/api/v1/resources/' + pendingCover.album + '/files')
      if (!response.ok) throw new Error()
      const fileId = (await response.json())[0]?.id
      if (!fileId) throw new Error()
      pendingCover = { fileId }
    }
    const path = '/api/v1/components/' + componentId
    if (removed.value.size) {
      await write(path + '/photos', { removed: [...removed.value], coverId: pendingCover?.fileId ?? null })
    } else if (pendingCover) {
      await write(path + '/cover/' + pendingCover.fileId)
    }
    pendingCover = undefined
    removed.value.clear()
  } catch {
    throw new Error(props.editing ? '图片变更未确认，请重试。' : '图片已上传，封面设置失败，请重试。')
  }
}

async function upload(componentId: string, resourceId?: string) {
  const chosen = props.chooseCover ? coverUrl.value : undefined
  const saved = remaining.value.find(p => p.url === chosen)
  if (!submitted.value && saved && (selectedUrl.value || saved.url !== props.editing?.cover)) {
    pendingCover = { fileId: saved.id }
  }
  if (!queue.value.length) {
    await saveCover(componentId)
    return
  }
  total.value = queue.value.length
  dialog.value!.showModal()
  let headers: HeadersInit | undefined
  try {
    while (queue.value.length) {
      const file = queue.value[0].file
      failed.value = ''
      try {
        if (await sourceKind(file) !== 'image') throw new Error()
        const body = new FormData()
        body.append('file', file)
        const path = resourceId ? resourceId + '/files' : 'photos/' + componentId
        headers ??= await csrfHeaders()
        const response = await fetch('/api/v1/resources/' + path, { method: 'POST', headers, body })
        if (!response.ok) throw new Error()
        if (!resourceId) {
          const album: { id: string } = await response.json()
          resourceId = album.id
          // Keep the first successful image as fallback if the chosen upload is skipped.
          if (chosen && !saved && (!remaining.value.length || chosen === queue.value[0].url)) {
            pendingCover = { album: album.id }
          }
        } else if (chosen === queue.value[0].url) {
          pendingCover = { fileId: (await response.json()).id }
        }
      } catch {
        headers = undefined
        failed.value = file.name
        const retry = await new Promise<boolean>(resolve => { decide = resolve })
        if (retry) continue
      }
      remove(0)
    }
    await saveCover(componentId)
    return resourceId
  } finally {
    dialog.value?.close()
    failed.value = ''
  }
}

defineExpose({ add, clear, upload, queue })
</script>

<template>
  <section ref="panel" class="batch">
    <div class="tools">
      <strong aria-live="polite">{{ standalone ? '上传元件照片' : '附加图片' }}<span v-if="queue.length"> · 待上传 {{ queue.length }} 张</span></strong>
      <div class="flex flex-wrap gap-2">
        <button type="button" class="btn btn-sm btn-ghost text-primary" :disabled="locked" @click="picker?.click()">＋ 添加图片</button>
        <button type="button" class="btn btn-sm btn-primary" :disabled="locked || reading" @click="readImages">
          {{ reading ? '正在读取…' : '粘贴图片' }}
        </button>
      </div>
      <input hidden ref="picker" type="file" multiple accept="image/png,image/jpeg,image/webp" :disabled="locked"
        @change="event => {
          const input = event.target as HTMLInputElement
          add(Array.from(input.files ?? []))
          input.value = ''
        }">
    </div>
    <small>可按 Ctrl+V 或 ⌘V 粘贴截图。支持 JPG、PNG、WebP，每张最多 10 MB。仅保存原图，不参与识别。</small>
    <p v-if="warning" role="alert">{{ warning }}</p>
    <small v-if="loading" role="status">正在读取已有图片…</small>
    <div v-else-if="loadError" role="alert">图片读取失败
      <button type="button" class="btn btn-sm" :disabled="disabled" @click="loadPhotos">重新读取</button>
    </div>
    <small v-else-if="removed.size" role="status">保存后将从此元件移除 {{ removed.size }} 张图片，资料库原件保留。</small>
    <div v-if="gallery.length" class="thumbnails">
      <figure v-for="(item, i) in gallery" :key="item.url" :class="{ selected: chooseCover && item.url === coverUrl }">
        <a :href="item.url" target="_blank" rel="noopener">
          <img loading="lazy" :src="item.url" :alt="item.name" :class="{ 'opacity-40': removed.has(item.id) }">
        </a>
        <button v-if="!removed.has(item.id)" type="button" class="remove" :disabled="locked"
          :aria-label="'移除图片 ' + (i+1)" @click="togglePhoto(item)">×</button>
        <button v-if="removed.has(item.id)" type="button" class="btn btn-xs w-full my-1" :disabled="locked"
          @click="togglePhoto(item)">撤销删除</button>
        <button v-else-if="chooseCover" type="button" class="btn btn-xs w-full my-1"
          :class="item.url === coverUrl ? 'btn-primary' : 'btn-ghost text-primary'"
          :aria-pressed="item.url === coverUrl" :aria-label="'将图片 ' + (i+1) + ' 设为封面'"
          :disabled="locked" @click="selectedUrl = item.url; emit('change')">
          {{ item.url === coverUrl ? '✓ 封面' : '设为封面' }}
        </button>
        <figcaption :title="item.name">{{ editing && !item.id ? '新 · ' : '' }}{{ item.name }}</figcaption>
      </figure>
    </div>
    <button v-if="standalone && queue.length" type="button" :disabled="locked" @click="emit('submit')">上传 {{ queue.length }} 张到技术资料</button>
    <Teleport to="body">
    <dialog ref="dialog" aria-label="上传元件图片" @cancel.prevent>
      <strong>已处理 {{ total - queue.length }} / {{ total }} 张</strong>
      <progress class="progress progress-primary" :value="total - queue.length" :max="total" />
      <template v-if="failed">
        <p role="alert">{{ failed }} 未确认上传成功。请检查图片格式和网络。若响应丢失，重试可能产生重复图片。</p>
        <div class="tools">
          <button type="button" @click="decide(false)">跳过此图</button>
          <button type="button" @click="decide(true)">重试此图</button>
        </div>
      </template>
      <p v-else role="status">{{ queue[0]?.file.name }}</p>
    </dialog>
    </Teleport>
  </section>
</template>

<style scoped>
.batch { display:grid; gap:10px; margin-block:12px; padding:16px; background:#f5f8ff; border-radius:14px; min-width:0; overflow-wrap:anywhere }
.tools { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:8px }
.batch small, figcaption { color:var(--muted) }
.thumbnails { display:grid; grid-template-columns:repeat(auto-fill,minmax(96px,1fr)); gap:12px; max-height:320px; overflow:auto }
figure { margin:0; position:relative; min-width:0 }
figure img { width:100%; height:96px; object-fit:contain; border-radius:10px; background:white }
figure.selected img { outline:2px solid var(--color-primary); outline-offset:-2px }
figure .remove { position:absolute; right:4px; top:4px; width:28px; height:28px; min-height:0; padding:0; border-radius:50%; color:white; background:#11254dcc }
figcaption { white-space:nowrap; text-overflow:ellipsis; overflow:hidden; font-size:12px }
dialog { margin:auto; width:min(390px,90vw); padding:24px; border:0; border-radius:16px; color:inherit; background:white }
dialog::backdrop { background:#10224066 }
progress { margin:14px 0 }
</style>
