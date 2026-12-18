<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { visionSettings, type VisionSettings } from './visionService'

defineProps<{ disabled: boolean }>()
const emit = defineEmits<{ ready: [settings: VisionSettings | null] }>()
const draft = ref<VisionSettings>()
const saved = ref<VisionSettings>()
const busy = ref(false)
const error = ref('')
const status = ref('')

const dirty = computed(() => draft.value?.enabled !== saved.value?.enabled ||
  draft.value?.model !== saved.value?.model || draft.value?.pageLimit !== saved.value?.pageLimit)
watch(dirty, changed => {
  status.value = ''
  emit('ready', changed ? null : saved.value ?? null)
}, { flush: 'sync' })

async function sync(method: 'GET' | 'PUT' | 'DELETE') {
  if (busy.value) return
  busy.value = true
  status.value = error.value = ''
  try {
    const result = await visionSettings(method, method === 'PUT' ? draft.value : undefined)
    saved.value = result
    draft.value = { ...result }
    status.value = method === 'GET' ? '' : method === 'PUT' ? '已保存到当前账户' : '已重置，自动识别已关闭'
    emit('ready', result)
  } catch {
    saved.value = draft.value = undefined
    error.value = '未能确认配置，本次仅在本机处理'
    emit('ready', null)
  } finally {
    busy.value = false
  }
}
onMounted(() => sync('GET'))
</script>

<template>
  <details>
    <summary>多模态 AI · {{ saved?.enabled ? '已开启' : '未开启' }}</summary>
    <p v-if="busy" role="status">正在同步设置…</p>
    <p v-if="error" role="alert">{{ error }} <button :disabled="disabled || busy" @click="sync('GET')">重试</button></p>
    <p v-else-if="draft && !draft.models.length">服务端尚未配置识别接口，可继续使用本机识别。</p>
    <form v-else-if="draft" @submit.prevent="sync('PUT')">
      <fieldset :disabled="disabled || busy">
        <legend>当前账户</legend>
        <span>{{ draft.destination }}</span>
        <label>识别模型<select v-model="draft.model">
          <option v-for="model in draft.models" :key="model">{{ model }}</option>
        </select></label>
        <label>每次导入最多识别页数（1–10）<input v-model.number="draft.pageLimit" type="number" min="1" max="10" required></label>
        <label class="enable"><input v-model="draft.enabled" type="checkbox">
          同意选择文件后自动发送选页原图和 OCR 文字，可能产生费用
        </label>
        <div>
          <button>保存设置</button>
          <button type="button" @click="sync('DELETE')">重置并关闭</button>
        </div>
      </fieldset>
    </form>
    <p v-if="status" role="status">{{ status }}</p>
  </details>
  <p v-if="dirty" class="notice">更改尚未保存，本次选择文件仅在本机处理。</p>
  <p v-else-if="saved?.enabled" class="notice">
    选择文件后会向 {{ saved.destination }} 发送最多 {{ saved.pageLimit }} 页，模型 {{ saved.model }}。可先限定扫描页码。确认前不保存档案。
  </p>
</template>

<style scoped>
details { margin: 1rem 0; }
summary { cursor: pointer; color: #214b78; }
fieldset { display: grid; gap: .8rem; min-width: 0; margin: .6rem 0; border: 1px solid #a9cbca; }
select, label { min-width: 0; }
select { font: inherit; padding: .45rem; }
.enable { display: flex; align-items: start; gap: .5rem; }
.enable input { width: auto; }
button { margin: 0 .4rem .3rem 0; }
button + button { background: #e2edf5; color: #214b78; }
.notice { color: #804810; background: #fff6e4; padding: .75rem; }
</style>
