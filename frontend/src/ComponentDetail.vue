<script setup lang="ts">
import { ref } from 'vue'
import ArchiveHistory from './ArchiveHistory.vue'
import ComponentStock from './ComponentStock.vue'
import ComponentPurchases from './ComponentPurchases.vue'
import TechnicalResources from './TechnicalResources.vue'
import type { InventoryItem } from './inventory'

defineProps<{ item: InventoryItem; resourceRevision: number; direct: boolean }>()
const emit = defineEmits<{ edit: []; link: []; back: []; balance: [quantity: number] }>()
const tabs = { profile: '元件档案', stock: '库存流水', purchases: '采购到货', resources: '技术资料' }
type Tab = keyof typeof tabs
const active = ref<Tab>('profile')
const opened = ref(new Set<Tab>())
const revision = ref(0)

function show(tab: Tab) {
  opened.value.add(tab)
  active.value = tab
}

function received(quantity: number) {
  emit('balance', quantity)
  revision.value++
}
</script>

<template>
  <div class="surface detail">
    <div class="detail-top">
      <div>
        <button v-if="!direct" class="quiet" @click="emit('back')">← 返回元件列表</button>
        <h3>{{ item.name }}</h3>
        <span class="muted">{{ item.model || '未填写型号' }} · #{{ item.id }}</span>
      </div>
      <div class="balance" :class="{ low: item.minimumQuantity !== null && item.quantity < item.minimumQuantity }">
        当前库存 <strong>{{ item.quantity }}</strong>
        <span v-if="item.minimumQuantity !== null">下限 {{ item.minimumQuantity }}</span>
      </div>
    </div>
    <div class="switches" role="group" aria-label="元器件详情">
      <button v-for="(label, tab) in tabs" :key="tab" :aria-pressed="tab === active" @click="show(tab)">{{ label }}</button>
    </div>

    <div v-show="active === 'profile'">
      <div class="actions">
        <button @click="emit('edit')">编辑档案</button>
        <button @click="emit('link')">导入资料与更新</button>
      </div>
      <dl>
        <div v-for="(value, label) in { 厂商: item.manufacturer, 封装: item.packageType, 分类: item.category, 收纳位置: item.storageLocation }" :key="label">
          <dt>{{ label }}</dt><dd>{{ value || '—' }}</dd>
        </div>
        <div v-for="(param, i) in item.parameters" :key="i">
          <dt>{{ param.name }}</dt><dd>{{ param.value }} {{ param.unit }}</dd>
        </div>
      </dl>
      <p v-if="item.specification" class="specification">{{ item.specification }}</p>
      <ArchiveHistory :key="resourceRevision" :id="item.id" />
    </div>
    <div v-if="opened.has('stock')" v-show="active === 'stock'">
      <ComponentStock :component-id="item.id" :revision="revision" :quantity="item.quantity"
        @stock-changed="value => emit('balance', value)" />
    </div>
    <div v-if="opened.has('purchases')" v-show="active === 'purchases'">
      <ComponentPurchases :component-id="item.id" @received="received" />
    </div>
    <div v-if="opened.has('resources')" v-show="active === 'resources'">
      <TechnicalResources :key="resourceRevision" :component-id="item.id" />
    </div>
  </div>
</template>

<style scoped>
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
