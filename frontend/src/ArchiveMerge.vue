<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Sheet } from './datasheet'
import { limits } from './vision'
import { compare, modelKey, validateSelection, type Match, type Baseline, type Decision, type Rules } from './merge'

const props = defineProps<{ sheet: Sheet; targetId?: string; disabled: boolean }>()
const emit = defineEmits<{ decision: [value: Decision | null]; notice: [value: string]; rules: [value: Rules] }>()
const matches = ref<Match[]>([])
const selected = ref('')
const before = ref<string | null>(null)
const base = ref<Baseline>()
const mode = ref('')
const loading = ref(false)
const failed = ref(false)
const retry = ref(0)
const picks = ref<number[]>([])
const filter = ref('差异')
const model = computed(() => props.sheet.model.trim())

async function get(path: string, signal: AbortSignal) {
  const response = await fetch('/api/v1/datasheets/' + path, { signal, cache: 'no-store' })
  if (!response.ok) throw new Error()
  return response.json()
}

watch([model, retry], ([value], _, cleanup) => {
  const controller = new AbortController()
  const { signal } = controller
  selected.value = ''
  matches.value = []
  before.value = null
  failed.value = false
  mode.value = ''
  loading.value = !!value || !!props.targetId
  if (!loading.value) {
    mode.value = 'create'
    return
  }
  const timer = setTimeout(async () => {
    try {
      if (props.targetId) selected.value = props.targetId
      else {
        const page = await get('matches?model=' + encodeURIComponent(value), signal)
        if (signal.aborted) return
        matches.value = page.items
        before.value = page.nextBefore
        if (!page.items.length) mode.value = 'create'
        else selected.value = page.items.find((m: Match) =>
          modelKey(m.packageType) === modelKey(props.sheet.packageType))?.id ?? page.items[0].id
      }
    } catch {
      if (!signal.aborted) failed.value = true
    } finally {
      if (!signal.aborted) loading.value = false
    }
  }, 250)
  cleanup(() => { clearTimeout(timer); controller.abort() })
}, { immediate: true })

async function more() {
  const value = model.value
  const cursor = before.value
  loading.value = true
  try {
    const page = await get('matches?model=' + encodeURIComponent(value) + '&before=' + cursor, new AbortController().signal)
    if (model.value !== value || cursor !== before.value) return
    matches.value.push(...page.items)
    before.value = page.nextBefore
  } catch {
    if (value === model.value) failed.value = true
  } finally {
    if (value === model.value) loading.value = false
  }
}

watch(selected, async (id, _, cleanup) => {
  base.value = undefined
  if (!id) return
  mode.value = ''
  const controller = new AbortController()
  cleanup(() => controller.abort())
  try {
    const result = await get(id + '/baseline', controller.signal)
    if (!controller.signal.aborted) {
      base.value = result
      emit('rules', result.rules)
    }
  } catch {
    if (!controller.signal.aborted) failed.value = true
  }
})

const compatible = computed(() => base.value && modelKey(model.value) === modelKey(base.value.sheet.model)
  && modelKey(props.sheet.packageType) === modelKey(base.value.sheet.packageType))
const changes = computed(() => base.value ? compare(base.value.sheet, {
  ...props.sheet, parameters: props.sheet.parameters.map(p => p.min === undefined ? p : { ...p, value: limits(p) }),
}, base.value.rules) : [])
watch(() => JSON.stringify(changes.value), () => { picks.value = [] })
const chosen = computed(() => changes.value.filter((_, i) => picks.value.includes(i)))
const invalid = computed(() => base.value ? validateSelection(base.value.sheet, chosen.value) : '')
const visible = computed(() => changes.value.map((row, i) => ({ ...row, i })).filter(c =>
  filter.value === '全部' || (filter.value === '差异' ? c.status !== '相同' : c.status === filter.value)))
const decision = computed<Decision | null>(() => {
  if (loading.value || failed.value) return null
  if (mode.value === 'create' && !props.targetId) return { allowDuplicate: !!matches.value.length }
  if (!base.value || base.value.component.id !== selected.value) return null
  const componentId = selected.value
  if (mode.value === 'link') return { componentId }
  if (mode.value !== 'merge' || invalid.value || !compatible.value) return null
  return { componentId, merge: { revision: base.value.revision,
    parameters: chosen.value.filter(c => c.kind === 'parameters').map(c => c.index),
    pins: chosen.value.filter(c => c.kind === 'pins').map(c => c.index) } }
})
watch(decision, value => emit('decision', value), { immediate: true })
const panel = ref<HTMLFieldSetElement>()
watch([base, failed], () => emit('notice', failed.value ? '无法读取已有档案，请重新检查' :
  base.value ? '对比已有档案 #' + base.value.component.id + ' · ' + base.value.component.name : ''))
defineExpose({ refresh: () => retry.value++, show: () => panel.value?.scrollIntoView({ block: 'center' }) })
</script>

<template>
  <fieldset ref="panel" class="merge" :disabled="disabled">
    <legend>档案对比与入库方式</legend>
    <p v-if="!model && !targetId" class="warn">未提供型号，无法自动查重。将新建无型号档案。如需更新，请从已有元件详情导入。</p>
    <p v-else-if="failed" role="alert">档案读取失败。<button type="button" @click="retry++">重新检查</button></p>
    <p v-else-if="loading || (selected && !base)" role="status">正在核对已有档案…</p>
    <p v-else-if="!selected">没有同型号档案，确认后新建零库存元件。</p>
    <template v-else-if="base">
      <label v-if="!targetId">发现同型号档案，选择对比对象
        <select v-model="selected">
          <option v-for="m in matches" :key="m.id" :value="m.id">
            #{{ m.id }} · {{ m.name }} · {{ m.manufacturer }} · {{ m.packageType || '封装未填' }} · 库存 {{ m.quantity }}
          </option>
        </select>
      </label>
      <button v-if="before" type="button" @click="more">加载更多同型号档案</button>
      <strong>#{{ selected }} · {{ base.component.name }} · {{ base.sheet.model }} · {{ base.sheet.packageType }} · 库存 {{ base.component.quantity }}</strong>
      <p v-if="!compatible" role="alert">型号或封装不同。核对并修正草稿后才可合并。</p>
      <div class="options">
        <label><input v-model="mode" type="radio" value="merge" :disabled="!compatible">合并选中项</label>
        <label><input v-model="mode" type="radio" value="link">仅关联原件</label>
        <label v-if="!targetId"><input v-model="mode" type="radio" value="create">另建零库存档案</label>
      </div>
      <p>原件与完整资料快照独立保存。合并只更新勾选项，未选和缺失的行沿用旧值。多条旧记录匹配时禁止覆盖。</p>
      <div class="options">
        <label>显示<select v-model="filter">
          <option v-for="f in ['差异','全部','新增','变更','保留','相同','多条匹配']" :key="f">{{ f }}</option>
        </select></label>
        <small>共 {{ changes.length }} 行 · 变更 {{ changes.filter(c => c.status === '变更').length }} · 新增 {{ changes.filter(c => c.status === '新增').length }}</small>
      </div>
      <small v-if="changes.some(c => c.reason && c.status === '相同')">
        有 {{ changes.filter(c => c.reason && c.status === '相同').length }} 行经同义词或换算比对后相同，切换到「相同」可查看。
      </small>
      <div class="grid heading"><span>项目</span><span>已有档案</span><span>资料草稿</span></div>
      <div class="diffs" tabindex="0" aria-label="档案差异">
        <label v-for="c in visible" :key="c.i" class="grid" :class="{ picked: mode === 'merge' && picks.includes(c.i) }">
          <span><b :data-status="c.status">{{ c.status }}</b> {{ c.title }}</span>
          <span class="old">{{ c.previous || '—' }}</span>
          <span class="new">
            <input v-if="c.status === '新增' || c.status === '变更'" v-model="picks" :value="c.i" type="checkbox"
              :disabled="mode !== 'merge' || !compatible">
            {{ c.incoming || '—' }} <small v-if="c.page">第 {{ c.page }} 页</small>
          </span>
          <small v-if="c.reason" class="reason">{{ c.reason }}</small>
        </label>
        <small v-if="!visible.length">没有符合当前筛选的行</small>
      </div>
      <strong v-if="mode === 'merge'" role="status">{{ invalid || '将更新 ' + chosen.length + ' 行（含筛选隐藏项），保留原库存和历史版本' }}</strong>
      <small v-if="!mode">请先选择入库方式。</small>
    </template>
  </fieldset>
</template>

<style scoped>
.merge { display: grid; grid-template-columns: minmax(0, 1fr); gap: .75rem; margin: 1rem 0; min-width: 0;
  padding: 1rem; background: white; border: 1px solid #a9cbca; }
legend, strong { font-weight: 650; color: #175953; }
p { margin: 0; line-height: 1.6; }
.options, .options label { display: flex; gap: .6rem; align-items: center; flex-wrap: wrap; }
input { width: auto; accent-color: #166b64; }
select { padding: .55rem; min-width: 0; max-width: 100%; font: inherit; }
.grid { display: grid; grid-template-columns: repeat(3, minmax(0,1fr)); align-items: start; gap: .7rem;
  padding: .65rem; font-size: .92rem; line-height: 1.55; border-bottom: 1px solid #d9e4eb; }
.reason { grid-column: 1 / -1; color: #175953; }
.heading { background: #edf3f8; color: #365576; }
.diffs { max-height: 25rem; overflow: auto; }
.picked { background: #e1f5ee; }
b { color: #11655b; }
b[data-status="变更"], b[data-status="多条匹配"], [role=alert] { color: #9b4315; }
small { color: #425c74; }
@media(max-width: 42rem) {
  .grid { grid-template-columns: minmax(0,1fr); gap: .3rem; }
  .heading { display: none; }
  .old::before { content: '原档案　'; }
  .new::before { content: '新资料　'; }
}
</style>
