<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import type { DashboardModule } from './detail'
import ProjectTasks from './ProjectTasks.vue'
import Dashboard from './Dashboard.vue'
import Glyph from './Glyph.vue'
import PasswordDialog from './PasswordDialog.vue'
import StackArt from './StackArt.vue'
import IdeaInbox from './IdeaInbox.vue'
import ProjectList from './ProjectList.vue'
import MyTasks from './MyTasks.vue'
import ManualLibrary from './ManualLibrary.vue'
import ComponentInventory from './ComponentInventory.vue'
import TechnicalResources from './TechnicalResources.vue'
import { currentAccount, submitAuth, type Account } from './auth'

const inventory = ref<InstanceType<typeof ComponentInventory>>()
const tasksRevision = ref(0)
const ideasRevision = ref(0)
const projectRefresh = ref(0)
const account = ref<Account | null>(null)
const pages = {
  home: '首页',
  ideas: '灵感收集箱', tasks: '我的待办', projects: '我的项目',
  manuals: '商品与说明书', stock: '元器件与库存', resources: '技术资料库',
}
type Page = keyof typeof pages
const backButton = ref<HTMLButtonElement>()
const entry = ref<{ page: DashboardModule; id: string } | null>(null)
function openEntry(page: DashboardModule, id: string) {
  entry.value = { page, id }
  void nextTick(() => backButton.value?.focus({ preventScroll: true }))
  window.scrollTo(0, 0)
}

const active = ref<Page>('home')
const visited = ref(new Set<Page>())
const visible = ref(false)

function navigate(page: Page) {
  entry.value = null
  visited.value.add(page)
  active.value = page
  window.scrollTo(0, 0)
}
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
    visible.value = false
    active.value = 'home'
    entry.value = null
    visited.value.clear()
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
  <div :class="account ? 'workspace' : 'entrance'">
    <header class="flex items-center justify-between gap-3">
      <h1 class="flex items-center gap-2">
        <svg width="36" height="36" viewBox="0 0 36 36" aria-hidden="true">
          <path fill="#275cff" d="M18 1 35 10 18 19 1 10Z"/>
          <path stroke="#275cff" stroke-width="4" fill="none" d="M2 17 18 26 34 17M2 24 18 33 34 24"/>
        </svg>
        MoreThing
      </h1>
      <button class="health flex items-center gap-2" :disabled="checking" @click="checkConnection"
        title="重新检查服务状态" :aria-label="status + '，重新检查'">
        <span class="dot" :class="{ online: status === '后端与数据库已就绪' }"></span>
        <span role="status">{{ status }}</span>
        <Glyph name="refresh" :class="{ 'animate-spin': checking }"/>
      </button>
    </header>

    <main v-if="!account" class="gate">
      <StackArt />
      <section class="card bg-base-100 login">
        <h2>欢迎回来</h2>
        <p class="subtitle">登录你的 MoreThing 个人工作台</p>
        <p v-if="authError" role="alert">{{ authError }}</p>
        <button v-if="!accountReady && authError" class="btn btn-primary" @click="loadAccount">重新读取</button>
        <p v-else-if="!accountReady" role="status">正在读取登录状态</p>
        <form v-else @submit.prevent="changeSession('login')">
          <label for="username">账号</label>
          <div class="input w-full">
            <Glyph name="user"/>
            <input id="username" v-model="username" autocomplete="username" placeholder="请输入账号" required>
          </div>
          <label for="password">密码</label>
          <div class="input w-full">
            <Glyph name="lock"/>
            <input id="password" v-model="password" :type="visible ? 'text' : 'password'"
              autocomplete="current-password" placeholder="请输入密码" required>
            <button type="button" class="p-2" :aria-label="visible ? '隐藏密码' : '显示密码'" @click="visible = !visible">
              <Glyph :name="visible ? 'hide' : 'eye'"/>
            </button>
          </div>
          <button class="btn btn-primary w-full" :disabled="submitting" type="submit">
            {{ submitting ? '登录中…' : '登录' }} <Glyph name="arrow"/>
          </button>
        </form>
      </section>
    </main>

    <template v-else>
      <aside>
        <nav aria-label="工作台">
          <template v-for="(label, page) in pages" :key="page">
            <h2 v-if="page === 'home' || page === 'manuals'">{{ page === 'home' ? '工作台' : '资料与库存' }}</h2>
            <button class="btn btn-ghost" :aria-current="(entry?.page ?? active) === page ? 'page' : undefined" @click="navigate(page)">
              <Glyph :name="page"/>{{ label }}
            </button>
          </template>
        </nav>
        <div class="profile flex items-center gap-3">
          <div class="min-w-0 grow">
            <strong class="block truncate">{{ account.displayName }}</strong>
            <small>{{ account.timeZone }}</small>
            <PasswordDialog :key="account.id" :username="account.username" />
          </div>
          <button class="btn btn-ghost btn-square" aria-label="退出登录" title="退出登录" :disabled="submitting" @click="changeSession('logout')">
            <Glyph name="exit"/>
          </button>
        </div>
      </aside>
      <main :key="account.id" class="content" :class="{ overview: active === 'home' && !entry }">
        <p v-if="authError" role="alert">{{ authError }}</p>
        <Dashboard v-if="active === 'home'" v-show="!entry" :entry="entry" :account="account"
          @navigate="navigate" @open="openEntry" />
        <template v-if="entry">
          <button ref="backButton" class="quiet" @click="navigate('home')">← 返回首页</button>
          <ProjectTasks v-if="entry.page === 'tasks'" :task-id="entry.id" :requirements-revision="0"
            @saved="tasksRevision++" />
          <ProjectList v-else-if="entry.page === 'projects'" :entry-id="entry.id" :time-zone="account.timeZone"
            :revision="0" @tasks-changed="tasksRevision++; projectRefresh++"
            @idea-converted="projectRefresh++" @idea-unassigned="ideasRevision++" />
          <IdeaInbox v-else-if="entry.page === 'ideas'" :entry-id="entry.id"
            @changed="ideasRevision++" @converted="projectRefresh++" />
          <ComponentInventory v-else :entry-id="entry.id" @updated="item => inventory?.syncItem(item)" />
        </template>
        <IdeaInbox v-if="visited.has('ideas')" v-show="active === 'ideas'" :revision="ideasRevision" @converted="projectRefresh++" />
        <MyTasks v-if="visited.has('tasks')" v-show="active === 'tasks'" :revision="tasksRevision" />
        <ProjectList v-if="visited.has('projects')" v-show="active === 'projects'" @tasks-changed="tasksRevision++"
          @idea-converted="projectRefresh++" @idea-unassigned="ideasRevision++" :time-zone="account.timeZone" :revision="projectRefresh" />
        <ManualLibrary v-if="visited.has('manuals')" v-show="active === 'manuals'" />
        <ComponentInventory ref="inventory" v-if="visited.has('stock')" v-show="active === 'stock'" />
        <section v-if="visited.has('resources')" v-show="active === 'resources'">
          <TechnicalResources />
        </section>
      </main>
    </template>
  </div>
</template>
