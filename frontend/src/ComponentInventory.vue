<script setup lang="ts">
import { computed, ref } from 'vue'
import { csrfHeaders } from './auth'
import ComponentStock from './ComponentStock.vue'
import ComponentPurchases from './ComponentPurchases.vue'
import TechnicalResources from './TechnicalResources.vue'

interface Profile { name: string; model: string; category: string; specification: string; storageLocation: string; minimumQuantity: number | null }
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
  return { name: '', model: '', category: '', specification: '', storageLocation: '', minimumQuantity: null }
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
    <details @toggle="openLibrary">
      <summary><h2>元器件与库存</h2></summary>
      <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="load()">重新读取</button></p>
      <p v-if="busy && !ready" role="status">正在读取元器件</p>
      <template v-if="ready">
        <form @submit.prevent="search">
          <label>搜索名称、型号、规格或位置
            <input v-model="keyword" maxlength="160" type="search" :disabled="busy">
          </label>
          <label class="toggle">
            <input v-model="lowStock" type="checkbox" :disabled="busy" @change="search">
            仅看低库存
          </label>
          <button :disabled="busy" type="submit">搜索</button>
        </form>
        <button v-if="!creating && !selected" :disabled="busy" @click="edit()">添加元器件</button>
        <form v-if="creating || selected" @submit.prevent="save">
          <h3>{{ selected ? '编辑元器件' : '添加元器件' }}</h3>
          <label>名称<input v-model="form.name" required maxlength="160" :disabled="busy"></label>
          <label>型号<input v-model="form.model" maxlength="160" :disabled="busy"></label>
          <label>分类<input v-model="form.category" maxlength="80" :disabled="busy"></label>
          <label>收纳位置<input v-model="form.storageLocation" maxlength="160" :disabled="busy"></label>
          <label>最低库存<input v-model.number="form.minimumQuantity" type="number" min="0" max="2147483647"
            step="1" placeholder="留空时不提醒" :disabled="busy"></label>
          <label>规格与说明<textarea v-model="form.specification" maxlength="4000" rows="3" :disabled="busy" /></label>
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
          <p v-if="item.model || item.category || item.storageLocation">{{ [item.model, item.category, item.storageLocation].filter(Boolean).join(' · ') }}</p>
          <p v-if="item.specification" class="specification">{{ item.specification }}</p>
          <button :disabled="busy || creating || !!selected" @click="edit(item)">编辑档案</button>
          <details @toggle="event => {
            if ((event.target as HTMLDetailsElement).open && !opened.includes(item.id)) opened.push(item.id)
          }">
            <summary>库存流水</summary>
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
            <TechnicalResources v-if="openedResources.includes(item.id)" :component-id="item.id" />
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
.actions { display: flex; gap: .5rem; }
</style>
