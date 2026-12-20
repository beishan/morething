<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { csrfHeaders } from './auth'
import { requestKey } from './inventory'

const props = defineProps<{ componentId: string; locations: { name: string; quantity: number }[] }>()
const emit = defineEmits<{ received: [quantity: number] }>()
const path = `/api/v1/components/${props.componentId}/purchases`
interface Purchase {
  id: string
  purchasedOn: string
  vendor: string
  purchaseUrl: string
  orderedQuantity: number
  receivedQuantity: number
}

const composing = ref(false)
const purchases = ref<Purchase[]>([])
const purchasedOn = ref('')
const vendor = ref('')
const purchaseUrl = ref('')
const orderedQuantity = ref<number | ''>('')
const receiving = ref<Purchase | null>(null)
const receivedQuantity = ref<number | ''>('')
const busy = ref(false)
const more = ref(false)
const error = ref('')
const pageSize = 20
const location = ref(props.locations[0].name)
let pending: { location: string; purchase: string; quantity: number; key: string } | undefined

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
  const last = append ? purchases.value.at(-1) : undefined
  const response = await fetch(last ? `${path}?before=${last.id}` : path)
  if (!response.ok) throw new Error('读取采购记录失败，请重试')
  const page: Purchase[] = await response.json()
  purchases.value = [...(append ? purchases.value : []), ...page.slice(0, pageSize)]
  more.value = page.length > pageSize
}

async function submit(path: string, body: object) {
  const headers = new Headers(await csrfHeaders())
  headers.set('Content-Type', 'application/json')
  return fetch(path, { method: 'POST', headers, body: JSON.stringify(body) })
}

function create() {
  const quantity = Number(orderedQuantity.value)
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > 2147483647 || !purchasedOn.value) return
  void run(async () => {
    const response = await submit(path, {
      purchasedOn: purchasedOn.value, vendor: vendor.value, purchaseUrl: purchaseUrl.value, orderedQuantity: quantity,
    })
    if (response.status === 400) throw new Error('请检查购买日期、数量和购买链接，链接须使用 HTTP 或 HTTPS')
    if (!response.ok) throw new Error('保存采购记录失败，请重试')
    composing.value = false
    vendor.value = ''
    purchaseUrl.value = ''
    orderedQuantity.value = ''
    await load()
  })
}

function select(purchase: Purchase) {
  receiving.value = purchase
  receivedQuantity.value = ''
}

function receive() {
  const purchase = receiving.value
  const quantity = Number(receivedQuantity.value)
  if (!purchase || !Number.isInteger(quantity) || quantity < 1 || quantity > purchase.orderedQuantity - purchase.receivedQuantity) return
  if (!pending || pending.purchase !== purchase.id || pending.quantity !== quantity || pending.location !== location.value) {
    pending = { location: location.value, purchase: purchase.id, quantity, key: requestKey() }
  }
  const key = pending.key
  void run(async () => {
    const response = await submit(`${path}/${purchase.id}/receipts`, { requestKey: key, quantity, location: location.value })
    if (response.status === 422) throw new Error('数量超出剩余未收货数量或库存范围，请刷新采购记录')
    if (!response.ok) throw new Error('登记到货失败，请重试')
    const result: { purchase: Purchase; quantity: number } = await response.json()
    purchases.value = purchases.value.map(item => item.id === result.purchase.id ? result.purchase : item)
    receiving.value = null
    pending = undefined
    emit('received', result.quantity)
  })
}

onMounted(() => void run(() => load()))
</script>

<template>
  <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="run(async () => {
    await load()
    if (receiving) receiving = purchases.find(item => item.id === receiving?.id) ?? null
  })">刷新采购记录</button></p>
  <button v-if="!receiving" :disabled="busy" @click="composing = !composing">{{ composing ? '收起采购表单' : '＋ 新增采购' }}</button>
  <form v-if="composing" class="entry-form" @submit.prevent="create">
    <label>购买日期<input v-model="purchasedOn" type="date" required :disabled="busy"></label>
    <label>商家<input v-model="vendor" maxlength="160" :disabled="busy"></label>
    <label>购买链接<input v-model="purchaseUrl" type="url" maxlength="2048" :disabled="busy"></label>
    <label>购买数量<input v-model.number="orderedQuantity" type="number" min="1" max="2147483647" step="1" required :disabled="busy"></label>
    <button type="submit" :disabled="busy">添加采购记录</button>
  </form>
  <p v-if="!composing && !purchases.length && !busy">暂无采购记录</p>
  <ol v-if="!composing && purchases.length">
    <li v-for="purchase in purchases" :key="purchase.id">
      <strong>采购 #{{ purchase.id }}</strong> · <time :datetime="purchase.purchasedOn">{{ purchase.purchasedOn }}</time>
      <p v-if="purchase.vendor">{{ purchase.vendor }}</p>
      <p v-if="purchase.purchaseUrl"><a :href="purchase.purchaseUrl" rel="noopener noreferrer" target="_blank">查看购买链接</a></p>
      <p>购买 {{ purchase.orderedQuantity }} · 已到货 {{ purchase.receivedQuantity }} · 在途 {{ purchase.orderedQuantity - purchase.receivedQuantity }}</p>
      <button v-if="purchase.receivedQuantity < purchase.orderedQuantity && receiving?.id !== purchase.id"
        :disabled="busy" @click="select(purchase)">登记到货</button>
      <form v-if="receiving?.id === purchase.id" @submit.prevent="receive">
        <label>入库位置<select v-model="location" :disabled="busy">
          <option v-for="loc in locations" :key="loc.name" :value="loc.name">{{ loc.name || '未分配' }} · 现有 {{ loc.quantity }}</option>
        </select></label>
        <label>本次到货数量
          <input v-model.number="receivedQuantity" type="number" min="1"
            :max="purchase.orderedQuantity - purchase.receivedQuantity" step="1" required :disabled="busy">
        </label>
        <div class="actions">
          <button type="submit" :disabled="busy || purchase.receivedQuantity === purchase.orderedQuantity">确认入库</button>
          <button type="button" :disabled="busy" @click="receiving = null">取消</button>
        </div>
      </form>
    </li>
  </ol>
  <button v-if="more && !composing" :disabled="busy" @click="run(() => load(true))">更多采购记录</button>
</template>

<style scoped>
form, li { margin-block: .75rem; }
ol { padding-left: 1.5rem; }
li { overflow-wrap: anywhere; }
li p { margin-block: .35rem; }
.actions { display: flex; flex-wrap: wrap; gap: .5rem; }
</style>
