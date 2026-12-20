<script setup lang="ts">
import { ref } from 'vue'
import { readDetail } from './detail'
import ArchiveHistory from './ArchiveHistory.vue'
import ComponentStock from './ComponentStock.vue'
import ComponentPurchases from './ComponentPurchases.vue'
import TechnicalResources from './TechnicalResources.vue'
import type { InventoryItem } from './inventory'

const props = defineProps<{ item: InventoryItem; direct: boolean; stockFirst: boolean }>()
const emit = defineEmits<{ edit: []; link: []; back: []; updated: [item: InventoryItem]; stock: [active: boolean] }>()
const tabs = { profile: '技术参数', resources: '资料与笔记', purchases: '购买信息', stock: '库存流水' }
type Tab = keyof typeof tabs
const active = ref<Tab>('profile')
const opened = ref(new Set<Tab>())
const revision = ref(0)

function show(tab: Tab) {
  opened.value.add(tab)
  active.value = tab
  emit('stock', tab === 'stock')
}

if (props.stockFirst) show('stock')

let sequence = 0
const error = ref('')
async function refresh() {
  error.value = ''
  const request = ++sequence
  try {
    const item = await readDetail<InventoryItem>('stock', props.item.id)
    if (request === sequence) emit('updated', item)
  }
  catch { error.value = '读取最新元件信息失败，请刷新重试' }
}
function received() {
  void refresh()
  revision.value++
}
</script>

<template>
  <div class="surface detail">
    <p v-if="error" role="alert">{{ error }} <button @click="refresh">刷新</button></p>
    <div class="detail-top">
      <img v-if="item.cover" :src="item.cover" :alt="item.name" class="cover">
      <div>
        <button v-if="!direct" class="quiet" @click="emit('back')">← 返回元件列表</button>
        <h3>{{ item.name }}</h3>
        <span class="pill">{{ item.category || '未分类' }}</span> <span class="muted">{{ item.model || '未填写型号' }} · #{{ item.id }}</span>
      </div>
      <div class="balance" :class="{ low: item.minimumQuantity !== null && item.quantity < item.minimumQuantity }">
        当前库存 <strong>{{ item.quantity }} {{ item.unit }}</strong>
        <span v-if="item.minimumQuantity !== null">下限 {{ item.minimumQuantity }}</span>
      </div>
    </div>
    <div class="inv-bar">
      <div class="actions"><span v-for="p in item.locations" :key="p.name" class="pill">{{ p.name || '未分配' }} · {{ p.quantity }}</span></div>
      <div class="actions"><button class="quiet" @click="emit('edit')">编辑元件</button><button @click="show('stock')">调整库存</button></div>
    </div>
    <p v-if="item.specification" class="specification">{{ item.specification }}</p>
    <div class="switches" role="group" aria-label="元器件详情">
      <button v-for="(label, tab) in tabs" :key="tab" :aria-pressed="tab === active" @click="show(tab)">{{ label }}</button>
    </div>

    <div v-show="active === 'profile'">
      <div class="actions">
        <button @click="emit('link')">导入资料与更新</button>
      </div>
      <dl>
        <div v-for="(value, label) in { 厂商: item.manufacturer, 封装: item.packageType || item.parameters.find(p => p.name === '封装')?.value, 分类: item.category, 默认位置: item.storageLocation }" :key="label">
          <dt>{{ label }}</dt><dd>{{ value || '—' }}</dd>
        </div>
        <div v-for="(param, i) in item.parameters.filter(p => p.name !== '封装' || (item.packageType && item.packageType !== p.value))" :key="i">
          <dt>{{ param.name }}</dt><dd>{{ param.value }} {{ param.unit }}</dd>
        </div>
      </dl>
      <ArchiveHistory :id="item.id" />
    </div>
    <div v-if="opened.has('stock')" v-show="active === 'stock'">
      <ComponentStock :component-id="item.id" :revision="revision" :quantity="item.quantity"
        :locations="item.locations" @stock-changed="refresh" />
    </div>
    <div v-if="opened.has('purchases')" v-show="active === 'purchases'">
      <dl v-if="item.purchase">
        <div v-for="(value, label) in { 购买渠道: item.purchase.shop, 单价: item.purchase.price, 运费: item.purchase.shipping, 购买日期: item.purchase.date }" :key="label">
          <dt>{{ label }}</dt><dd>{{ value ?? '—' }}</dd>
        </div>
        <div v-if="item.purchase.url"><dt>商品链接</dt><dd><a :href="item.purchase.url" target="_blank" rel="noopener noreferrer">打开商品页面</a></dd></div>
      </dl>
      <h3>采购与到货</h3>
      <ComponentPurchases :locations="item.locations" :component-id="item.id" @received="received" />
    </div>
    <div v-if="opened.has('resources')" v-show="active === 'resources'">
      <TechnicalResources @changed="refresh" :component-id="item.id" />
    </div>
  </div>
</template>

<style scoped>
.cover { width:min(220px,100%); height:154px; object-fit:contain; background:#f5f8fc; border-radius:12px }
.inv-bar { margin-bottom:18px }
.detail .pill { white-space:normal; overflow-wrap:anywhere; max-width:100% }
.detail-top > div,dl > div { min-width:0 }
.detail-top, .actions, .balance { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
.detail-top { justify-content: space-between; margin-bottom: 20px; }
.detail-top h3 { font-size: 23px; margin: 10px 0 0; }
.balance { background: #e7f8f4; color: #057164; border-radius: 14px; padding: 10px 18px; font-size: 14px; }
.balance strong { font-size: 24px; }
.balance.low { color: #aa381d; background: #fff1e8; }
dl { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(190px,100%), 1fr)); gap: 16px; margin: 24px 0; }
dt { font-size: 13px; color: var(--muted); }
dd { margin: 3px 0 0; font-weight: 600; }
.specification { white-space: pre-wrap; }
.detail :deep(ol) { list-style: none; padding: 0; }
.detail :deep(ol li) { border-top: 1px solid var(--line); padding: 14px 0; }
.detail :deep(ol time) { font-size: 13px; }
.detail :deep(form) { margin: 14px 0; }
</style>
