<script setup lang="ts">
import { computed, ref } from 'vue'
import CategoryDialog from './CategoryDialog.vue'
import { categoriesOf, type Category, type Workspace } from './inventory'

const props = defineProps<{ data: Workspace; initial: string }>()
const emit = defineEmits<{ changed: [data: Workspace]; use: [name: string]; back: [] }>()
const cats = computed(() => categoriesOf(props.data))
const selected = ref(props.initial || cats.value.find(c => c.name === 'OLED 屏幕')?.name || '')
const current = computed(() => cats.value.find(c => c.name === selected.value) ?? cats.value[0])
const dialog = ref<{ category?: Category; fieldIndex?: number }>()
const message = ref('')

const rows = computed(() => {
  const path: Category[] = []
  let c: Category | undefined = current.value
  while (c) {
    path.unshift(c)
    const parent: string = c.parent
    c = cats.value.find(item => item.name === parent)
  }
  return path.flatMap(category => category.fields.map((field, index) => ({ category, field, index })))
})

function select(name: string) {
  selected.value = name
  message.value = ''
}

function saved(data: Workspace, name: string, feedback: string) {
  emit('changed', data)
  if (dialog.value?.fieldIndex === undefined) selected.value = name
  dialog.value = undefined
  message.value = feedback
}
</script>

<template>
  <div class="inv-bar">
    <button class="quiet" @click="emit('back')">← 返回元件库</button>
    <button class="btn btn-primary" @click="dialog = {}">＋ 新增分类</button>
  </div>
  <div class="inv-layout">
    <div class="inv-tree surface" aria-label="元件分类">
      <strong>元件分类</strong>
      <button v-for="c in cats" :key="c.name" :aria-pressed="current?.name === c.name"
        :style="{ paddingLeft: 10 + Math.min(c.depth, 4) * 13 + 'px' }" @click="select(c.name)">
        {{ c.depth ? '↳ ' : '' }}{{ c.name }}
      </button>
      <select v-if="cats.length" aria-label="切换分类" :value="current?.name"
        @change="select(($event.target as HTMLSelectElement).value)">
        <option v-for="c in cats" :key="c.name" :value="c.name">{{ c.parent ? c.parent + ' / ' : '' }}{{ c.name }}</option>
      </select>
    </div>

    <section v-if="current" class="surface category-list">
      <div class="inv-bar">
        <div class="flex min-w-0 flex-wrap items-center gap-3">
          <h3>{{ current.name }}</h3>
          <button class="quiet" @click="dialog = { category: current }">编辑分类</button>
        </div>
        <button class="quiet" @click="emit('use', current.name)">按此模板录入 →</button>
      </div>
      <div class="muted mt-1">
        {{ current.parent ? '上级分类 · ' + current.parent : '顶级分类' }}　默认单位 · {{ current.unit }}
      </div>
      <p v-if="message" role="status" class="mt-3 text-sm">{{ message }}</p>

      <div class="inv-bar mt-6 mb-3">
        <strong>参数列表 <span class="muted">{{ rows.length }} / 40</span></strong>
        <button class="btn btn-primary" :disabled="rows.length >= 40"
          @click="dialog = { category: current, fieldIndex: -1 }">＋ 新增参数</button>
      </div>
      <div v-if="!rows.length" class="blank">暂无参数，点击「新增参数」添加。</div>
      <table v-else class="w-full table-fixed border-collapse text-left text-sm">
        <thead>
          <tr><th>参数名称</th><th>类型</th><th>单位</th><th>来源</th><th>操作</th></tr>
        </thead>
        <tbody>
          <tr v-for="{category, field, index} in rows" :key="field.name">
            <td>
              <strong>{{ field.name }}</strong>
              <small v-if="field.type === '下拉选择'" class="mt-1 block text-slate-500">{{ field.options.split(/[,，]/).join('、') }}</small>
            </td>
            <td data-label="类型">{{ field.type }}</td>
            <td data-label="单位">{{ field.unit || '—' }}</td>
            <td data-label="来源">
              <span v-if="category.name === current.name" class="pill">本级</span>
              <span v-else class="muted">继承自 {{ category.name }}</span>
            </td>
            <td><button class="quiet" :aria-label="'编辑参数 ' + field.name"
              @click="dialog = { category, fieldIndex: index }">编辑</button></td>
          </tr>
        </tbody>
      </table>
    </section>
    <div v-else class="surface blank">暂无分类，点击「新增分类」开始。</div>
  </div>
  <CategoryDialog v-if="dialog" :data="data" :selected="current?.name || ''"
    :category="dialog.category" :field-index="dialog.fieldIndex" @close="dialog = undefined" @saved="saved" />
</template>

<style scoped>
.category-list { container-type:inline-size }
th, td { padding:10px 8px; overflow-wrap:anywhere }
th { font-weight:500; color:var(--muted); background:#f5f8fd }
th:first-child { width:31%; border-radius:8px 0 0 8px }
th:nth-child(3) { width:14% }
th:nth-child(4) { width:26% }
th:last-child, td:last-child { width:60px; text-align:right }
th:last-child { border-radius:0 8px 8px 0 }
td { border-bottom:1px solid var(--line) }
@container (max-width:520px) {
  thead { display:none }
  table, tbody { display:block }
  tr { display:grid; grid-template-columns:1fr 1fr auto; align-items:center; padding:10px 0; border-top:1px solid var(--line) }
  td { padding:3px 0; border:0; min-width:0 }
  td:first-child, td:nth-child(4) { grid-column:1/3 }
  td:last-child { grid-column:3; grid-row:1/3 }
  td[data-label]::before { content:attr(data-label) '  '; color:var(--muted); font-size:12px }
}
</style>
