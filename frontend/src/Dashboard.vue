<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import type { DashboardModule } from './detail'
import type { Account } from './auth'
import Glyph from './Glyph.vue'

const props = defineProps<{ account: Account; entry: { page: DashboardModule; id: string } | null }>()
defineEmits<{ navigate: [key: Module]; open: [key: Module, id: string] }>()
const sections = {
  tasks: ['今日待办', '我的待办', '今天没有待办'],
  projects: ['进行中的项目', '我的项目', '暂无进行中的项目'],
  ideas: ['待整理的灵感', '灵感收集箱', '收集箱已清空'],
  stock: ['低库存提醒', '元器件与库存', '暂无低库存提醒'],
}
type Module = keyof typeof sections
const statuses = { TODO: '待办', ACTIVE: '进行中', BLOCKED: '阻塞' }
type Item = { id: string } & (
  | { title: string; projectName: string; status: keyof typeof statuses }
  | { name: string; tasks: number; done: number }
  | { preview: string; createdAt: string }
  | { name: string; model: string; quantity: number; minimumQuantity: number }
)
type Panel = {
  key: Module; items: Item[]; total: number; offset: number; loading: boolean; failed: boolean
}
const panels = reactive<Panel[]>((Object.keys(sections) as Module[]).map(key => ({
  key, items: [], total: 0, offset: 0, loading: false, failed: false,
})))
const pageSize = 3
const lifetime = new AbortController()
const now = ref(new Date())
const zone = props.account.timeZone
const date = new Intl.DateTimeFormat('zh-CN', { timeZone: zone, dateStyle: 'full' })
const shortDate = new Intl.DateTimeFormat('zh-CN', { timeZone: zone, month: 'short', day: 'numeric' })
const greeting = computed(() => {
  const hour = Number(new Intl.DateTimeFormat('en-GB', { timeZone: zone, hour: '2-digit', hourCycle: 'h23' }).format(now.value))
  return hour < 6 ? '夜深了' : hour < 12 ? '上午好' : hour < 18 ? '下午好' : '晚上好'
})

async function load(panel: Panel, offset = 0): Promise<void> {
  if (panel.loading) return
  panel.loading = true
  panel.failed = false
  try {
    const response = await fetch(`/api/v1/dashboard/${panel.key}?offset=${offset}`, {
      cache: 'no-store', signal: AbortSignal.any([lifetime.signal, AbortSignal.timeout(15000)]),
    })
    if (!response.ok) throw new Error()
    const data = await response.json()
    if (!Array.isArray(data.items) || !Number.isInteger(data.total)) throw new Error()
    if (offset && !data.items.length) {
      panel.loading = false
      await load(panel)
      return
    }
    panel.items = data.items
    panel.total = data.total
    panel.offset = offset
  } catch {
    panel.failed = true
    panel.offset = offset
  } finally {
    panel.loading = false
  }
}

function refresh() {
  now.value = new Date()
  panels.forEach(panel => void load(panel))
}
const dashboard = ref<HTMLElement>()
watch(() => props.entry, (current, previous) => {
  if (current || !previous) return
  now.value = new Date()
  panels.forEach(async panel => {
    await load(panel, panel.offset)
    if (panel.key !== previous.page) return
    await nextTick()
    // Do not steal focus if the user already moved on while the panel refreshed.
    if (props.entry || document.activeElement !== document.body) return
    const card = dashboard.value?.querySelector<HTMLElement>('.panel.' + panel.key)
    const rows = card?.querySelectorAll<HTMLButtonElement>('.entry')
    const source = Array.from(rows ?? []).find(row => row.dataset.id === previous.id)
    const target = source ?? card?.querySelector<HTMLButtonElement>('.panel-head button')
    target?.focus({ preventScroll: true })
    target?.scrollIntoView({ block: 'nearest' })
  })
})
let timer: number
onMounted(() => {
  refresh()
  timer = window.setInterval(() => {
    if (props.entry) return
    const today = new Date()
    if (date.format(now.value) !== date.format(today)) {
      if (!panels.some(p => p.loading)) refresh()
    } else now.value = today
  }, 60000)
})
onUnmounted(() => {
  clearInterval(timer)
  lifetime.abort()
})
</script>

<template>
  <div ref="dashboard" class="dashboard">
    <div class="welcome">
      <svg viewBox="0 0 420 180" aria-hidden="true" class="skyline">
        <defs>
          <pattern id="lattice" width="80" height="42" patternUnits="userSpaceOnUse">
            <path d="M0 0 80 42M80 0 0 42" stroke="white" opacity=".17" fill="none"/>
          </pattern>
          <linearGradient id="face" x2="0" y2="1">
            <stop stop-color="#b3edff"/><stop offset="1" stop-color="#5692ff"/>
          </linearGradient>
          <g id="block">
            <path fill="url(#face)" d="M-40 0 0 21V65L-40 44Z"/>
            <path fill="#2152db" d="M40 0 0 21V65L40 44Z"/>
            <path fill="#effaff" d="M-40 0 0-21 40 0 0 21Z"/>
          </g>
        </defs>
        <rect width="420" height="180" fill="url(#lattice)"/>
        <use href="#block" transform="translate(320 93)" opacity=".65"/>
        <use href="#block" transform="translate(160 122)" opacity=".76"/>
        <use href="#block" transform="translate(240 104)"/>
        <use href="#block" transform="translate(240 52)"/>
        <use href="#block" transform="translate(298 120) scale(.64)"/>
        <use href="#block" transform="translate(165 58) scale(.42)"/>
        <path d="M239 102V74M281 79V52M199 79V52" stroke="white" opacity=".7" stroke-dasharray="3 4"/>
      </svg>
      <div class="flex items-center gap-2"><Glyph name="calendar"/>{{ date.format(now) }}</div>
      <h2>{{ greeting }}，{{ account.displayName }}</h2>
      <div class="flex gap-3">
        <button class="btn capture" @click="$emit('navigate', 'ideas')"><Glyph name="plus"/>记录灵感</button>
        <button class="btn reload" :disabled="panels.some(p => p.loading)" @click="refresh">
          <Glyph name="refresh" :class="{ 'animate-spin': panels.some(p => p.loading) }"/>刷新
        </button>
      </div>
    </div>

    <div class="panels">
      <section v-for="p in panels" :key="p.key" class="card panel" :class="p.key" :aria-labelledby="p.key">
        <div class="panel-head flex items-center gap-3">
          <span class="symbol"><Glyph :name="p.key"/></span>
          <h3 :id="p.key">{{ sections[p.key][0] }}</h3>
          <span v-if="!p.failed && !p.loading" class="count">{{ p.total }}</span>
          <button class="btn btn-ghost btn-square" :title="'打开' + sections[p.key][1]"
            :aria-label="'打开' + sections[p.key][1]" @click="$emit('navigate', p.key)"><Glyph name="arrow"/></button>
        </div>
        <div v-if="p.failed" class="placeholder" role="alert">
          读取失败
          <button class="btn" @click="load(p, p.offset)">重试</button>
        </div>
        <div v-else-if="p.loading" class="placeholder" role="status">正在读取…</div>
        <div v-else-if="!p.items.length" class="placeholder" role="status">
          <span class="empty-icon"><Glyph :name="p.key"/></span>
          {{ sections[p.key][2] }}
        </div>
        <ul v-else>
          <li v-for="item in p.items" :key="item.id">
            <button class="entry flex items-center gap-3" :data-id="item.id" @click="$emit('open', p.key, item.id)">
              <template v-if="'title' in item">
                <span class="min-w-0 grow">
                  <strong :title="item.title">{{ item.title }}</strong>
                  <small>{{ item.projectName }}</small>
                </span>
                <span class="tag" :class="item.status">{{ statuses[item.status] }}</span>
              </template>
              <template v-else-if="'tasks' in item">
                <span class="min-w-0 grow">
                  <strong :title="item.name">{{ item.name }}</strong>
                  <progress v-if="item.tasks" :aria-label="item.name + '任务进度'" :value="item.done" :max="item.tasks"/>
                </span>
                <span class="meta">{{ item.tasks ? item.done + ' / ' + item.tasks + ' 完成' : '暂无任务' }}</span>
              </template>
              <template v-else-if="'preview' in item">
                <span class="bullet"></span>
                <span class="snippet grow" :title="item.preview">{{ item.preview }}</span>
                <time class="meta" :datetime="item.createdAt">{{ shortDate.format(new Date(item.createdAt)) }}</time>
              </template>
              <template v-else>
                <span class="min-w-0 grow">
                  <strong :title="item.name">{{ item.name }}</strong>
                  <small>{{ item.model || '未填写型号' }}</small>
                </span>
                <span class="meta">下限 {{ item.minimumQuantity }}</span>
                <span class="tag">剩余 {{ item.quantity }}</span>
              </template>
              <Glyph name="next"/>
            </button>
          </li>
        </ul>
        <div v-if="p.total > pageSize && !p.failed" class="pager flex items-center gap-2">
          <button class="btn btn-ghost" :aria-label="sections[p.key][0] + '上一页'" :disabled="!p.offset || p.loading"
            @click="load(p, p.offset - pageSize)"><Glyph name="next"/></button>
          {{ p.offset / pageSize + 1 }} / {{ Math.ceil(p.total / pageSize) }}
          <button class="btn btn-ghost" :aria-label="sections[p.key][0] + '下一页'" :disabled="p.offset + pageSize >= p.total || p.loading"
            @click="load(p, p.offset + pageSize)"><Glyph name="next"/></button>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.overview .welcome {
  isolation: isolate;
  position: relative;
  overflow: hidden;
  padding: 24px 32px;
  color: #eef6ff;
  font-size: 14px;
  background: linear-gradient(116deg, #183bb8, #285cf6 50%, #4288ff);
  border-radius: 19px;
}
.skyline { position: absolute; right: 0; top: 0; height: 100%; z-index: -1; mask-image: linear-gradient(90deg,transparent,black 40%); }
.welcome h2 { font-size: clamp(23px, 2vw, 32px); line-height: 1.4; margin: 8px 0 18px; max-width: 65%; }
.welcome .btn { font-size: 14px; font-weight: 600; height: 38px; }
.capture { background: white; color: #1f4dd6; border: none; }
.reload { color: white; background: #ffffff12; border: 1px solid #ffffff52; }
.capture:hover { background: #edf5ff; }
.reload:hover { background: #ffffff26; }
.panels { display: grid; grid-template-columns: repeat(2, minmax(0,1fr)); gap: 20px; margin-top: 20px; }
.panel {
  --accent: #255de9;
  --wash: #edf3ff;
  padding: 18px 22px 10px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 17px;
  box-shadow: 0 4px 14px #21386905;
  min-width: 0;
}
.projects { --accent: #047e71; --wash: #e3f8f2; }
.ideas { --accent: #a66006; --wash: #fff5db; }
.stock { --accent: #c34929; --wash: #fff0e9; }
.panel-head { margin-bottom: 6px; }
.panel h3 { margin: 0; font-size: 17px; letter-spacing: .01em; }
.panel-head button { margin-left: auto; color: var(--muted); }
.symbol, .count, .tag, .empty-icon {
  display: grid;
  place-items: center;
  flex: none;
  background: var(--wash);
  color: var(--accent);
  font-size: 13px;
  font-weight: 600;
}
.symbol { width: 35px; height: 35px; border-radius: 11px; }
.count { border-radius: 30px; min-width: 24px; padding: 1px 7px; }
.tag { padding: 3px 10px; border-radius: 7px; }
.BLOCKED { color: #ba381c; background: #fff0e9; }
.TODO { color: #526584; background: #f0f4fa; }
ul { list-style: none; margin: 0; padding: 0; }
.entry {
  min-height: 64px;
  width: 100%;
  padding: 8px 0;
  font-size: 14px;
  text-align: left;
  border-radius: 8px;
}
.entry > svg { color: #8798b2; width: 15px; }
.dashboard .entry:is(:hover, :focus-visible) { background: var(--wash); color: var(--accent); }
@media (max-width: 420px) {
  .entry { gap: 6px; }
  .entry > svg { width: 12px; }
}
li + li { border-top: 1px solid #edf0f6; }
strong, small { display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
strong { font-weight: 600; }
small, .meta, .pager { font-size: 13px; color: var(--muted); font-variant-numeric: tabular-nums; }
.meta { flex: none; }
progress { display: block; width: 100%; height: 6px; margin-top: 8px; border: none; border-radius: 6px; overflow: hidden; accent-color: var(--accent); }
progress::-webkit-progress-bar { background: #e9eff2; }
progress::-webkit-progress-value { background: var(--accent); border-radius: 6px; }
.bullet { width: 7px; height: 7px; border-radius: 50%; background: #f5b238; flex: none; }
.snippet { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.placeholder { display: flex; flex-direction: column; align-items: center; justify-content: center; flex: 1; min-height: 164px; gap: 16px; color: var(--muted); font-size: 14px; }
.empty-icon { width: 50px; height: 50px; border-radius: 16px; transform: rotate(-8deg); box-shadow: 0 0 0 7px color-mix(in srgb, var(--wash) 45%, white); }
.empty-icon svg { width: 25px; height: 25px; }
.pager { justify-content: flex-end; margin-top: auto; }
.pager button { width: 32px; height: 32px; padding: 0; }
.pager button:first-child { transform: rotate(180deg); }
@media (max-width: 1050px) {
  .panel { padding: 14px 15px 8px; }
  .panels { gap: 14px; }
  .skyline { right: -55px; }
}
@media (max-width: 940px) and (min-width: 801px), (max-width: 690px) {
  .panels { grid-template-columns: minmax(0,1fr); margin-top: 14px; }
  .overview .welcome { padding: 20px; }
  .skyline { height: 78%; right: -70px; }
  .placeholder { min-height: 110px; }
}
@media (max-width: 500px) {
  .skyline { height: 102px; top: 10px; right: -53px; }
  .welcome h2 { max-width: 75%; font-size: 21px; }
  .panel h3 { font-size: 16px; }
}
</style>
