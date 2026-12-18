<script setup lang="ts">
import { ref } from 'vue'
import { csrfHeaders } from './auth'

const busy = ref(false)
const token = ref('')
const status = ref('')

async function change(issue: boolean) {
  if (busy.value || !confirm(issue ? '生成后原令牌立即失效，继续吗？' : '撤销当前账户的元件查询令牌？')) return
  busy.value = true
  token.value = ''
  status.value = ''
  try {
    const response = await fetch('/api/v1/component-access', {
      method: issue ? 'POST' : 'DELETE', headers: await csrfHeaders(),
    })
    if (!response.ok) throw new Error()
    if (issue) token.value = (await response.json()).token
    else status.value = '已撤销查询令牌'
  } catch {
    status.value = '无法确认令牌状态，请重试'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <details>
    <summary>Codex 只读查询</summary>
    <p>持有令牌可读取本账户全部元件、库存位置和关联资料正文。有效期 30 天，每个账户仅保留一枚。</p>
    <p>按参数、封装和库存查询</p>
    <code>node scripts/components.mjs filter --param "输出电压=3.3V" --package SOT-23 --min-stock 1</code>
    <p>以元件编号 42 为例，查找替代候选</p>
    <code>node scripts/components.mjs alternatives 42 --min-stock 1</code>
    <p>替代候选仅供初筛，仍需核对功能、电气条件及引脚定义。</p>
    <button :disabled="busy" @click="change(true)">生成或替换令牌</button>
    <button :disabled="busy" @click="change(false)">撤销令牌</button>
    <template v-if="token">
      <label>仅显示一次，请安全保存到 MORETHING_TOKEN
        <input readonly :value="token" @focus="($event.target as HTMLInputElement).select()">
      </label>
      <button @click="token = ''">已保存，隐藏</button>
    </template>
    <p v-if="status" role="status">{{ status }}</p>
  </details>
</template>

<style scoped>
details { margin: 1rem 0; color: #214b78; overflow-wrap: anywhere; }
summary { cursor: pointer; }
button { margin: 0 .5rem .5rem 0; }
button + button { background: #edf3f9; color: #214b78; }
label { margin-bottom: .5rem; }
</style>
