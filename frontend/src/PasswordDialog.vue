<script setup lang="ts">
import { ref } from 'vue'
import { changePassword } from './auth'
import Glyph from './Glyph.vue'

defineProps<{ username: string }>()
const dialog = ref<HTMLDialogElement>()
const current = ref('')
const next = ref('')
const confirmation = ref('')
const error = ref('')
const busy = ref(false)
const saved = ref(false)

function reset() {
  current.value = next.value = confirmation.value = error.value = ''
  saved.value = false
}

async function save() {
  if (busy.value) return
  if (!next.value.trim() || [...next.value].length < 6 || new TextEncoder().encode(next.value).length > 72) {
    error.value = '新密码至少 6 个字符，不能全为空白，最多 72 个 UTF-8 字节'
    return
  }
  if (next.value !== confirmation.value) {
    error.value = '两次输入的新密码不一致'
    return
  }
  busy.value = true
  error.value = ''
  try {
    await changePassword(current.value, next.value)
    reset()
    saved.value = true
  } catch (e) {
    error.value = e instanceof Error && !(e instanceof TypeError) ? e.message : '网络异常，请检查连接后重试'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <button class="password-link" @click="dialog?.showModal()"><Glyph name="lock"/>修改密码</button>
  <dialog ref="dialog" aria-labelledby="password-title" @close="reset" @cancel="busy && $event.preventDefault()">
    <h2 id="password-title">修改密码</h2>
    <template v-if="saved">
      <p role="status">密码已修改，下次登录请使用新密码。</p>
      <footer><button class="btn btn-primary" @click="dialog?.close()">完成</button></footer>
    </template>
    <form v-else @submit.prevent="save">
      <input type="hidden" autocomplete="username" :value="username">
      <label>当前密码<input v-model="current" class="input" type="password" autocomplete="current-password" required autofocus></label>
      <label>新密码<input v-model="next" class="input" type="password" autocomplete="new-password" required aria-describedby="password-rule"></label>
      <small id="password-rule">至少 6 个字符，可用纯数字，建议使用更长的密码。</small>
      <label>确认新密码<input v-model="confirmation" class="input" type="password" autocomplete="new-password" required></label>
      <p v-if="error" role="alert">{{ error }}</p>
      <footer>
        <button type="button" class="btn btn-ghost" :disabled="busy" @click="dialog?.close()">取消</button>
        <button class="btn btn-primary" :disabled="busy">{{ busy ? '正在保存…' : '保存密码' }}</button>
      </footer>
    </form>
  </dialog>
</template>

<style scoped>
.password-link { display: flex; align-items: center; gap: 5px; color: #194fda; padding: 5px 0; font-size: 14px; }
.password-link:hover { text-decoration: underline; }
dialog { width: min(410px, 92vw); padding: 24px; border: 0; border-radius: 16px; color: var(--ink); }
dialog::backdrop { background: #12203c66; }
h2 { font-size: 20px; margin: 0; }
label { display: grid; gap: 5px; margin-top: 16px; font-size: 14px; }
.input { width: 100%; min-width: 0; font-size: 16px; }
small { display: block; margin-top: 5px; }
[role=alert] { margin-top: 14px; }
footer { display: flex; justify-content: flex-end; gap: 8px; margin-top: 22px; }
</style>
