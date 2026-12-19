<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { testVision, visionSettings, type VisionSettings } from './visionService'

defineProps<{ disabled: boolean; standalone?: boolean }>()
const emit = defineEmits<{ ready: [settings: VisionSettings | null] }>()
const draft = ref<VisionSettings>()
const saved = ref<VisionSettings>()
const busy = ref(false)
const error = ref('')
const status = ref('')

const testing = ref(false)
const result = ref<{ ok: boolean; message: string }>()
watch(() => draft.value?.model, () => { result.value = undefined })

async function probe() {
  if (!draft.value || testing.value || busy.value) return
  testing.value = true
  result.value = undefined
  try {
    result.value = await testVision(draft.value)
  } catch {
    result.value = { ok: false, message: '请求中断或超时，请检查网络后重试' }
  } finally {
    testing.value = false
  }
}

const dirty = computed(() => draft.value?.enabled !== saved.value?.enabled ||
  draft.value?.model !== saved.value?.model || draft.value?.pageLimit !== saved.value?.pageLimit)
watch(dirty, changed => {
  status.value = ''
  emit('ready', changed ? null : saved.value ?? null)
}, { flush: 'sync' })

async function sync(method: 'GET' | 'PUT' | 'DELETE') {
  if (busy.value || testing.value) return
  busy.value = true
  if (method !== 'PUT') result.value = undefined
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
    <summary>多模态 AI 配置与连接测试 · {{ saved?.enabled ? '已开启' : '未开启' }}</summary>
    <p v-if="busy" role="status">正在同步设置…</p>
    <p v-if="error" role="alert">{{ error }} <button :disabled="disabled || busy" @click="sync('GET')">重试</button></p>
    <p v-else-if="draft && !draft.models.length">尚无可用模型。请在后端设置 MORETHING_VISION_URL、PROTOCOL、MODELS 和可选令牌 TOKEN（变量均带 MORETHING_VISION_ 前缀）。配置前可继续使用本机识别。</p>
    <form v-else-if="draft" @submit.prevent="sync('PUT')">
      <fieldset :disabled="disabled || busy || testing">
        <legend>模型服务</legend>
        <small>协议与请求地址 · 由管理员配置</small>
        <code>{{ draft.destination }}</code>
        <label>识别模型<select v-model="draft.model">
          <option v-for="model in draft.models" :key="model">{{ model }}</option>
        </select></label>
        <div class="probe">
          <button type="button" @click="probe">{{ testing ? '测试中…' : '测试连接' }}</button>
          <small>仅发送合成测试图和固定指令，可能计费。无需保存或开启自动识别。</small>
        </div>
        <output v-if="result" :class="{ failed: !result.ok }">{{ result.message }}</output>
      </fieldset>
      <fieldset :disabled="disabled || busy || testing">
        <legend>当前账户 · 自动识别</legend>
        <label>每次导入最多识别页数（1–10）<input v-model.number="draft.pageLimit" type="number" min="1" max="10" required></label>
        <label class="enable"><input v-model="draft.enabled" type="checkbox">
          同意选择 PDF 后自动发送选页原图和 OCR 文字，可能产生费用
        </label>
        <div>
          <button>保存设置</button>
          <button type="button" @click="sync('DELETE')">重置并关闭</button>
        </div>
      </fieldset>
    </form>
    <p v-if="status" role="status">{{ status }}</p>
  </details>
  <p v-if="dirty && standalone" class="notice">更改尚未保存。打开导入页将沿用已保存的账户设置。</p>
  <p v-else-if="dirty" class="notice">更改尚未保存，本次选择文件仅在本机处理。</p>
  <p v-else-if="!standalone && saved?.enabled" class="notice">
    图片需单独确认。选择 PDF 后会向 {{ saved.destination }} 发送最多 {{ saved.pageLimit }} 页，模型 {{ saved.model }}。可先限定扫描页码。确认前不保存档案。
  </p>
</template>

<style scoped>
details { margin: 1rem 0; overflow-wrap: anywhere; }
.notice { overflow-wrap: anywhere; }
summary { cursor: pointer; color: #214b78; }
fieldset { display: grid; gap: .8rem; min-width: 0; margin: .6rem 0; border: 1px solid #a9cbca; }
legend { font-weight: 650; color: #155c5a; }
form { grid-template-columns: minmax(0, 1fr); }
fieldset { background: white; padding: 1rem; margin: 0; }
code { color: #214b78; font-size: .9rem; }
.probe { display: flex; gap: .6rem; flex-wrap: wrap; align-items: center; }
.probe small { flex: 1 1 12rem; line-height: 1.55; color: #425c74; }
.probe button { background: #156763; }
output { color: #12554b; background: #e1f5ee; padding: .7rem; }
.failed { background: #fff1e3; color: #903816; }
select, label { min-width: 0; }
select { font: inherit; padding: .45rem; }
.enable { display: flex; align-items: start; gap: .5rem; }
.enable input { width: auto; }
button { margin: 0 .4rem .3rem 0; }
button + button { background: #e2edf5; color: #214b78; }
.notice { color: #804810; background: #fff6e4; padding: .75rem; }
</style>
