<script setup lang="ts">
import { computed, ref } from 'vue'
import { csrfHeaders } from './auth'
import VisionSettings from './VisionSettings.vue'
import ArchiveHistory from './ArchiveHistory.vue'
import DatasheetImport from './DatasheetImport.vue'
import ComponentAccess from './ComponentAccess.vue'
import ComponentStock from './ComponentStock.vue'
import ComponentPurchases from './ComponentPurchases.vue'
import TechnicalResources from './TechnicalResources.vue'

interface Parameter { name: string; value: string; unit: string }
interface Profile {
  manufacturer: string; packageType: string; parameters: Parameter[]
  name: string; model: string; category: string; specification: string; storageLocation: string; minimumQuantity: number | null
}
interface Item extends Profile { id: string; quantity: number }
const path = '/api/v1/components'
const items = ref<Item[]>([])
const opened = ref<string[]>([])
const openedResources = ref<string[]>([])
const openedPurchases = ref<string[]>([])
const stockRevisions = ref<Record<string, number>>({})

function updateFromPurchase(item: Item, quantity: number) {
  item.quantity = quantity
  stockRevisions.value[item.id] = (stockRevisions.value[item.id] ?? 0) + 1
}
const importing = ref<Item | 'new' | null>(null)
const imported = ref('')
const resourceRevision = ref(0)

function afterImport(id: string) {
  const fromNew = importing.value === 'new'
  importing.value = null
  imported.value = '手册已保存至元件 #' + id + '，可在「相关技术资料」中查看原件'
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
    const params = new URLSearchParams({ keyword: query.value, lowStock: String(lowStock.value) })
    const last = append ? items.value.at(-1) : undefined
    if (last) params.set('before', last.id)
    const response = await fetch(`${path}?${params}`)
    if (!response.ok) throw new Error()
    const page: Item[] = await response.json()
    items.value = [...(append ? items.value : []), ...page.slice(0, pageSize)]
    more.value = page.length > pageSize
    ready.value = true
  } catch {
    error.value = '读取元器件失败，请重试'
  } finally {
    busy.value = false
  }
}

function search() {
  query.value = keyword.value.trim()
  void load()
}

function openLibrary(event: Event) {
  if ((event.target as HTMLDetailsElement).open && !ready.value) void load()
}

function edit(item?: Item) {
  selected.value = item ?? null
  creating.value = !item
  form.value = item ? { name: item.name, model: item.model, category: item.category,
    manufacturer: item.manufacturer, packageType: item.packageType, parameters: item.parameters.map(p => ({ ...p })),
    specification: item.specification, storageLocation: item.storageLocation, minimumQuantity: item.minimumQuantity } : blank()
}

function closeForm() {
  selected.value = null
  creating.value = false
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
  if (!error.value) await load()
}
</script>

<template>
  <section>
    <details open @toggle="openLibrary">
      <summary><h2>元器件与库存</h2></summary>
      <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="load()">重新读取</button></p>
      <p v-if="busy && !ready" role="status">正在读取元器件</p>
      <template v-if="ready">
        <form @submit.prevent="search">
          <label>搜索元件、厂商、封装、参数或位置
            <input v-model="keyword" maxlength="160" type="search" :disabled="busy || !!importing">
          </label>
          <label class="toggle">
            <input v-model="lowStock" type="checkbox" :disabled="busy || !!importing" @change="search">
            仅看低库存
          </label>
          <button :disabled="busy || !!importing" type="submit">搜索</button>
        </form>
        <ComponentAccess />
        <div v-if="!creating && !selected && !importing" class="actions">
          <button :disabled="busy" @click="edit()">添加元器件</button>
          <button :disabled="busy" @click="imported = ''; importing = 'new'">从 PDF 录入</button>
        </div>
        <VisionSettings standalone v-if="!creating && !selected && !importing" :disabled="busy" />
        <p v-if="imported" role="status">{{ imported }}</p>
        <DatasheetImport v-if="importing === 'new'" @close="importing = null" @saved="afterImport" />
        <form class="profile" v-if="creating || selected" @submit.prevent="save">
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
          <div class="actions">
            <button :disabled="busy || !form.name.trim()" type="submit">保存档案</button>
            <button :disabled="busy" type="button" @click="closeForm">取消</button>
          </div>
        </form>
        <p v-if="!visibleItems.length && !busy">没有符合条件的元器件</p>
        <article v-for="item in items" v-show="!lowStock || isLow(item)" :key="item.id">
          <h3>{{ item.name }} <small>库存 {{ item.quantity }}</small></h3>
          <p v-if="item.minimumQuantity !== null" :class="{ warning: isLow(item) }">
            {{ isLow(item) ? '低库存 · ' : '' }}最低库存 {{ item.minimumQuantity }}
          </p>
          <p v-if="item.manufacturer || item.packageType || item.model || item.category || item.storageLocation">{{ [item.model, item.manufacturer, item.packageType, item.category, item.storageLocation].filter(Boolean).join(' · ') }}</p>
          <dl v-if="item.parameters.length">
            <template v-for="(p, i) in item.parameters" :key="i">
              <dt>{{ p.name }}</dt><dd>{{ p.value }} {{ p.unit }}</dd>
            </template>
          </dl>
          <p v-if="item.specification" class="specification">{{ item.specification }}</p>
          <div v-if="!importing && !creating && !selected" class="actions">
            <button :disabled="busy" @click="edit(item)">编辑档案</button>
            <button :disabled="busy" @click="imported = ''; importing = item">关联数据手册</button>
          </div>
          <ArchiveHistory :key="resourceRevision" :id="item.id" />
          <DatasheetImport v-if="importing === item" :target="item" @close="importing = null" @saved="afterImport" />
          <details @toggle="event => {
            if ((event.target as HTMLDetailsElement).open && !opened.includes(item.id)) opened.push(item.id)
          }">
            <summary>出入库、盘点与流水</summary>
            <ComponentStock v-if="opened.includes(item.id)" :component-id="item.id"
              :revision="stockRevisions[item.id] ?? 0" :quantity="item.quantity" @stock-changed="value => item.quantity = value" />
          </details>
          <details @toggle="event => {
            if ((event.target as HTMLDetailsElement).open && !openedPurchases.includes(item.id)) openedPurchases.push(item.id)
          }">
            <summary>采购与到货</summary>
            <ComponentPurchases v-if="openedPurchases.includes(item.id)" :component-id="item.id"
              @received="quantity => updateFromPurchase(item, quantity)" />
          </details>
          <details @toggle="event => {
            if ((event.target as HTMLDetailsElement).open && !openedResources.includes(item.id)) openedResources.push(item.id)
          }">
            <summary>相关技术资料</summary>
            <TechnicalResources :key="resourceRevision" v-if="openedResources.includes(item.id)" :component-id="item.id" />
          </details>
        </article>
        <button v-if="more" :disabled="busy" @click="load(true)">加载更多</button>
      </template>
    </details>
  </section>
</template>

<style scoped>
summary { cursor: pointer; }
summary h2 { display: inline; }
form, article details { margin-block: .75rem; }
article { padding-block: .75rem; border-top: 1px solid #d5dfea; overflow-wrap: anywhere; }
.toggle { display: flex; align-items: center; }
.toggle input { width: auto; }
.warning { color: #9b351e; font-weight: 600; }
small { font-size: .85rem; color: #214b78; }
textarea { font: inherit; padding: .65rem; }
.specification { white-space: pre-wrap; }
.profile { grid-template-columns: repeat(auto-fit, minmax(min(15rem, 100%), 1fr)); }
.profile :is(h3, fieldset, .wide, .actions) { grid-column: 1 / -1; }
.profile :is(label, fieldset, textarea) { min-width: 0; }
fieldset { border: 1px solid #d5dfea; border-radius: .5rem; }
.parameter { display: grid; grid-template-columns: 2fr 2fr 1fr auto; gap: .5rem; align-items: end; margin-bottom: .75rem; }
.parameter button, .actions button + button { background: #edf3f9; color: #214b78; }
.actions { display: flex; flex-wrap: wrap; gap: .5rem; }
dl { display: grid; grid-template-columns: 38% 1fr; background: #f3f7fb; border-left: 3px solid #327575; }
dt, dd { padding: .45rem .75rem; margin: 0; border-bottom: 1px solid white; }
dt { color: #415e78; }
dd { font-variant-numeric: tabular-nums; font-weight: 600; }
@media (max-width: 36rem) {
  .parameter { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
