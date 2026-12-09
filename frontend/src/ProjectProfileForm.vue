<script setup lang="ts">
import { computed, ref } from 'vue'
import { csrfHeaders } from './auth'
import type { Project } from './project'

const props = defineProps<{ project?: Project }>()
const emit = defineEmits<{ saved: [project: Project]; cancel: [] }>()
const name = ref(props.project?.name ?? '')
const background = ref(props.project?.background ?? '')
const goal = ref(props.project?.goal ?? '')
const plannedStart = ref(props.project?.plannedStart ?? '')
const plannedEnd = ref(props.project?.plannedEnd ?? '')
const dateError = computed(() => !!plannedStart.value && !!plannedEnd.value && plannedStart.value > plannedEnd.value)
const busy = ref(false)
const error = ref('')

async function save() {
  if (busy.value || !name.value.trim() || dateError.value) return
  busy.value = true
  error.value = ''
  try {
    const headers = new Headers(await csrfHeaders())
    headers.set('Content-Type', 'application/json')
    const response = await fetch(props.project ? `/api/v1/projects/${props.project.id}/profile` : '/api/v1/projects', {
      method: props.project ? 'PUT' : 'POST',
      headers,
      body: JSON.stringify({
        name: name.value, background: background.value, goal: goal.value,
        plannedStart: plannedStart.value || null, plannedEnd: plannedEnd.value || null,
      }),
    })
    if (!response.ok) throw new Error('无法保存项目')
    emit('saved', await response.json())
  } catch {
    error.value = '保存项目失败，请重试'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form @submit.prevent="save">
    <label>项目名称<input v-model="name" required maxlength="120" :disabled="busy"></label>
    <label v-if="!project?.sourceIdeaId">
      背景<textarea v-model="background" maxlength="10000" rows="2" :disabled="busy" />
    </label>
    <label>项目目标<textarea v-model="goal" maxlength="4000" rows="3" :disabled="busy" /></label>
    <div class="row">
      <label>计划开始<input v-model="plannedStart" type="date" :disabled="busy"></label>
      <label>计划完成<input v-model="plannedEnd" type="date" :disabled="busy"></label>
    </div>
    <p v-if="dateError" role="alert">计划开始日期应早于或等于计划完成日期</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="row">
      <button type="submit" :disabled="busy || !name.trim() || dateError">{{ project ? '保存档案' : '创建项目' }}</button>
      <button type="button" :disabled="busy" @click="emit('cancel')">取消</button>
    </div>
  </form>
</template>

<style scoped>
textarea { box-sizing: border-box; width: 100%; padding: .5rem; font: inherit; }
.row { display: flex; flex-wrap: wrap; gap: .75rem; }
</style>
