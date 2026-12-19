<script setup lang="ts">
import { ref, watch } from 'vue'
import { csrfHeaders } from './auth'
import { requestKey } from './inventory'

const props = defineProps<{ componentId: string; revision: number; quantity: number }>()
const emit = defineEmits<{ stockChanged: [quantity: number] }>()
const path = `/api/v1/components/${props.componentId}/movements`
const types = { RECEIPT: '入库', USE: '领用', RETURN: '退回', DISCARD: '报废', COUNT: '盘点' }
type Kind = keyof typeof types
interface Movement {
  id: string
  kind: Kind
  quantity: number
  balanceAfter: number
  balanceBefore: number | null
  note: string
  createdAt: string
}

const composing = ref(false)
const history = ref<Movement[]>([])
const kind = ref<Kind>('RECEIPT')
const expectedBalance = ref<number | null>(null)
function selectKind() {
  expectedBalance.value = kind.value === 'COUNT' ? props.quantity : null
}
const amount = ref<number | ''>('')
const note = ref('')
const more = ref(false)
const busy = ref(false)
const error = ref('')
const pageSize = 20
let pending: { key: string; content: string } | undefined

async function load(append = false) {
  const last = append ? history.value.at(-1) : null
  const response = await fetch(last ? `${path}?before=${last.id}` : path)
  if (!response.ok) throw new Error('读取库存流水失败，请重试')
  const page: Movement[] = await response.json()
  history.value = [...(append ? history.value : []), ...page.slice(0, pageSize)]
  more.value = page.length > pageSize
  if (!append) {
    const quantity = page[0]?.balanceAfter ?? 0
    emit('stockChanged', quantity)
    return quantity
  }
  return undefined
}

async function run(operation: () => Promise<unknown>) {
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

function refresh() {
  void run(async () => {
    const latest = await load()
    if (kind.value === 'COUNT' && expectedBalance.value === null) expectedBalance.value = latest ?? null
  })
}

function save() {
  const quantity = Number(amount.value)
  const counting = kind.value === 'COUNT'
  if (amount.value === '' || !Number.isInteger(quantity) || quantity < (counting ? 0 : 1)
      || quantity > 2147483647 || (counting && expectedBalance.value === null)) return
  const input = { kind: kind.value, quantity, note: note.value, expectedBalance: expectedBalance.value }
  const content = JSON.stringify(input)
  if (pending?.content !== content) pending = { key: requestKey(), content }
  const key = pending.key
  void run(async () => {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(path, { method: 'POST', headers, body: JSON.stringify({ ...input, requestKey: key }) })
    if (response.status === 409 && counting) {
      pending = undefined
      expectedBalance.value = null
      expectedBalance.value = await load() ?? null
      throw new Error('账面库存已变动，请核对最新数量后重新提交盘点')
    }
    if (response.status === 422) throw new Error('库存不足或变动后数量超出范围')
    if (!response.ok) throw new Error('登记库存失败，请重试')
    const result: { quantity: number } = await response.json()
    pending = undefined
    emit('stockChanged', result.quantity)
    amount.value = ''
    note.value = ''
    composing.value = false
    const latest = await load()
    if (counting) expectedBalance.value = latest ?? result.quantity
  })
}

watch(() => props.revision, () => void run(() => load()), { immediate: true })
</script>

<template>
  <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="refresh">刷新流水</button></p>
  <button :disabled="busy" @click="composing = !composing">{{ composing ? '返回流水' : '出入库与盘点' }}</button>
  <form v-if="composing" class="entry-form" @submit.prevent="save">
    <label>库存变动
      <select v-model="kind" :disabled="busy" @change="selectKind">
        <option v-for="(label, value) in types" :key="value" :value="value">{{ label }}</option>
      </select>
    </label>
    <p v-if="kind === 'COUNT' && expectedBalance !== null">盘点前账面数量 {{ expectedBalance }}</p>
    <label>{{ kind === 'COUNT' ? '实盘数量' : '数量' }}
      <input v-model.number="amount" type="number" required :min="kind === 'COUNT' ? 0 : 1"
        max="2147483647" step="1" :disabled="busy">
    </label>
    <label>备注<input v-model="note" maxlength="1000" :disabled="busy"></label>
    <button type="submit" :disabled="busy || amount === '' || (kind === 'COUNT' && expectedBalance === null)">{{ kind === 'COUNT' ? '确认盘点' : '登记变动' }}</button>
  </form>
  <p v-if="!composing && !history.length && !busy">暂无库存流水</p>
  <ol v-if="!composing && history.length">
    <li v-for="entry in history" :key="entry.id">
      <strong>{{ types[entry.kind] }} {{ entry.quantity }}</strong>
      <template v-if="entry.kind === 'COUNT' && entry.balanceBefore !== null">
        · 原账面 {{ entry.balanceBefore }} · 差额 {{ entry.balanceAfter - entry.balanceBefore }}
      </template>
      · 余量 {{ entry.balanceAfter }}
      <time :datetime="entry.createdAt">{{ new Date(entry.createdAt).toLocaleString() }}</time>
      <p v-if="entry.note">{{ entry.note }}</p>
    </li>
  </ol>
  <button v-if="more && !composing" :disabled="busy" @click="run(() => load(true))">更多流水</button>
</template>

<style scoped>
form { margin-block: .75rem; }
select { font: inherit; padding: .5rem; }
ol { padding-left: 1.5rem; }
li { margin-block: .5rem; overflow-wrap: anywhere; }
time { display: block; color: #48596a; }
li p { margin: .25rem 0; }
</style>
