<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { readDetail } from './detail'
import { csrfHeaders } from './auth'
import VisionSettings from './VisionSettings.vue'
import DatasheetImport from './DatasheetImport.vue'
import ComponentAccess from './ComponentAccess.vue'
import ModuleHeading from './ModuleHeading.vue'
import ComponentDetail from './ComponentDetail.vue'
import PhotoBatch from './PhotoBatch.vue'
const manualPhotos = ref<InstanceType<typeof PhotoBatch>>()
import Glyph from './Glyph.vue'
import type { InventoryProfile as Profile, InventoryItem as Item } from './inventory'

const props = defineProps<{ entryId?: string }>()
const emit = defineEmits<{ updated: [item: Item] }>()
const path = '/api/v1/components'
const items = ref<Item[]>([])
const detailId = ref<string | null>(null)
const visited = ref(new Set<string>())
const settings = ref(false)
const listing = computed(() => !props.entryId && !adding.value && !creating.value && !selected.value && !importing.value && !settings.value && !detailId.value)

function syncItem(item: Item) {
  const existing = items.value.find(row => row.id === item.id)
  if (existing) Object.assign(existing, item)
}
defineExpose({ syncItem })

function balance(item: Item, quantity: number) {
  item.quantity = quantity
  emit('updated', item)
}

function inspect(id: string) {
  visited.value.add(id)
  detailId.value = id
  window.scrollTo(0, 0)
}

const adding = ref(false)
const importBusy = ref(false)
const importing = ref<Item | 'new' | null>(null)
const imported = ref('')
const resourceRevision = ref(0)

function afterImport(id: string) {
  detailId.value = null
  const fromNew = importing.value === 'new'
  importing.value = null
  adding.value = false
  importBusy.value = false
  imported.value = '原件已保存至元件 #' + id + '，可在「技术资料」中查看'
  resourceRevision.value++
  if (fromNew) {
    keyword.value = ''
    lowStock.value = false
    search()
  } else void load()
}

const selected = ref<Item | null>(null)
const creating = ref(false)
const keyword = ref('')
const query = ref('')
const lowStock = ref(false)
const isLow = (item: Item) => item.minimumQuantity !== null && item.quantity < item.minimumQuantity
const visibleItems = computed(() => lowStock.value ? items.value.filter(isLow) : items.value)
const ready = ref(false)
const busy = ref(false)
const more = ref(false)
const error = ref('')
const pageSize = 20
const form = ref<Profile>(blank())

function blank(): Profile {
  return { manufacturer: '', packageType: '', parameters: [], name: '', model: '', category: '', specification: '', storageLocation: '', minimumQuantity: null }
}

async function load(append = false) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (props.entryId) {
      const item = await readDetail<Item>('stock', props.entryId)
      items.value = [item]
      inspect(item.id)
      if (imported.value) emit('updated', item)
      return
    }
    const params = new URLSearchParams({ keyword: query.value, lowStock: String(lowStock.value) })
    const last = append ? items.value.at(-1) : undefined
    if (last) params.set('before', last.id)
    const response = await fetch(`${path}?${params}`)
    if (!response.ok) throw new Error()
    const page: Item[] = await response.json()
    items.value = [...(append ? items.value : []), ...page.slice(0, pageSize)]
    more.value = page.length > pageSize
    if (!items.value.some(item => item.id === detailId.value)) detailId.value = null
    ready.value = true
  } catch (failure) {
    error.value = props.entryId && failure instanceof Error ? failure.message : '读取元器件失败，请重试'
  } finally {
    busy.value = false
  }
}

function search() {
  query.value = keyword.value.trim()
  void load()
}

onMounted(() => void load())

function edit(item: Item) {
  selected.value = item
  form.value = { name: item.name, model: item.model, category: item.category,
    manufacturer: item.manufacturer, packageType: item.packageType, parameters: item.parameters.map(p => ({ ...p })),
    specification: item.specification, storageLocation: item.storageLocation, minimumQuantity: item.minimumQuantity }
}

function closeForm() {
  error.value = ''
  selected.value = null
  creating.value = false
  if (adding.value) importing.value = null
  adding.value = false
}

async function save() {
  if (busy.value || !form.value.name.trim()) return
  busy.value = true
  error.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const id = selected.value?.id
    const model = form.value.model.trim()
    if (model && model !== selected.value?.model.trim()) {
      const check = await fetch('/api/v1/datasheets/matches?model=' + encodeURIComponent(model), { cache: 'no-store' })
      if (!check.ok) throw new Error()
      const { items: matches } = await check.json()
      const other = matches.find((m: Item) => m.id !== id)
      if (other && !window.confirm('已有同型号档案 #' + other.id + ' ' + other.name + ' ' + other.packageType +
        '，是否继续单独保存？')) return
    }
    const response = await fetch(id ? `${path}/${id}` : path, {
      method: id ? 'PUT' : 'POST', headers, body: JSON.stringify({ ...form.value, minimumQuantity: String(form.value.minimumQuantity ?? '') === ''
        ? null : Number(form.value.minimumQuantity) }),
    })
    if (!response.ok) throw new Error()
    const saved: Item = await response.json()
    if (await manualPhotos.value?.upload(saved.id)) resourceRevision.value++
    emit('updated', saved)
    if (id) items.value = items.value.map(item => item.id === id ? saved : item)
    else {
      query.value = ''
      keyword.value = ''
      lowStock.value = false
    }
    closeForm()
  } catch {
    error.value = '保存元器件失败，请重试'
  } finally {
    busy.value = false
  }
  if (!error.value && !detailId.value) await load()
}
</script>

<template>
  <section>
    <ModuleHeading icon="stock" title="元器件与库存" subtitle="元件档案、库存流水与采购记录">
      <template v-if="listing">
        <button :disabled="busy" @click="imported = ''; form = blank(); adding = true; importing = 'new'"><Glyph name="plus"/>添加元器件</button>
      </template>
    </ModuleHeading>
    <p v-if="error" role="alert">{{ error }}
      <button v-if="!creating && !selected" :disabled="busy" @click="load()">重新读取</button>
    </p>
    <p v-if="entryId && busy && !detailId" role="status">正在读取元器件</p>
    <p v-if="entryId && imported" role="status">{{ imported }}</p>
    <div v-if="settings" class="surface">
      <button class="quiet" @click="settings = false">← 返回元件列表</button>
      <h3>库存设置</h3>
      <ComponentAccess />
      <VisionSettings standalone :disabled="busy" />
    </div>
    <div v-if="adding" class="switches" role="group" aria-label="添加方式">
      <button :disabled="busy || importBusy" :aria-pressed="!creating" @click="creating = false">从原始资料整理</button>
      <button :disabled="busy || importBusy" :aria-pressed="creating" @click="creating = true">手工录入</button>
    </div>
    <div v-if="importing" v-show="!creating" class="surface">
      <DatasheetImport :target="importing === 'new' ? undefined : importing"
        @busy="value => importBusy = value" @close="importing = null; adding = false; importBusy = false" @saved="afterImport" />
    </div>
    <form class="profile" v-if="adding || selected" v-show="creating || selected" @submit.prevent="save">
      <h3>{{ selected ? '编辑元器件' : '添加元器件' }}</h3>
      <label>名称<input v-model="form.name" required maxlength="160" :disabled="busy"></label>
      <label>型号<input v-model="form.model" maxlength="160" :disabled="busy"></label>
      <label>厂商<input v-model="form.manufacturer" maxlength="160" :disabled="busy"></label>
      <label>封装<input v-model="form.packageType" maxlength="80" placeholder="如 SOT-23" :disabled="busy"></label>
      <label>分类<input v-model="form.category" maxlength="80" :disabled="busy"></label>
      <label>收纳位置<input v-model="form.storageLocation" maxlength="160" :disabled="busy"></label>
      <label>最低库存<input v-model.number="form.minimumQuantity" type="number" min="0" max="2147483647"
        step="1" placeholder="留空时不提醒" :disabled="busy"></label>
      <fieldset :disabled="busy">
        <legend>技术参数</legend>
        <div v-for="(p, i) in form.parameters" :key="i" class="parameter">
          <label>参数名<input v-model="p.name" required pattern=".*\S.*" maxlength="80" placeholder="工作电压"></label>
          <label>数值或描述<input v-model="p.value" required pattern=".*\S.*" maxlength="240" placeholder="2.7–5.5"></label>
          <label>单位<input v-model="p.unit" maxlength="32" placeholder="V"></label>
          <button type="button" :aria-label="'移除参数 ' + (i + 1)" @click="form.parameters.splice(i, 1)">移除</button>
        </div>
        <button v-if="form.parameters.length < 40" type="button"
          @click="form.parameters.push({ name: '', value: '', unit: '' })">＋ 添加参数</button>
      </fieldset>
      <label class="wide">规格与说明<textarea v-model="form.specification" maxlength="4000" rows="3" :disabled="busy" /></label>
      <PhotoBatch class="wide" ref="manualPhotos" :disabled="busy" />
      <div class="actions">
        <button :disabled="busy || !form.name.trim()" type="submit">保存档案</button>
        <button :disabled="busy" type="button" @click="closeForm">取消</button>
      </div>
    </form>

    <div v-if="listing" class="surface catalog">
      <form class="lookup" @submit.prevent="search">
        <input v-model="keyword" maxlength="160" type="search" :disabled="busy"
          aria-label="搜索元器件" placeholder="搜索元件、型号或位置" title="搜索名称、型号、厂商、封装、参数或位置">
        <button :disabled="busy" type="submit">搜索</button>
      </form>
      <div class="catalog-tools">
        <div class="switches" role="group" aria-label="库存筛选">
          <button :aria-pressed="!lowStock" :disabled="busy" @click="lowStock = false; search()">全部元件</button>
          <button :aria-pressed="lowStock" :disabled="busy" @click="lowStock = true; search()">仅看低库存</button>
        </div>
        <button class="quiet" @click="settings = true">库存设置</button>
      </div>
      <p v-if="imported" role="status">{{ imported }}</p>
      <p v-if="busy && !ready" role="status">正在读取元器件</p>
      <p v-else-if="!visibleItems.length && !busy && !error" class="blank">{{ lowStock ? '没有符合条件的低库存元件' : '没有符合条件的元器件' }}</p>
      <template v-if="visibleItems.length">
        <div class="parts column-labels" aria-hidden="true">
          <span>元件 / 型号</span><span>厂商 / 封装</span><span>收纳位置</span><span>库存 / 下限</span>
        </div>
        <button v-for="item in visibleItems" :key="item.id" class="parts part" @click="inspect(item.id)">
          <span class="part-title">
            <span class="part-icon"><Glyph name="stock" /></span>
            <span><strong>{{ item.name }}</strong><small>{{ item.model || item.category || '—' }}</small></span>
          </span>
          <span class="maker">{{ item.manufacturer || '—' }}<small>{{ item.packageType }}</small></span>
          <span class="location">{{ item.storageLocation || '未指定位置' }}</span>
          <span class="quantity" :class="{ warning: isLow(item) }">
            {{ item.quantity }} / {{ item.minimumQuantity ?? '—' }}
            <small v-if="isLow(item)">低库存</small>
          </span>
          <Glyph name="next" />
        </button>
      </template>
      <button v-if="more" :disabled="busy" @click="load(true)">加载更多</button>
    </div>
    <template v-for="item in items" :key="item.id">
      <ComponentDetail v-if="visited.has(item.id)" v-show="detailId === item.id && !selected && !importing"
        :direct="!!entryId" :item="item" :resource-revision="resourceRevision" @edit="edit(item)" @back="detailId = null"
        @link="imported = ''; importing = item" @balance="value => balance(item, value)" />
    </template>
  </section>
</template>

<style scoped>
.catalog-tools, .part-title { display: flex; align-items: center; gap: 12px; }
.catalog-tools { justify-content: space-between; flex-wrap: wrap; margin: 20px 0; }
.catalog-tools .switches { margin: 0; }
.parts {
  display: grid;
  grid-template-columns: 2fr 1.3fr 1fr 1fr 20px;
  align-items: center;
  gap: 14px;
  width: 100%;
}
.column-labels { background: #f5f8fc; color: var(--muted); padding: 10px 14px; font-size: 13px; border-radius: 8px; }
.catalog .part {
  text-align: left;
  background: white;
  color: var(--ink);
  border-radius: 0;
  border-bottom: 1px solid #edf1f8;
  padding: 15px 14px;
}
.catalog .part:hover { background: #f4f8ff; filter: none; }
.part-icon { display: grid; place-items: center; flex: none; color: #2861eb; background: #edf4ff; width: 38px; height: 38px; border-radius: 11px; }
.part small { display: block; color: var(--muted); font-size: 13px; }
.quantity { color: #067766; font-weight: 600; font-variant-numeric: tabular-nums; }
.warning, .warning small { color: #b63d20; }
.warning small { display: inline-block; margin-left: 4px; padding: 2px 6px; border-radius: 6px; background: #fff0e9; font-size: 12px; }
.profile h3 { margin: 0; }
.profile { grid-template-columns: repeat(auto-fit, minmax(min(15rem, 100%), 1fr)); }
.profile :is(h3, fieldset, .wide, .actions) { grid-column: 1 / -1; }
.profile :is(label, fieldset, textarea) { min-width: 0; }
fieldset { border: 1px solid #d5dfea; border-radius: .5rem; }
.parameter { display: grid; grid-template-columns: 2fr 2fr 1fr auto; gap: .5rem; align-items: end; margin-bottom: .75rem; }
.parameter button, .actions button + button { background: #edf3f9; color: #214b78; }
.actions { display: flex; flex-wrap: wrap; gap: .5rem; }

@media (max-width: 990px) {
  .parts { grid-template-columns: minmax(0,1fr) minmax(64px,auto) 18px; gap: 6px; }
  .column-labels, .maker { display: none; }
  .catalog .part { padding: 14px 0; }
  .location { grid-row: 2; padding-left: 50px; color: var(--muted); font-size: 13px; }
  .quantity { grid-row: 1 / 3; grid-column: 2; max-width: 90px; text-align: right; }
  .part > svg { grid-row: 1 / 3; grid-column: 3; }
  .parameter { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
