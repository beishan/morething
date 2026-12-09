<script setup lang="ts">
import { onMounted, ref } from 'vue'
import IdeaInbox from './IdeaInbox.vue'
import ProjectList from './ProjectList.vue'
import MyTasks from './MyTasks.vue'
import ManualLibrary from './ManualLibrary.vue'
import ComponentInventory from './ComponentInventory.vue'
import TechnicalResources from './TechnicalResources.vue'
import { currentAccount, submitAuth, type Account } from './auth'

const tasksRevision = ref(0)
const ideasRevision = ref(0)
const projectRefresh = ref(0)
const account = ref<Account | null>(null)
const resourcesOpened = ref(false)
const accountReady = ref(false)
const username = ref('')
const password = ref('')
const authError = ref('')
const submitting = ref(false)

async function loadAccount() {
  authError.value = ''
  try {
    account.value = await currentAccount()
    accountReady.value = true
  } catch {
    authError.value = '无法读取登录状态，请重试'
  }
}

async function changeSession(action: 'login' | 'logout') {
  submitting.value = true
  authError.value = ''
  try {
    const body = action === 'login'
      ? new URLSearchParams({ username: username.value, password: password.value })
      : undefined
    await submitAuth(action, body)
    password.value = ''
    accountReady.value = false
    account.value = null
    resourcesOpened.value = false
    await loadAccount()
  } catch (failure) {
    authError.value = failure instanceof Error ? failure.message : '操作失败，请重试'
  } finally {
    submitting.value = false
  }
}

const status = ref('正在检查连接')
const checking = ref(false)

async function checkConnection() {
  checking.value = true
  status.value = '正在检查连接'
  try {
    const response = await fetch('/api/health', {
      cache: 'no-store',
      signal: AbortSignal.timeout(5000),
    })
    const health = response.ok ? await response.json() : null
    status.value = health?.status === 'UP' ? '后端与数据库已就绪' : '服务暂未就绪'
  } catch {
    status.value = '无法读取服务状态'
  } finally {
    checking.value = false
  }
}

onMounted(() => {
  void checkConnection()
  void loadAccount()
})
</script>

<template>
  <main>
    <h1>MoreThing</h1>
    <section aria-labelledby="account-title">
      <h2 id="account-title">{{ account ? '我的账号' : '登录' }}</h2>
      <p v-if="authError" role="alert">{{ authError }}</p>
      <button v-if="!accountReady && authError" @click="loadAccount">重新读取</button>
      <p v-else-if="!accountReady" role="status">正在读取登录状态</p>
      <template v-else-if="account">
        <p>{{ account.displayName }}</p>
        <p>{{ account.timeZone }}</p>
        <button :disabled="submitting" @click="changeSession('logout')">退出登录</button>
      </template>
      <form v-else @submit.prevent="changeSession('login')">
        <label>账号<input v-model="username" autocomplete="username" required></label>
        <label>密码<input v-model="password" type="password" autocomplete="current-password" required></label>
        <button :disabled="submitting" type="submit">登录</button>
      </form>
    </section>
    <IdeaInbox v-if="account" :key="account.id" :revision="ideasRevision" @converted="projectRefresh++" />
    <MyTasks v-if="account" :key="account.id" :revision="tasksRevision" />
    <ProjectList v-if="account" @tasks-changed="tasksRevision++"
      @idea-converted="projectRefresh++" @idea-unassigned="ideasRevision++" :time-zone="account.timeZone" :revision="projectRefresh" :key="account.id" />
    <ManualLibrary v-if="account" :key="account.id" />
    <ComponentInventory v-if="account" :key="account.id" />
    <section v-if="account">
      <details @toggle="event => { if ((event.target as HTMLDetailsElement).open) resourcesOpened = true }">
        <summary class="module-summary"><h2>技术资料库</h2></summary>
        <TechnicalResources v-if="resourcesOpened" :key="account.id" />
      </details>
    </section>
    <section aria-labelledby="health-title">
      <h2 id="health-title">服务状态</h2>
      <p role="status">{{ status }}</p>
      <button :disabled="checking" @click="checkConnection">重新检查</button>
    </section>
  </main>
</template>

<style>
body {
  margin: 0;
  background: #f3f6fa;
  color: #172435;
  font: 1rem system-ui, sans-serif;
}
main {
  max-width: 44rem;
  margin: 4rem auto;
  padding: 0 1.25rem;
}
section {
  background: white;
  border: 1px solid #d5dfea;
  border-radius: 1rem;
  padding: 1.5rem;
}
section + section { margin-top: 1rem; }
h2 { margin-top: 0; }
.module-summary { cursor: pointer; }
.module-summary h2 { display: inline; }
form, label { display: grid; gap: .5rem; }
form { gap: 1rem; }
form button { justify-self: start; }
input {
  box-sizing: border-box;
  width: 100%;
  padding: .65rem;
  border: 1px solid #aebdcd;
  border-radius: .4rem;
  font: inherit;
}
button {
  padding: .65rem 1rem;
  border: 0;
  border-radius: .4rem;
  background: #214b78;
  color: white;
  font: inherit;
  cursor: pointer;
}
button:disabled { opacity: .65; cursor: wait; }
</style>
