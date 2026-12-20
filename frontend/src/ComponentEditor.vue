<script setup lang="ts">
import { computed, ref, nextTick, onMounted, onBeforeUnmount, useId } from 'vue'
import { csrfHeaders } from './auth'
import { readDetail } from './detail'
import CategoryDialog from './CategoryDialog.vue'
import { categoriesOf, type Workspace, requestKey, template, write, type Category, type InventoryItem } from './inventory'
import RichNoteEditor from './RichNoteEditor.vue'
import PhotoBatch from './PhotoBatch.vue'

const props = defineProps<{ item?: InventoryItem; data: Workspace; initial: string }>()
const emit = defineEmits<{ changed: [data: Workspace]; saved: [item: InventoryItem]; cancel: [partialId?: string] }>()
const path = '/api/v1/components'
const initial = props.item
const cats = computed(() => categoriesOf(props.data))
const selected = computed(() => cats.value.find(c => c.name === form.value.category))
const adding = ref<'category' | 'field'>()
const unitEdited = ref(false)
const chosen = cats.value.find(c => c.name === props.initial) || cats.value.find(c => c.name === 'OLED 屏幕') || cats.value[0]
const form = ref<InventoryItem>(initial ? JSON.parse(JSON.stringify(initial)) : {
  id: '', name: '', model: '', manufacturer: '', packageType: '', specification: '', minimumQuantity: null,
  category: chosen?.name || '', unit: chosen?.unit || '个', locations: [{ name: '', quantity: 1 }], parameters: [],
})
const purchase = ref(form.value.purchase || { shop: '', date: null, price: null, shipping: null, url: '' })
const quantity = computed(() => form.value.locations.reduce((n, loc) => n + Number(loc.quantity), 0))
const fields = computed(() => template(cats.value, form.value.category))
const active = ref<{ field: Category['fields'][number]; param: InventoryItem['parameters'][number] }[]>([])
const extra = computed(() => form.value.parameters.filter(p => !active.value.some(a => a.param === p)))
function populate(change = false) {
  if (change && !initial && !unitEdited.value) form.value.unit = selected.value?.unit || '个'
  // Only discard unused template placeholders. Custom rows may still be half-filled.
  const previous = new Set(active.value.map(a => a.param))
  form.value.parameters = form.value.parameters.filter(p => p.value || !previous.has(p))
  active.value = fields.value.map(field => {
    let param = form.value.parameters.find(p => p.name === field.name && p.unit === field.unit
      && (previous.has(p) || field.type !== '数值' || /^-?[0-9]+([.][0-9]+)?$/.test(p.value)))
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
const dialog = ref<HTMLDialogElement>()
const scroller = ref<HTMLDivElement>()
const tabs = ['基本信息', '技术参数', '资料与笔记', '购买信息']
const tab = ref(0)
const dirty = ref(false)
const confirming = ref(false)
const continueButton = ref<HTMLButtonElement>()
const more = ref(false)
const headingId = useId()
const nameInput = ref<HTMLInputElement>()
onMounted(() => {
  dialog.value?.showModal()
  nameInput.value?.focus()
})
onBeforeUnmount(() => dialog.value?.close())

function switchTab(index: number, keyboard = false) {
  if (scroller.value && index !== tab.value) scroller.value.scrollTop = 0
  tab.value = index
  confirming.value = false
  if (keyboard) dialog.value?.querySelectorAll<HTMLButtonElement>('[role=tab]')[index].focus()
}
async function templateSaved(data: Workspace, name: string) {
  const addingField = adding.value === 'field'
  const existing = new Set(fields.value.map(f => f.name))
  adding.value = undefined
  emit('changed', data)
  await nextTick()
  form.value.category = name
  populate(!addingField)
  markDirty()
  if (addingField) {
    switchTab(1)
    await nextTick()
    const index = fields.value.findIndex(f => !existing.has(f.name))
    scroller.value?.querySelectorAll<HTMLElement>('[data-template-field] :is(input,select)')[index]?.focus()
  }
}
function navigate(event: KeyboardEvent) {
  const dest: Record<string, number> = {
    ArrowRight: (tab.value + 1) % tabs.length, ArrowLeft: (tab.value + tabs.length - 1) % tabs.length,
    Home: 0, End: tabs.length - 1,
  }
  if (event.key in dest) {
    event.preventDefault()
    switchTab(dest[event.key], true)
  }
}
function cancel(force = false) {
  if (busy.value) return
  if (!force && dirty.value) {
    if (confirming.value) { switchTab(tab.value, true); return }
    confirming.value = true
    void nextTick(() => continueButton.value?.focus())
    return
  }
  dialog.value?.close()
  emit('cancel', stored.value || undefined)
}
function markDirty() {
  dirty.value = true
  confirming.value = false
  error.value = ''
}
async function submit(event: SubmitEvent) {
  if (busy.value || confirming.value) return
  const el = event.currentTarget as HTMLFormElement
  const invalid = el.querySelector<HTMLInputElement>('input:invalid, select:invalid, textarea:invalid')
  if (invalid) {
    switchTab(Number(invalid.closest<HTMLElement>('[role=tabpanel]')?.dataset.index || 0))
    if (invalid.closest('details')) more.value = true
    await nextTick()
    invalid.focus()
    invalid.reportValidity()
    return
  }
  await save()
}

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
        switchTab(0)
        error.value = '位置不能重复，总量不能超出整数上限'
        return
      }
      const parameters = f.parameters.filter(p => String(p.value).trim()).map(p => ({ ...p, value: String(p.value) }))
      if (parameters.length > 40) { switchTab(1); error.value = '最多保存 40 个参数'; return }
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
    const item = await readDetail<InventoryItem>('stock', stored.value)
    dialog.value?.close()
    emit('saved', item)
  } catch (e) {
    if (stored.value) switchTab(2)
    error.value = stored.value ? '档案已保存，' + (e instanceof Error && /[\u4e00-\u9fff]/.test(e.message)
      ? e.message : '资料上传或刷新未完成。请检查文件格式、移除失败文件或重试。')
      : e instanceof Error && e.message === '409' ? '库存已变化或已有流水不能更换单位，请返回后刷新重试'
      : '保存失败，请检查输入与网络后重试'
  } finally { busy.value = false }
}
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" class="modal component-modal" :aria-labelledby="headingId"
      @cancel.prevent="cancel()" @click.self="cancel()">
      <form class="modal-box flex w-[min(740px,96vw)] max-w-none flex-col overflow-hidden p-0"
        novalidate @submit.prevent="submit">
        <header class="flex items-center justify-between px-4 pt-4 sm:px-6 sm:pt-5">
          <h2 :id="headingId" class="m-0 text-xl font-semibold">{{ initial ? '编辑元器件' : '新增元器件' }}</h2>
          <button type="button" class="btn btn-ghost btn-circle text-xl" aria-label="关闭" :disabled="busy" @click="cancel()">×</button>
        </header>
        <div role="tablist" aria-label="元件信息" class="tabs tabs-border mt-2 flex-nowrap px-2 sm:px-5" @keydown="navigate">
          <button v-for="(label,index) in tabs" :key="label" type="button" role="tab"
            :id="headingId + '-tab-' + index" :aria-controls="headingId + '-panel-' + index"
            :aria-selected="tab === index" :tabindex="tab === index ? 0 : -1" :disabled="busy"
            class="tab flex-1 whitespace-nowrap px-1 text-xs sm:flex-none sm:px-4 sm:text-sm"
            :class="{ 'tab-active font-semibold text-primary': tab === index }" @click="switchTab(index)">{{ label }}</button>
        </div>
        <div ref="scroller" class="min-h-0 flex-1 overflow-y-auto overscroll-contain px-4 py-5 sm:px-6"
          @input="markDirty">
          <fieldset v-show="tab === 0" role="tabpanel" data-index="0" :id="headingId + '-panel-0'"
            :aria-labelledby="headingId + '-tab-0'" :disabled="busy || !!stored">
            <div class="grid gap-4 sm:grid-cols-2">
              <label class="self-start">元件名称 *<input class="input w-full" ref="nameInput" v-model.trim="form.name" autofocus required pattern=".*\S.*"
                maxlength="160" placeholder="例如 0.96 寸 OLED 显示屏"></label>
              <div class="min-w-0">
                <label>元件种类 *<select class="select w-full" v-model="form.category" :required="!initial" @change="populate(true)">
                  <option value="" disabled>选择分类</option>
                  <option v-for="c in cats" :key="c.name" :value="c.name">{{ c.parent ? c.parent + ' / ' : '' }}{{ c.name }}</option>
                </select></label>
                <div class="mt-1 flex flex-wrap gap-2">
                  <button type="button" class="btn btn-sm btn-ghost px-2 text-primary" @click="adding = 'category'">＋ 新增分类</button>
                  <button type="button" class="btn btn-sm btn-ghost px-2 text-primary" :disabled="!selected" @click="adding = 'field'">＋ 新增参数</button>
                </div>
              </div>
            </div>
            <div class="grid gap-3 rounded-xl bg-slate-50 p-3 sm:p-4">
              <div v-for="(loc, i) in form.locations" :key="i" class="grid grid-cols-3 items-end gap-2 sm:grid-cols-6 sm:gap-3">
                <label class="col-span-2">数量 *<input class="input w-full" v-model.number="loc.quantity" type="number" min="0" max="2147483647" required></label>
                <label v-if="!i">单位<input class="input w-full" v-model.trim="form.unit" @input="unitEdited = true" :readonly="!!initial?.quantity" maxlength="16" required pattern=".*\S.*"></label>
                <button v-else type="button" class="btn btn-ghost text-sm" @click="form.locations.splice(i, 1); markDirty()">移除</button>
                <label class="col-span-3">收纳位置<input class="input w-full" v-model.trim="loc.name" maxlength="160" placeholder="例如 A 柜 · 3 号盒（选填）"></label>
              </div>
              <div class="flex flex-wrap items-center justify-between gap-2">
                <button type="button" class="btn btn-ghost btn-sm text-primary" :disabled="form.locations.length >= 32"
                  @click="form.locations.push({ name: '', quantity: 0 }); markDirty()">＋ 添加位置</button>
                <span v-if="form.locations.length > 1" class="text-sm font-medium">合计 {{ quantity }} {{ form.unit }}</span>
              </div>
              <small v-if="initial" class="text-slate-600">调整位置或数量会生成盘点流水。移除位置会同时扣除该处数量。</small>
            </div>
            <label>型号<input class="input w-full" v-model.trim="form.model" maxlength="160" placeholder="选填"></label>
            <label>描述<textarea class="textarea w-full" v-model="form.specification" maxlength="4000" rows="2" placeholder="用途、兼容性、使用注意事项（选填）" /></label>
            <details :open="more" @toggle="more = ($event.target as HTMLDetailsElement).open">
              <summary class="cursor-pointer text-sm font-medium text-primary">更多信息 · 品牌、库存预警等</summary>
              <div class="mt-3 grid gap-3 sm:grid-cols-3">
                <label>品牌 / 厂商<input class="input w-full" v-model="form.manufacturer" maxlength="160"></label>
                <label v-if="!fields.some(field => field.name === '封装')">封装规格<input class="input w-full" v-model="form.packageType" maxlength="80"></label>
                <label>库存预警<input class="input w-full" v-model.number="form.minimumQuantity" type="number" min="0" max="2147483647" placeholder="低于此值时提醒"></label>
              </div>
            </details>
          </fieldset>
          <fieldset v-show="tab === 1" role="tabpanel" data-index="1" :id="headingId + '-panel-1'"
            :aria-labelledby="headingId + '-tab-1'" :disabled="busy || !!stored">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <h3 class="m-0 text-base font-semibold">{{ form.category || '未分类' }} · 技术参数</h3>
              <button type="button" class="btn btn-sm btn-ghost text-primary" :disabled="!selected" @click="adding = 'field'">＋ 新增参数</button>
            </div>
            <div class="grid gap-4 sm:grid-cols-2" v-if="active.length">
              <template v-for="{field, param} in active" :key="field.name">
                <label data-template-field>{{ field.name }} {{ field.unit }}
                  <select class="select w-full" v-if="field.type === '下拉选择'" v-model="param.value">
                    <option value="">选填</option>
                    <option v-for="v in new Set([...field.options.split(/[,，]/).map(o => o.trim()), param.value].filter(Boolean))" :key="v">{{ v }}</option>
                  </select>
                  <input class="input w-full" v-else v-model="param.value" maxlength="240" :inputmode="field.type === '数值' ? 'decimal' : 'text'"
                    :pattern="field.type === '数值' ? '-?[0-9]+([.][0-9]+)?' : undefined"
                    :placeholder="field.name === '外形尺寸' ? '长 × 宽 × 高' : field.type === '数值' ? '输入数值' : '选填'">
                </label>
              </template>
            </div>
            <div>
              <button class="btn btn-sm btn-ghost text-primary" type="button" @click="form.parameters.push({ name: '', value: '', unit: '' }); markDirty()">＋ 自定义参数（仅此元件）</button>
            </div>
            <div v-for="(p, i) in extra" :key="i" class="grid gap-4 sm:grid-cols-2">
              <label>参数名<input class="input w-full" v-model="p.name" maxlength="80" required></label>
              <label>数值或描述<input class="input w-full" v-model="p.value" maxlength="240" required></label>
              <label>单位<input class="input w-full" v-model="p.unit" maxlength="32"></label>
              <button type="button" class="btn btn-ghost text-primary" @click="form.parameters.splice(form.parameters.indexOf(p), 1); markDirty()">移除参数</button>
            </div>
            <p v-if="!active.length && !extra.length" class="text-sm text-slate-500">该分类暂未设置参数，可添加自定义参数。</p>
          </fieldset>
          <div v-show="tab === 2" role="tabpanel" data-index="2" :id="headingId + '-panel-2'"
            :aria-labelledby="headingId + '-tab-2'" class="grid min-w-0 gap-4">
            <PhotoBatch choose-cover :editing="initial" @change="markDirty" ref="photos" :disabled="busy" />
            <label>笔记标题<input class="input w-full" v-model="title" maxlength="160" :disabled="busy || !!resource" placeholder="例如 ESP32 接线记录"></label>
            <RichNoteEditor @modified="markDirty" ref="note" label="笔记正文" :disabled="busy || !!resource" />
            <label>添加文档、代码或模型<input class="file-input w-full" type="file" multiple :disabled="busy"
              accept=".txt,.md,.json,.pdf,.zip,.docx,.ino,.py,.cpp,.h,.c,.step,.stp,.stl,.obj,.3mf,.fcstd,.scad"
              @change="e => { const el = e.target as HTMLInputElement; files.push(...Array.from(el.files || [])); el.value = '' }"></label>
            <small class="text-slate-600">单文件最多 10 MB，UTF-8 文本或代码最多 200 KB。</small>
            <div v-for="(file,i) in files" :key="i" class="flex items-center justify-between gap-2">{{ file.name }}
              <button type="button" class="btn btn-ghost text-primary" :disabled="busy" @click="files.splice(i,1); markDirty()">移除</button>
            </div>
          </div>
          <fieldset v-show="tab === 3" role="tabpanel" data-index="3" :id="headingId + '-panel-3'"
            :aria-labelledby="headingId + '-tab-3'" :disabled="busy || !!stored">
            <div class="grid gap-4 sm:grid-cols-2">
              <label>购买渠道<input class="input w-full" v-model="purchase.shop" maxlength="160"></label>
              <label>单价（元）<input class="input w-full" v-model.number="purchase.price" type="number" min="0" step="any"></label>
              <label>购买日期<input class="input w-full" v-model="purchase.date" type="date"></label>
              <label>商品链接<input class="input w-full" v-model="purchase.url" type="url" pattern="https?://.+" placeholder="https://" maxlength="2048"></label>
              <label>运费（元）<input class="input w-full" v-model.number="purchase.shipping" type="number" min="0" step="any"></label>
            </div>
            <small class="text-slate-600">此处仅记录购买信息，不会重复入库。</small>
          </fieldset>
        </div>
        <footer class="shrink-0 border-t border-slate-200 bg-white px-4 py-3 sm:px-6">
          <p v-if="error" role="alert" class="text-sm">{{ error }}</p>
          <div v-if="confirming" class="flex flex-wrap items-center justify-end gap-2">
            <span role="status" class="mr-auto text-sm">{{ stored ? '档案已保存，放弃尚未上传的资料？' : '放弃尚未保存的修改？' }}</span>
            <button type="button" class="btn btn-ghost" @click="cancel(true)">放弃</button>
            <button ref="continueButton" type="button" class="btn btn-primary" @click="switchTab(tab, true)">继续编辑</button>
          </div>
          <div v-else class="flex items-center justify-end gap-3">
            <button type="button" class="btn btn-ghost" :disabled="busy" @click="cancel()">取消</button>
            <button type="submit" class="btn btn-primary min-w-28" :disabled="busy">{{ busy ? '正在保存…' : stored ? '重试' : '保存元件' }}</button>
          </div>
        </footer>
      </form>
    </dialog>
  </Teleport>
  <CategoryDialog v-if="adding" :data="data" selected=""
    :category="adding === 'field' ? selected : undefined" :field-index="adding === 'field' ? -1 : undefined"
    @close="adding = undefined" @saved="templateSaved" />
</template>

<style scoped>
.component-modal { border:0; color:var(--ink) }
.modal-box { max-height:92dvh; border-radius:18px; background:white; box-shadow:0 20px 60px #10254835 }
.tabs { border-bottom:1px solid var(--line) }
.tab { min-height:44px; font-size:14px }
.tab-active, .btn.text-primary { color:var(--color-primary) }
.btn-primary { color:var(--color-primary-content); font-weight:600 }
:is(.input,.select,.textarea):focus { outline:3px solid #285cf621; border-color:var(--color-primary); outline-offset:0 }
:global(html:has(dialog.component-modal[open])) { overflow:hidden }
fieldset { display:grid; gap:16px; min-width:0; border:0; margin:0; padding:0 }
label { display:grid; min-width:0; gap:6px; font-size:14px; font-weight:500 }
label :is(input,select,textarea) { font-weight:400 }
footer { border-top-style:solid }
[role=tabpanel] { overflow-wrap:anywhere }
.component-modal :deep(.rich button:not(.btn)) { border:none }
.component-modal :deep(.rich input), .component-modal :deep(.rich textarea) { width:100%; min-width:0 }
.component-modal :deep(.batch .quiet) { color:var(--color-primary); padding:6px }
@media (max-width:639px) {
  .modal-box { max-height:96dvh }
  .tab { font-size:13px; min-width:0; padding-inline:1px }
  label :is(input,textarea,select) { font-size:16px }
}
</style>
