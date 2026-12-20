<script setup lang="ts">
import { computed, ref, nextTick } from 'vue'
import { categoriesOf, template, workspacePath, write, type Workspace, type Category } from './inventory'

const props = defineProps<{ data: Workspace; initial: string }>()
const emit = defineEmits<{ changed: [data: Workspace]; use: [name: string]; back: [] }>()
const cats = computed(() => categoriesOf(props.data))
const original = ref('')
const draft = ref<Category>({ name: '', unit: '个', parent: '', fields: [] })
const inherited = computed(() => template(cats.value, draft.value.parent))
const busy = ref(false)
const error = ref('')
const message = ref('')
function select(name: string, parent = '') {
  original.value = name
  const cat = cats.value.find(c => c.name === name)
  draft.value = cat ? JSON.parse(JSON.stringify(cat)) : {
    name: '', parent, unit: cats.value.find(c => c.name === parent)?.unit || '个', fields: [],
  }
  error.value = message.value = ''
}
select(props.initial || cats.value.find(c => c.name === 'OLED 屏幕')?.name || cats.value[0]?.name || '')

async function save(remove = false) {
  if (busy.value || (remove && !confirm('确认删除此分类？有元件或子分类时无法删除。'))) return
  busy.value = true
  error.value = message.value = ''
  try {
    const response = await write(workspacePath + '/categories', {
      original: original.value, revision: props.data.settings.revision, category: remove ? null : draft.value,
    })
    const next: Workspace = await response.json()
    emit('changed', next)
    await nextTick()
    select(remove ? cats.value[0]?.name || '' : draft.value.name.trim())
    message.value = remove ? '分类已删除' : '模板已保存'
  } catch (e) {
    error.value = e instanceof Error && e.message === '409'
      ? '分类重名、已有元件或子分类，或其他页面已修改设置，请返回列表重新读取'
      : '保存失败，请检查层级、重复参数和选项后重试（最多 8 层、40 项参数）'
  } finally { busy.value = false }
}
</script>

<template>
  <div class="inv-bar">
    <button class="quiet" @click="emit('back')">← 返回元件库</button>
    <button :disabled="busy" @click="select('', original)">＋ 新增分类</button>
  </div>
  <div class="inv-layout">
    <div class="inv-tree surface">
      <strong>元件分类</strong>
      <button v-for="c in cats" :key="c.name" :disabled="busy" :aria-pressed="original === c.name"
        :style="{ paddingLeft: 10 + Math.min(c.depth, 4) * 13 + 'px' }" @click="select(c.name)">
        {{ c.depth ? '↳ ' : '' }}{{ c.name }}
      </button>
    </div>
    <form class="surface" @submit.prevent="save()">
      <div class="inv-bar">
        <h3>{{ original || '新增分类' }}</h3>
        <button v-if="original" type="button" class="quiet" :disabled="busy" @click="emit('use', original)">按此模板录入 →</button>
      </div>
      <div class="inv-fields">
        <label>分类名称<input v-model.trim="draft.name" maxlength="80" required></label>
        <label>上级分类<select v-model="draft.parent">
          <option value="">无 · 顶级分类</option>
          <option v-for="c in cats" :key="c.name" :disabled="c.name === original" :value="c.name">{{ c.name }}</option>
        </select></label>
        <label>默认单位<input v-model.trim="draft.unit" maxlength="16" required></label>
      </div>
      <div v-if="inherited.length" class="inherited">
        <strong>继承自 {{ draft.parent }}</strong>
        <span v-for="f in inherited" :key="f.name">{{ f.name }} {{ f.unit }}</span>
      </div>
      <div class="inv-bar"><h3>参数模板</h3>
        <button type="button" class="quiet" :disabled="draft.fields.length + inherited.length >= 40"
          @click="draft.fields.push({ name: '', type: '文本', unit: '', options: '' })">＋ 新增参数</button>
      </div>
      <div v-for="(field, i) in draft.fields" :key="i" class="inv-fields field">
        <label>参数名称<input v-model.trim="field.name" maxlength="80" required></label>
        <label>类型<select v-model="field.type"><option>文本</option><option>数值</option><option>下拉选择</option></select></label>
        <label>单位<input v-model.trim="field.unit" maxlength="32" placeholder="选填"></label>
        <label v-if="field.type === '下拉选择'">选项（逗号分隔）<input v-model="field.options" required maxlength="500"></label>
        <div class="inv-bar">
          <button type="button" class="quiet" :disabled="!i" @click="draft.fields.splice(i-1, 0, ...draft.fields.splice(i, 1))">↑ 上移</button>
          <button type="button" class="quiet" @click="draft.fields.splice(i, 1)">移除</button>
        </div>
      </div>
      <small class="muted">模板变动不会删除已录入的参数。保存后，新建与编辑会使用最新模板。</small>
      <p v-if="error" role="alert">{{ error }}</p><p v-if="message" role="status">{{ message }}</p>
      <div class="inv-bar">
        <button :disabled="busy">{{ busy ? '正在保存…' : '保存分类与模板' }}</button>
        <button v-if="original" type="button" class="quiet" :disabled="busy" @click="save(true)">删除分类</button>
      </div>
    </form>
  </div>
</template>
<style scoped>
.inherited { display:flex; flex-wrap:wrap; gap:12px; background:#f3f7ff; color:#3156a0; padding:14px; border-radius:10px }
.field { align-items:end; border-bottom:1px solid var(--line); padding-bottom:12px }
</style>
