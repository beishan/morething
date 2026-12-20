<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { readDetail } from './detail'
import VisionSettings from './VisionSettings.vue'
import DatasheetImport from './DatasheetImport.vue'
import ComponentAccess from './ComponentAccess.vue'
import ComponentDetail from './ComponentDetail.vue'
import ComponentCategories from './ComponentCategories.vue'
import ComponentEditor from './ComponentEditor.vue'
import Glyph from './Glyph.vue'
import { categoriesOf, workspacePath, write, type InventoryItem as Item, type Workspace } from './inventory'

const props = defineProps<{ entryId?: string }>()
const emit = defineEmits<{ updated: [item: Item] }>()
const data = ref<Workspace>({ settings: { categories: [], cards: true, revision: 0 }, counts: [] })
const cats = computed(() => categoriesOf(data.value))
const filter = ref('')
const keyword = ref('')
const query = ref('')
const low = ref(false)
const items = ref<Item[]>([])
const current = ref<Item>()
const page = ref<'list'|'detail'|'categories'|'import'|'settings'>('list')
const stockFirst = ref(false)
const showingStock = ref(false)
const titles = computed(() => ({
  list: '元器件与库存', detail: showingStock.value ? '库存调整与流水' : '元件详情',
  categories: '分类与参数模板',
  import: '从原始资料整理', settings: '库存设置',
}))
const modalOpen = ref(false)
const editing = ref(false)
const lastCreated = ref('')
const editRevision = ref(0)
const busy = ref(false)
const error = ref('')
const message = ref('')
const more = ref(false)
const initial = ref('')
const ready = ref(false)
const lowCount = computed(() => data.value.counts.reduce((s,c) => s + c.low, 0))
const counts = computed(() => {
  const totals = new Map<string, number>()
  for (const c of data.value.counts) {
    totals.set('', (totals.get('') || 0) + c.count)
    if (c.name) totals.set(c.name, c.count)
  }
  for (const c of [...cats.value].reverse()) {
    if (c.parent) totals.set(c.parent, (totals.get(c.parent) || 0) + (totals.get(c.name) || 0))
  }
  return totals
})
function syncItem(item: Item) {
  const existing = items.value.find(row => row.id === item.id)
  if (existing) Object.assign(existing, item)
  if (current.value?.id === item.id) current.value = item
}
defineExpose({ syncItem })

async function run(fn: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await fn() }
  catch (e) { error.value = e instanceof Error && e.message.includes('请') ? e.message : '操作失败，请检查网络后重试' }
  finally { busy.value = false }
}
async function workspace() {
  const r = await fetch(workspacePath)
  if (!r.ok) throw new Error()
  data.value = await r.json()
  if (!cats.value.some(c => c.name === filter.value)) filter.value = ''
  ready.value = true
}
function show(next: typeof page.value) {
  page.value = next
  showingStock.value = next === 'detail' && stockFirst.value
  message.value = error.value = ''
  window.scrollTo(0,0)
}
async function list(append = false) {
  const params = new URLSearchParams({ keyword: query.value, lowStock: String(low.value) })
  if (filter.value) params.set('category', filter.value)
  if (append && items.value.length) params.set('before', items.value.at(-1)!.id)
  const response = await fetch('/api/v1/components?' + params)
  if (!response.ok) throw new Error()
  const rows: Item[] = await response.json()
  items.value = [...(append ? items.value : []), ...rows.slice(0,20)]
  more.value = rows.length > 20
}
function search(name = filter.value) {
  filter.value = name
  query.value = keyword.value.trim()
  items.value = []
  more.value = false
  void run(() => list())
}
function back() {
  show('list')
  current.value = undefined
  void run(async () => {
    await workspace()
    if (props.entryId) {
      current.value = await readDetail<Item>('stock', props.entryId)
      show('detail')
    } else await list()
  })
}
function inspect(id: string, imported = false, stock = false) {
  stockFirst.value = stock
  void run(async () => {
    const item = await readDetail<Item>('stock', id)
    current.value = item
    syncItem(item)
    emit('updated', item)
    show('detail')
    if (imported) message.value = '原件已保存，可在「资料与笔记」查看'
    await workspace()
  })
}
function editor(edit = false, name = filter.value) {
  initial.value = name
  editing.value = edit
  modalOpen.value = true
}
function closeEditor(partialId?: string) {
  modalOpen.value = false
  if (partialId) inspect(partialId)
}
function saved(item: Item) {
  modalOpen.value = false
  if (editing.value) {
    stockFirst.value = showingStock.value
    editRevision.value++
  }
  syncItem(item)
  emit('updated', item)
  lastCreated.value = editing.value ? '' : item.id
  message.value = editing.value ? '元件已更新' : '已新增「' + item.name + '」'
  if (page.value === 'list') {
    void run(async () => {
      await workspace()
      await list()
    })
  }
}
function changeView(cards: boolean) {
  void run(async () => {
    await write(workspacePath + '/view?cards=' + cards)
    data.value.settings.cards = cards
  })
}
onMounted(back)
</script>

<template>
  <section class="inv">
    <div class="inv-bar heading">
      <h2>{{ titles[page] }}</h2>
      <label v-if="showingStock && !entryId && items.length > 1">
        <select :value="current?.id" :disabled="busy" aria-label="切换库存元件"
          @change="event => inspect((event.target as HTMLSelectElement).value, false, true)">
          <option v-if="current && !items.some(i => i.id === current?.id)" :value="current.id">{{ current.name }}</option>
          <option v-for="i in items" :key="i.id" :value="i.id">{{ i.name }} · #{{ i.id }}</option>
        </select>
      </label>
      <div v-if="page === 'list' && !entryId" class="inv-bar">
        <button class="quiet" :disabled="busy" @click="show('settings')">库存设置</button>
        <button class="quiet" :disabled="busy" @click="show('import')">从原始资料整理</button>
        <button :disabled="busy || !ready" @click="editor()">＋ 新增元器件</button>
      </div>
    </div>
    <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="back">重新读取</button></p>
    <p v-if="message" role="status">{{ message }}
      <button v-if="lastCreated && page !== 'detail'" class="quiet" :disabled="busy" @click="inspect(lastCreated)">查看详情 →</button>
    </p>
    <ComponentEditor v-if="modalOpen" :data="data" @changed="next => data = next" :initial="initial" :item="editing ? current : undefined"
      @saved="saved" @cancel="closeEditor" />
    <div v-if="page === 'settings'" class="surface">
      <button class="quiet" @click="back">← 返回元件库</button>
      <ComponentAccess /><VisionSettings standalone :disabled="busy" />
    </div>
    <ComponentCategories v-else-if="page === 'categories'" :data="data" :initial="filter"
      @changed="next => data = next" @use="name => editor(false, name)" @back="back" />
    <div v-else-if="page === 'import'" class="surface">
      <DatasheetImport :target="current"
        @close="current ? show('detail') : back()" @saved="id => inspect(id,true)" />
    </div>
    <ComponentDetail v-else-if="page === 'detail' && current" :key="current.id + '-' + editRevision" :direct="!!entryId" :item="current" :stock-first="stockFirst"
      @stock="active => showingStock = active" @edit="editor(true)" @back="back" @link="show('import')" @updated="item => { syncItem(item); emit('updated', item) }" />
    <div v-else-if="!entryId" class="inv-layout">
      <div class="surface inv-tree">
        <div class="inv-bar"><strong>元件分类</strong><button class="quiet" :disabled="busy || !ready" @click="show('categories')">管理</button></div>
        <button :disabled="busy" :aria-pressed="!filter" @click="search('')">全部元件 <small>{{ counts.get('') || 0 }}</small></button>
        <button v-for="c in cats" :key="c.name" :disabled="busy" :aria-pressed="filter === c.name"
          :style="{paddingLeft: 10 + Math.min(c.depth,4) * 12 + 'px'}" @click="search(c.name)">
          <span>{{ c.depth ? '↳ ' : '' }}{{ c.name }}</span><small>{{ counts.get(c.name) || 0 }}</small>
        </button>
        <select v-model="filter" aria-label="元件分类" :disabled="busy" @change="search()">
          <option value="">全部元件</option><option v-for="c in cats" :key="c.name" :value="c.name">{{ c.name }}</option>
        </select>
      </div>
      <div class="catalog">
        <form class="lookup" @submit.prevent="search()">
          <input v-model="keyword" type="search" maxlength="160" aria-label="搜索元器件" placeholder="名称、型号、位置或参数，如 阻值=10kΩ" :disabled="busy">
          <button :disabled="busy">搜索</button>
        </form>
        <div class="inv-bar tools">
          <button :aria-pressed="low" :disabled="busy" @click="low = !low; search()">低库存 {{ lowCount }}</button>
          <div class="switches">
            <button :disabled="busy" :aria-pressed="data.settings.cards" @click="changeView(true)">卡片</button>
            <button :disabled="busy" :aria-pressed="!data.settings.cards" @click="changeView(false)">表格</button>
          </div>
        </div>
        <p v-if="!items.length && !error" class="blank">{{ busy ? '正在读取…' : '暂无匹配元件' }}</p>
        <div v-else :class="data.settings.cards ? 'tiles' : 'rows'">
          <div v-for="item in items" :key="item.id" class="part-wrap">
            <button class="part" :disabled="busy" @click="inspect(item.id)">
              <span class="photo">
                <img v-if="item.cover" :src="item.cover" loading="lazy" :alt="item.name">
                <Glyph v-else name="stock"/>
              </span>
              <span class="identity">
                <strong>{{ item.name }}</strong>
                <small>{{ [item.model, item.category].filter(Boolean).join(' · ') || '未分类' }}</small>
                <small v-if="!data.settings.cards">{{ [item.manufacturer,item.packageType,...item.parameters.slice(0,3).map(p => p.value + p.unit)].filter(Boolean).join(' · ') }}</small>
              </span>
              <span class="place">{{ item.storageLocation || '未分配' }}{{ item.locations.length > 1 ? ' 等 ' + item.locations.length + ' 处' : '' }}</span>
              <strong class="quantity" :class="{ warning: item.minimumQuantity !== null && item.quantity < item.minimumQuantity }">
                {{ item.quantity }} {{ item.unit }}<small v-if="item.minimumQuantity !== null && item.quantity < item.minimumQuantity">低库存</small>
              </strong>
            </button>
            <button v-if="!data.settings.cards" class="quiet" :disabled="busy" @click="inspect(item.id, false, true)">调整</button>
          </div>
        </div>
        <button v-if="more" class="quiet" :disabled="busy" @click="run(() => list(true))">加载更多</button>
      </div>
    </div>
    <p v-else-if="busy" role="status">正在读取…</p>
  </section>
</template>

<style>
.inv { container-type:inline-size }
.inv .inv-bar { display:flex; align-items:center; justify-content:space-between; gap:12px; flex-wrap:wrap }
.inv :is(h2,h3) { margin:0 }
.inv .heading { margin-bottom:20px }
.inv .inv-layout { display:grid; grid-template-columns:180px minmax(0,1fr); align-items:start; gap:16px; margin-top:14px }
.inv .inv-layout > .surface { margin:0 }
.inv .inv-tree { display:grid; gap:4px; padding:12px }
.inv .inv-tree > button { display:flex; justify-content:space-between; align-items:center; text-align:left; gap:6px; padding:10px; overflow-wrap:anywhere }
.inv .inv-tree > button[aria-pressed=false] { background:white; color:#475875 }
.inv .inv-tree > button[aria-pressed=true], .inv .inv-tree > button:hover { background:#eaf1ff; color:#2055da; font-weight:600 }
.inv .inv-tree select { display:none }
.inv .inv-fields { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr)); gap:14px; align-items:end }
.inv .inv-fields > *, .inv .inv-layout > *, .inv .inv-bar > * { min-width:0 }
.inv .tools { margin:12px 0 }
.inv .tools .switches { margin:0 }
.inv .tiles { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:14px }
.inv .catalog .part { display:grid; text-align:left; align-items:center; width:100%; gap:10px; grid-template-columns:1fr auto; background:white; color:var(--ink); padding:0 13px 14px; border-radius:13px; border:1px solid var(--line); overflow:hidden }
.inv .catalog .part:hover { filter:none; box-shadow:0 4px 14px #17337314; border-color:#91b6fd }
.inv .part > * { min-width:0; overflow-wrap:anywhere }
.inv .part .photo { display:grid; place-items:center; background:linear-gradient(135deg,#f7faff,#e5ebf5); color:#809ac6; height:138px; margin:0 -13px; grid-column:1/-1 }
.inv .photo img { width:100%; height:138px; object-fit:contain }
.inv .photo svg { width:48px; height:48px }
.inv .identity { grid-column:1/-1; display:grid; gap:5px }
.inv .identity strong { font-size:15px }
.inv .identity small,.inv .place { font-size:13px; color:var(--muted) }
.inv .quantity { color:#2056d8; font-size:16px }
.inv .warning { color:#ad4600 }
.inv .warning small { display:block; font-size:12px }
.inv .part-wrap { min-width:0 }
.inv .tiles .part { height:100% }
.inv .rows .part-wrap { display:grid; grid-template-columns:minmax(0,1fr) auto; align-items:center; background:white; padding-right:10px; border-bottom:1px solid var(--line) }
.inv .rows .part { grid-template-columns:66px 2fr 1fr 80px; padding:12px; border-radius:0; border:0 }
.inv .rows .part > * { grid-column:auto; margin:0 }
.inv .rows .photo,.inv .rows img { height:60px; border-radius:8px }
@container(max-width:860px) { .inv .tiles { grid-template-columns:repeat(2,minmax(0,1fr)) } }
@container(max-width:675px) {
  .inv .inv-layout { grid-template-columns:1fr }
  .inv .inv-tree:has(select) > button { display:none }
  .inv .inv-tree select { display:block }
  .inv .inv-tree:not(:has(select)) { display:flex; flex-wrap:wrap }
  .inv .rows .part { grid-template-columns:45px minmax(0,1fr) auto; padding:8px; gap:6px }
  .inv .rows .place { grid-column:2/-1; grid-row:2 }
}
@container(max-width:415px) { .inv .tiles { grid-template-columns:1fr } }
</style>
