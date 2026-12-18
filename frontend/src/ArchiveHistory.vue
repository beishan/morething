<script setup lang="ts">
import { ref } from 'vue'
import type { Sheet } from './datasheet'
import { describe, title } from './merge'

const props = defineProps<{ id: string }>()
type Version = { resourceId: string; title: string; createdAt: string; previous: Sheet | null; current: Sheet }
const versions = ref<Version[]>([])
const loading = ref(false)
const error = ref(false)
const more = ref(true)

async function load() {
  if (loading.value || !more.value) return
  loading.value = true
  error.value = false
  try {
    const last = versions.value.at(-1)
    const res = await fetch('/api/v1/datasheets/' + props.id + '/history' +
      (last ? '?before=' + last.resourceId : ''), { cache: 'no-store' })
    if (!res.ok) throw new Error()
    const page: Version[] = await res.json()
    versions.value.push(...page)
    more.value = page.length === 5
  } catch {
    error.value = true
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <details @toggle="event => { if ((event.target as HTMLDetailsElement).open && !versions.length) load() }">
    <summary>档案版本与合并记录</summary>
    <p v-if="!more && !versions.length">暂无版本记录。早期原件和仅关联的手册请查看相关技术资料。</p>
    <details v-for="v in versions" :key="v.resourceId">
      <summary>{{ new Date(v.createdAt).toLocaleString() }} · #{{ v.resourceId }} {{ v.title }}</summary>
      <template v-for="(sheet, i) in [v.current, v.previous]" :key="i">
        <div v-if="sheet">
          <strong>{{ i ? '合并前' : v.previous ? '合并后' : '首次建档' }} · {{ sheet.model }} {{ sheet.packageType }}</strong>
          <p v-for="(item, j) in [...sheet.parameters, ...sheet.pins]" :key="j">
            {{ title(item, sheet.packageType) }}　{{ describe(item) }}
            <small v-if="item.sourceId">手册 #{{ item.sourceId }} {{ item.page ? '第 ' + item.page + ' 页' : '' }}</small>
          </p>
        </div>
      </template>
    </details>
    <button v-if="more" :disabled="loading" @click="load">{{ loading ? '正在读取…' : error ? '读取失败，重试' : '加载更早版本' }}</button>
  </details>
</template>

<style scoped>
details { margin-block: .8rem; overflow-wrap: anywhere; }
summary { color: #214b78; cursor: pointer; }
div { padding: .8rem; margin-block: .5rem; background: #f4f8fb; }
p { margin: .4rem 0; line-height: 1.5; }
small { color: #415e78; }
</style>
