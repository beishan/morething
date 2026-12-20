<script setup lang="ts">
import { computed, ref } from 'vue'
import { csrfHeaders } from './auth'
import { readDetail } from './detail'
import { requestKey, template, write, type Category, type InventoryItem } from './inventory'
import RichNoteEditor from './RichNoteEditor.vue'
import PhotoBatch from './PhotoBatch.vue'

const props = defineProps<{ item?: InventoryItem; cats: Category[]; initial: string }>()
const emit = defineEmits<{ saved: [item: InventoryItem]; cancel: [] }>()
const path = '/api/v1/components'
const initial = props.item
const chosen = props.cats.find(c => c.name === props.initial) || props.cats.find(c => c.name === 'OLED 屏幕') || props.cats[0]
const form = ref<InventoryItem>(initial ? JSON.parse(JSON.stringify(initial)) : {
  id: '', name: '', model: '', manufacturer: '', packageType: '', specification: '', minimumQuantity: null,
  category: chosen?.name || '', unit: chosen?.unit || '个', locations: [{ name: '', quantity: 1 }], parameters: [],
})
const purchase = ref(form.value.purchase || { shop: '', date: null, price: null, shipping: null, url: '' })
const quantity = computed(() => form.value.locations.reduce((n, loc) => n + Number(loc.quantity), 0))
const fields = computed(() => template(props.cats, form.value.category))
const active = ref<{ field: Category['fields'][number]; param: InventoryItem['parameters'][number] }[]>([])
const extra = computed(() => form.value.parameters.filter(p => !active.value.some(a => a.param === p)))
function populate(change = false) {
  if (change && !initial) form.value.unit = props.cats.find(c => c.name === form.value.category)?.unit || '个'
  form.value.parameters = form.value.parameters.filter(p => p.value || !p.name)
  active.value = fields.value.map(field => {
    let param = form.value.parameters.find(p => p.name === field.name && p.unit === field.unit
      && (field.type !== '数值' || /^-?[0-9]+([.][0-9]+)?$/.test(p.value)))
    if (!param) {
      param = { name: field.name, unit: field.unit, value: field.name === '封装' ? form.value.packageType : '' }
      form.value.parameters.push(param)
    }
    return { field, param }
  })
}
populate()
const note = ref<InstanceType<typeof RichNoteEditor>>()
const title = ref('')
const files = ref<File[]>([])
const photos = ref<InstanceType<typeof PhotoBatch>>()
const error = ref('')
const busy = ref(false)
const key = requestKey()
const stored = ref('')
const resource = ref('')
async function attach(id: string) {
  if (!resource.value && (files.value.length || note.value?.hasContent() || title.value.trim())) {
    const result = await note.value!.save({
      title: title.value.trim() || form.value.name.slice(0, 145) + ' · 资料', kind: 'NOTE',
      model: form.value.model, sourceUrl: '',
    }, id)
    resource.value = result.id
  }
  while (files.value.length) {
    const body = new FormData()
    body.append('file', files.value[0])
    const response = await fetch('/api/v1/resources/' + resource.value + '/files', { method: 'POST', headers: await csrfHeaders(), body })
    if (!response.ok) throw new Error()
    files.value.shift()
  }
  await photos.value?.upload(id)
}
async function save() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!stored.value) {
      const f = form.value
      const locations = f.locations.map(p => ({ name: p.name.trim(), quantity: Number(p.quantity) }))
      if (new Set(locations.map(p => p.name)).size !== locations.length || quantity.value > 2147483647) {
        error.value = '位置不能重复，总量不能超出整数上限'
        return
      }
      const parameters = f.parameters.filter(p => String(p.value).trim()).map(p => ({ ...p, value: String(p.value) }))
      if (parameters.length > 40) { error.value = '最多保存 40 个参数'; return }
      if (f.model.trim() && f.model.trim() !== initial?.model.trim()) {
        const check = await fetch('/api/v1/datasheets/matches?model=' + encodeURIComponent(f.model.trim()))
        if (!check.ok) throw new Error()
        const other = (await check.json()).items.find((m: InventoryItem) => m.id !== initial?.id)
        if (other && !confirm('已有同型号档案 #' + other.id + ' ' + other.name + '，继续单独保存？')) return
      }
      const packageType = fields.value.some(field => field.name === '封装')
        ? parameters.find(p => p.name === '封装')?.value || '' : f.packageType
      const data = {
        ...f, parameters, packageType, locations, expectedLocations: initial?.locations, storageLocation: locations[0].name,
        requestKey: key, minimumQuantity: String(f.minimumQuantity ?? '') === '' ? null : f.minimumQuantity,
        purchase: { ...purchase.value, date: purchase.value.date || null },
      }
      const result = await write(initial ? path + '/' + initial.id : path, data, initial ? 'PUT' : 'POST')
      stored.value = (await result.json()).id
    }
    await attach(stored.value)
    emit('saved', await readDetail<InventoryItem>('stock', stored.value))
  } catch (e) {
    error.value = stored.value ? '档案已保存，' + (e instanceof Error && /[\u4e00-\u9fff]/.test(e.message)
      ? e.message : '资料上传或刷新未完成。请检查文件格式、移除失败文件或重试。')
      : e instanceof Error && e.message === '409' ? '库存已变化或已有流水不能更换单位，请返回后刷新重试'
      : '保存失败，请检查输入与网络后重试'
  } finally { busy.value = false }
}
</script>

<template>
  <form class="editor" @submit.prevent="save">
    <fieldset class="surface" :disabled="busy || !!stored">
      <h3>基本信息</h3>
      <div class="inv-fields">
        <label>元件名称 *<input v-model.trim="form.name" required maxlength="160" placeholder="例如 0.96 寸 OLED 显示屏"></label>
        <label>元件种类 *<select v-model="form.category" :required="!initial" @change="populate(true)">
          <option value="" disabled>选择分类</option>
          <option v-for="c in cats" :key="c.name" :value="c.name">{{ c.parent ? c.parent + ' / ' : '' }}{{ c.name }}</option>
        </select></label>
        <label>型号<input v-model.trim="form.model" maxlength="160" placeholder="选填"></label>
        <label>计量单位<input v-model.trim="form.unit" :readonly="!!initial?.quantity" maxlength="16" required></label>
        <label>库存预警<input v-model.number="form.minimumQuantity" type="number" min="0" max="2147483647" placeholder="低于此值时提醒"></label>
        <label>品牌 / 厂商<input v-model="form.manufacturer" maxlength="160"></label>
        <label v-if="!fields.some(field => field.name === '封装')">封装规格<input v-model="form.packageType" maxlength="80"></label>
      </div>
      <label>描述<textarea v-model="form.specification" maxlength="4000" rows="2" placeholder="用途、兼容性、使用注意事项…" /></label>
      <div class="inv-bar">
        <h3>收纳位置 · 共 {{ quantity }} {{ form.unit }}</h3>
        <button type="button" class="quiet" :disabled="form.locations.length >= 32" @click="form.locations.push({ name: '', quantity: 0 })">＋ 添加位置</button>
      </div>
      <div v-for="(loc, i) in form.locations" :key="i" class="inv-fields">
        <label>位置<input v-model.trim="loc.name" maxlength="160" placeholder="未分配"></label>
        <label>数量 *<input v-model.number="loc.quantity" type="number" min="0" max="2147483647" required></label>
        <button v-if="form.locations.length > 1" type="button" class="quiet" @click="form.locations.splice(i, 1)">移除位置</button>
      </div>
      <small v-if="initial" class="muted">调整位置或数量会生成盘点流水。移除位置会同时扣除该处数量。</small>
    </fieldset>
    <fieldset class="surface" :disabled="busy || !!stored">
      <div class="inv-bar">
        <h3>技术参数　<span class="pill">{{ form.category || '未分类' }}</span></h3>
        <button class="quiet" type="button" @click="form.parameters.push({ name: '', value: '', unit: '' })">＋ 自定义参数</button>
      </div>
      <div class="inv-fields">
        <template v-for="{field, param} in active" :key="field.name">
          <label v-if="param">{{ field.name }} {{ field.unit }}
            <select v-if="field.type === '下拉选择'" v-model="param.value">
              <option value="">选填</option>
              <option v-for="v in new Set([...field.options.split(/[,，]/).map(o => o.trim()), param.value].filter(Boolean))" :key="v">{{ v }}</option>
            </select>
            <input v-else v-model="param.value" maxlength="240" :inputmode="field.type === '数值' ? 'decimal' : 'text'"
              :pattern="field.type === '数值' ? '-?[0-9]+([.][0-9]+)?' : undefined"
              :placeholder="field.name === '外形尺寸' ? '长 × 宽 × 高' : field.type === '数值' ? '输入数值' : '选填'">
          </label>
        </template>
      </div>
      <div v-for="(p, i) in extra" :key="i" class="inv-fields">
        <label>参数名<input v-model="p.name" maxlength="80" required></label>
        <label>数值或描述<input v-model="p.value" maxlength="240" required></label>
        <label>单位<input v-model="p.unit" maxlength="32"></label>
        <button type="button" class="quiet" @click="form.parameters.splice(form.parameters.indexOf(p), 1)">移除参数</button>
      </div>
    </fieldset>
    <details class="surface" :open="!!purchase.shop || !!purchase.price">
      <summary>购买信息</summary>
      <fieldset class="inv-fields" :disabled="busy || !!stored">
        <label>购买渠道<input v-model="purchase.shop" maxlength="160"></label>
        <label>单价（元）<input v-model.number="purchase.price" type="number" min="0" step="any"></label>
        <label>购买日期<input v-model="purchase.date" type="date"></label>
        <label>商品链接<input v-model="purchase.url" type="url" pattern="https?://.+" placeholder="https://" maxlength="2048"></label>
        <label>运费（元）<input v-model.number="purchase.shipping" type="number" min="0" step="any"></label>
      </fieldset>
    </details>
    <div class="surface materials">
      <h3>资料与笔记</h3>
      <PhotoBatch ref="photos" :disabled="busy" />
      <label>笔记标题<input v-model="title" maxlength="160" :disabled="busy || !!resource" placeholder="例如 ESP32 接线记录"></label>
      <RichNoteEditor ref="note" label="笔记正文" :disabled="busy || !!resource" />
      <label>添加文档、代码或模型<input type="file" multiple :disabled="busy"
        accept=".txt,.md,.json,.pdf,.zip,.docx,.ino,.py,.cpp,.h,.c,.step,.stp,.stl,.obj,.3mf,.fcstd,.scad"
        @change="e => { const el = e.target as HTMLInputElement; files.push(...Array.from(el.files || [])); el.value = '' }"></label>
      <small class="muted">单文件最多 10 MB，UTF-8 文本或代码最多 200 KB。</small>
      <div v-for="(file,i) in files" :key="i" class="inv-bar">{{ file.name }}
        <button type="button" class="quiet" :disabled="busy" @click="files.splice(i,1)">移除</button>
      </div>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="inv-bar">
      <button class="quiet" type="button" :disabled="busy" @click="emit('cancel')">{{ stored ? '返回' : '取消' }}</button>
      <button :disabled="busy">{{ busy ? '正在保存…' : stored ? '重试' : '保存元件' }}</button>
    </div>
  </form>
</template>

<style scoped>
.editor { padding:0; border:none; background:transparent; box-shadow:none }
.editor .surface { margin:0 }
.editor fieldset, .materials { display:grid; gap:15px; min-width:0 }
.editor details fieldset { border:0; padding:14px 0 0 }
</style>
