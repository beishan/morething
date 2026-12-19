<script setup lang="ts">
import { ref, useId } from 'vue'
import ProductManuals from './ProductManuals.vue'
import { saveManualResource, type Product } from './manuals'

const path = '/api/v1/products'
const categoriesId = useId()
const products = ref<Product[]>([])
const categories = ref<string[]>([])
const loaded = ref(false)
const more = ref(false)
const busy = ref(false)
const error = ref('')
const keyword = ref('')
const query = ref('')
const category = ref<string | null>(null)
const opened = ref<string[]>([])
const editing = ref<string | null>(null)
const form = ref({ name: '', brand: '', model: '', category: '' })
const pageSize = 20

async function load(append = false) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    const params = new URLSearchParams({ keyword: query.value })
    const tail = append ? products.value.at(-1) : undefined
    if (tail) params.set('before', tail.id)
    if (category.value !== null) params.set('category', category.value)
    const [list, taxonomy] = await Promise.all([fetch(`${path}?${params}`), fetch(`${path}/categories`)])
    if (!list.ok || !taxonomy.ok) throw new Error()
    const page: Product[] = await list.json()
    categories.value = await taxonomy.json()
    products.value = [...(append ? products.value : []), ...page.slice(0, pageSize)]
    more.value = page.length > pageSize
    loaded.value = true
  } catch {
    error.value = '读取商品失败，请重试'
  } finally {
    busy.value = false
  }
}

function openLibrary(event: Event) {
  if ((event.target as HTMLDetailsElement).open && !loaded.value) void load()
}

function edit(product?: Product) {
  editing.value = product?.id ?? null
  form.value = product ? { name: product.name, brand: product.brand, model: product.model, category: product.category }
    : { name: '', brand: '', model: '', category: '' }
}

function search() {
  query.value = keyword.value.trim()
  void load()
}

async function save() {
  if (busy.value || !form.value.name.trim()) return
  busy.value = true
  error.value = ''
  const id = editing.value
  try {
    await saveManualResource<Product>(id ? `${path}/${id}` : path, id ? 'PUT' : 'POST', form.value)
    edit()
    if (!id) {
      category.value = null
      keyword.value = ''
      query.value = ''
    }
  } catch {
    error.value = '保存商品失败，请重试'
  } finally {
    busy.value = false
  }
  if (!error.value) await load()
}
</script>

<template>
  <section>
    <details open @toggle="openLibrary">
      <summary><h2>商品与说明书</h2></summary>
      <p v-if="error" role="alert">{{ error }} <button :disabled="busy" @click="load()">重新读取</button></p>
      <p v-if="busy && !loaded" role="status">正在读取商品</p>
      <template v-if="loaded">
        <form @submit.prevent="search">
          <label>搜索商品、型号或说明书内容
            <input v-model="keyword" type="search" maxlength="160" :disabled="busy">
          </label>
          <label>商品分类
            <select v-model="category" :disabled="busy" @change="search">
              <option :value="null">全部分类</option>
              <option v-if="category !== null && !categories.includes(category)" :value="category">{{ category || '待整理' }}</option>
              <option v-for="name in categories" :key="name" :value="name">{{ name || '待整理' }}</option>
            </select>
          </label>
          <button type="submit" :disabled="busy">搜索</button>
        </form>
        <p v-if="!products.length && !busy">没有符合条件的商品</p>
        <article v-for="product in products" :key="product.id">
          <h3>{{ product.name }}</h3>
          <p>{{ product.category || '待整理' }}<template v-if="product.brand || product.model"> · {{ [product.brand, product.model].filter(Boolean).join(' ') }}</template></p>
          <button :disabled="busy || !!editing || !!form.name || !!form.brand || !!form.model || !!form.category"
            @click="edit(product)">编辑商品</button>
          <details @toggle="event => {
            if ((event.target as HTMLDetailsElement).open && !opened.includes(product.id)) opened.push(product.id)
          }">
            <summary>说明书</summary>
            <ProductManuals v-if="opened.includes(product.id)" :product-id="product.id" />
          </details>
        </article>
        <button v-if="more" :disabled="busy" @click="load(true)">加载更多商品</button>
        <form class="product-form" @submit.prevent="save">
          <h3>{{ editing ? '编辑商品' : '添加商品' }}</h3>
          <label>商品名称<input v-model="form.name" maxlength="160" required :disabled="busy"></label>
          <label>品牌<input v-model="form.brand" maxlength="120" :disabled="busy"></label>
          <label>型号<input v-model="form.model" maxlength="120" :disabled="busy"></label>
          <label>分类<input v-model="form.category" :list="categoriesId" maxlength="80" :disabled="busy"></label>
          <datalist :id="categoriesId"><option v-for="name in categories.filter(Boolean)" :key="name" :value="name" /></datalist>
          <div class="actions">
            <button type="submit" :disabled="busy || !form.name.trim()">{{ editing ? '保存商品' : '添加商品' }}</button>
            <button v-if="editing || form.name || form.brand || form.model || form.category"
              type="button" :disabled="busy" @click="edit()">取消</button>
          </div>
        </form>
      </template>
    </details>
  </section>
</template>

<style scoped>
summary { cursor: pointer; }
summary h2 { display: inline; }
summary + form, .product-form, article details { margin-top: .75rem; }
article, .product-form { border-top: 1px solid #d5dfea; padding-block: .75rem; overflow-wrap: anywhere; }
select { font: inherit; padding: .5rem; }
.actions { display: flex; flex-wrap: wrap; gap: .5rem; }
</style>
