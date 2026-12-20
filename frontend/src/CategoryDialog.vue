<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId } from 'vue'
import { categoriesOf, template, workspacePath, write, type Category, type Field, type Workspace } from './inventory'

const props = defineProps<{
  data: Workspace
  selected: string
  category?: Category
  fieldIndex?: number
}>()
const emit = defineEmits<{ close: []; saved: [data: Workspace, name: string, feedback: string] }>()
const cats = categoriesOf(props.data)
const original = props.category
const index = props.fieldIndex ?? -1
const isField = props.fieldIndex !== undefined
const editing = isField ? index >= 0 : !!original
const noun = isField ? '参数' : '分类'
const defaultParent = cats.find(c => c.name === props.selected && c.depth < 7)
const category = ref({
  name: original?.name ?? '',
  parent: original?.parent ?? defaultParent?.name ?? '',
  unit: original?.unit ?? defaultParent?.unit ?? '个',
})
const creating = !isField && !original
const inherited = computed(() => template(cats, category.value.parent))
let nextId = 0
function draft(source?: Field) {
  return { id: nextId++, field: source ? { ...source } : { name: '', unit: '', type: '文本', options: '' } }
}
const rows = ref(isField ? [draft(original?.fields[index])] : [])
const total = computed(() => inherited.value.length + rows.value.length)
async function addRow() {
  if (total.value >= 40) return
  rows.value.push(draft())
  await nextTick()
  dialog.value?.querySelectorAll<HTMLInputElement>('[data-field-name]')[rows.value.length - 1]?.focus()
}
const position = ref(editing && isField ? index : original?.fields.length ?? 0)
const dialog = ref<HTMLDialogElement>()
const continueButton = ref<HTMLButtonElement>()
const headingId = useId()
const busy = ref(false)
const error = ref('')
const confirmation = ref<'discard' | 'remove' | null>(null)
const snapshot = () => JSON.stringify([category.value, rows.value, position.value])
const initial = snapshot()

// Categories are in tree order, so each parent precedes its descendants.
const branch = new Set<string>()
if (original) {
  branch.add(original.name)
  for (const c of cats) if (branch.has(c.parent)) branch.add(c.name)
}
const depths = cats.filter(c => branch.has(c.name)).map(c => c.depth)
const height = depths.length ? Math.max(...depths) - depths[0] : 0
const parents = cats.filter(c => !branch.has(c.name) && c.depth + height < 7)
const blocked = computed(() => !isField && original && (branch.size > 1 ||
  props.data.counts.some(c => c.name === original.name && c.count > 0)))

onMounted(() => dialog.value?.showModal())
onBeforeUnmount(() => dialog.value?.close())

function ask(action: 'remove' | 'discard') {
  confirmation.value = action
  error.value = ''
  void nextTick(() => continueButton.value?.focus())
}
function resume() {
  confirmation.value = null
  void nextTick(() => dialog.value?.querySelector<HTMLInputElement>('input')?.focus())
}
function close() {
  if (busy.value) return
  if (confirmation.value) return resume()
  if (snapshot() !== initial) return ask('discard')
  emit('close')
}

function normalize(field: Field, row: number): Field {
  const value = { ...field, options: '' }
  const prefix = creating ? `第 ${row + 1} 项：` : ''
  if (!value.name) throw new Error(prefix + '请填写参数名称')
  if (field.type === '下拉选择') {
    const choices = field.options.split(/[,，]/).map(s => s.trim()).filter(Boolean)
    if (!choices.length) throw new Error(prefix + '请至少填写一个下拉选项')
    value.options = [...new Set(choices)].join(',')
  }
  return value
}

function build(remove: boolean): Category | null {
  const fields = [...(original?.fields ?? [])]
  if (!isField) {
    if (remove) return null
    if (!category.value.name || !category.value.unit) throw new Error('请填写分类名称和默认单位')
    if (cats.some(c => c.name === category.value.name && c.name !== original?.name))
      throw new Error('已有同名分类，请更换名称')
    if (creating) fields.push(...rows.value.map(({ field }, i) => normalize(field, i)))
  } else {
    if (editing) fields.splice(index, 1)
    if (!remove) fields.splice(position.value, 0, normalize(rows.value[0].field, 0))
  }
  const names = new Set(inherited.value.map(f => f.name))
  for (const f of fields) {
    if (names.has(f.name)) throw new Error('参数「' + f.name + '」与本级或继承的参数重复')
    names.add(f.name)
  }
  if (names.size > 40) throw new Error('含继承参数在内，最多可设置 40 个参数')
  return { ...category.value, fields }
}

async function save(remove = false) {
  if (busy.value || (confirmation.value && !remove)) return
  busy.value = true
  error.value = ''
  try {
    const next = build(remove)
    const response = await write(workspacePath + '/categories', {
      original: original?.name || '', revision: props.data.settings.revision, category: next,
    })
    const result: Workspace = await response.json()
    const verb = remove ? '已删除' : editing ? '已更新' : '已新增'
    const name = isField ? (remove ? original!.fields[index].name : rows.value[0].field.name)
      : (remove ? original!.name : category.value.name)
    emit('saved', result, next?.name || original?.parent || '', verb + noun + '「' + name + '」')
  } catch (failure) {
    confirmation.value = null
    const reason = failure instanceof Error ? failure.message : ''
    if (reason === '409') error.value = '分类已变化或仍有元件使用，请返回元件库刷新后再试'
    else if (reason === '400') error.value = '请检查下级分类是否有同名参数、参数超过 40 项或分类超过 8 层'
    else error.value = /[\u4e00-\u9fff]/.test(reason) ? reason : '保存失败，请检查网络后重试'
  } finally { busy.value = false }
}
</script>

<template>
  <Teleport to="body">
    <dialog ref="dialog" class="modal category-modal" :aria-labelledby="headingId"
      @cancel.prevent="close" @click.self="close">
      <form class="modal-box flex w-[95vw] flex-col overflow-hidden p-0"
        :class="creating ? 'max-w-[660px]' : 'max-w-[470px]'" @submit.prevent="save()">
        <header class="flex items-center justify-between px-5 pt-4">
          <h2 :id="headingId" class="m-0 text-xl font-semibold">{{ editing ? '编辑' : '新增' }}{{ noun }}</h2>
          <button class="btn btn-ghost btn-circle" type="button" aria-label="关闭" :disabled="busy" @click="close">×</button>
        </header>
        <div class="min-h-0 overflow-y-auto overscroll-contain">
          <fieldset class="grid gap-4 px-5 py-4" :disabled="busy || !!confirmation">
            <template v-if="isField && original">
              <div class="rounded-lg bg-slate-50 px-3 py-2 text-sm">
                所属分类 · <strong>{{ original.name }}</strong>
                <div v-if="branch.size > 1" class="text-slate-600">保存后会同步更新 {{ branch.size - 1 }} 个下级分类的模板。</div>
              </div>
            </template>
            <template v-else>
              <label>分类名称 *<input v-model.trim="category.name" class="input w-full" autofocus required maxlength="80" placeholder="例如 液晶屏"></label>
              <div class="grid gap-4" :class="{ 'sm:grid-cols-[2fr_1fr]': creating }">
                <label>上级分类<select v-model="category.parent" class="select w-full">
                  <option value="">无 · 顶级分类</option>
                  <option v-for="c in parents" :key="c.name" :value="c.name">{{ c.parent ? c.parent + ' / ' : '' }}{{ c.name }}</option>
                </select></label>
                <label>默认单位 *<input v-model.trim="category.unit" class="input w-full" required maxlength="16"></label>
              </div>
              <small v-if="blocked">已有子分类或元件，移走后才能删除此分类。</small>
            </template>
            <div v-if="creating" class="grid gap-2">
              <div class="flex items-center justify-between">
                <strong class="text-sm">分类参数（选填）</strong>
                <small :class="{ danger: total > 40 }">{{ total }} / 40</small>
              </div>
              <small v-if="inherited.length">已继承 {{ inherited.map(f => f.name).join('、') }}</small>
            </div>
            <div v-for="({ id, field }, i) in rows" :key="id" class="grid min-w-0 gap-3"
              :class="{ 'rounded-xl bg-slate-50 p-3': creating }">
              <div v-if="creating" class="flex items-center justify-between">
                <strong class="text-sm">参数 {{ i + 1 }}</strong>
                <button type="button" class="btn btn-sm btn-ghost danger" :aria-label="'移除参数 ' + (i + 1)"
                  @click="rows.splice(i, 1)">移除</button>
              </div>
              <div class="grid grid-cols-2 gap-3" :class="{ 'sm:grid-cols-4': creating }">
                <label class="col-span-2">参数名称 *<input v-model.trim="field.name" class="input w-full" data-field-name
                  :autofocus="isField" required maxlength="80" placeholder="例如 工作电压"></label>
                <label>类型<select v-model="field.type" class="select w-full">
                  <option>文本</option><option>数值</option><option>下拉选择</option>
                </select></label>
                <label>单位<input v-model.trim="field.unit" class="input w-full" maxlength="32" placeholder="选填"></label>
              </div>
              <label v-if="field.type === '下拉选择'">下拉选项 *<input v-model="field.options" class="input w-full"
                required maxlength="500" placeholder="例如 I2C，SPI，UART"><small>多个选项用逗号分隔</small></label>
              <label v-if="isField && original && original.fields.length > (editing ? 1 : 0)">本级显示顺序
                <select v-model="position" class="select w-full">
                  <option v-for="n in original.fields.length + (editing ? 0 : 1)" :key="n" :value="n-1">第 {{ n }} 项</option>
                </select>
              </label>
            </div>
            <button v-if="creating" type="button" class="btn btn-ghost bg-slate-50 text-primary w-full" :disabled="total >= 40"
              @click="addRow">＋ 添加参数</button>
          </fieldset>
        </div>
        <footer class="shrink-0 px-5 py-4">
          <p v-if="error" role="alert" class="text-sm">{{ error }}</p>
          <div v-if="confirmation" class="flex flex-wrap items-center justify-end gap-2">
            <span role="status" class="w-full text-sm">{{ confirmation === 'discard' ? '放弃尚未保存的修改？'
              : isField ? '从模板中删除此参数？已录入的元件保留原值。' : '确定删除此分类？' }}</span>
            <button type="button" class="btn btn-ghost danger" :disabled="busy" @click="confirmation === 'discard' ? emit('close') : save(true)">
              {{ confirmation === 'discard' ? '放弃' : '确认删除' }}
            </button>
            <button ref="continueButton" type="button" class="btn btn-primary" :disabled="busy" @click="resume">继续编辑</button>
          </div>
          <div v-else class="flex flex-wrap items-center justify-end gap-2">
            <button v-if="editing" type="button" class="btn btn-ghost danger mr-auto" :disabled="busy || blocked" @click="ask('remove')">删除{{ noun }}</button>
            <button type="button" class="btn btn-ghost" :disabled="busy" @click="close">取消</button>
            <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? '保存中…' : '保存' + noun }}</button>
          </div>
        </footer>
      </form>
    </dialog>
  </Teleport>
</template>

<style scoped>
.category-modal { border:0; color:var(--ink); overflow-wrap:anywhere }
:global(html:has(dialog.category-modal[open])) { overflow:hidden }
.modal-box { max-height:94dvh; border-radius:16px; background:white }
fieldset { min-width:0; border:0; margin:0 }
label { display:grid; gap:6px; min-width:0; font-size:14px; font-weight:500 }
input,select { font-weight:400; font-size:16px }
:is(input,select):focus { outline:3px solid #285cf621; border-color:var(--color-primary); outline-offset:0 }
small { color:var(--muted); font-size:13px }
footer { border-top:1px solid var(--line) }
.btn-primary { color:var(--color-primary-content); font-weight:600 }
.danger { color:#ad3528 }
@media (max-width:400px) { .btn { padding-inline:9px; font-size:14px } }
</style>
