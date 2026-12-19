<script setup lang="ts">
import Glyph from './Glyph.vue'
defineProps<{
  icon: 'tasks' | 'projects' | 'stock' | 'manuals' | 'resources' | 'ideas'
  title: string
  subtitle: string
}>()
</script>

<template>
  <div class="module-heading">
    <span class="module-icon"><Glyph :name="icon" /></span>
    <div>
      <h2>{{ title }}</h2>
      <p>{{ subtitle }}</p>
    </div>
    <div v-if="$slots.default" class="module-tools"><slot /></div>
  </div>
</template>

<style scoped>
.module-heading {
  display: flex;
  gap: 16px;
  align-items: center;
  padding: 26px 28px;
  margin-bottom: 20px;
  color: white;
  background:
    repeating-linear-gradient(28deg, transparent 0 38px, #ffffff0c 38px 39px),
    repeating-linear-gradient(-28deg, transparent 0 38px, #ffffff0c 38px 39px),
    linear-gradient(115deg,#183bb8,#285cf6 55%,#4288ff);
  border-radius: 18px;
}
.module-heading h2 { font-size: 24px; line-height: 1.4; margin: 0; }
.module-heading p { font-size: 14px; color: #e1ebff; margin: 4px 0 0; }
.module-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 50px;
  height: 50px;
  background: #ffffff22;
  border: 1px solid #ffffff45;
  border-radius: 15px;
}
.module-icon svg { width: 26px; height: 26px; }
.module-tools { margin-left: auto; display: flex; flex-wrap: wrap; gap: 10px; }
.module-heading .module-tools :slotted(button) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  background: white;
  color: #1f4dd6;
  font-weight: 600;
  border: 1px solid white;
  padding: 9px 14px;
  box-shadow: 0 2px 5px #1647a524;
}
.module-heading .module-tools :slotted(button.secondary) {
  background: #ffffff15;
  border-color: #ffffff65;
  color: white;
}
@media(max-width: 1000px) {
  .module-heading { flex-wrap: wrap; padding: 18px; gap: 12px; }
  .module-heading h2 { font-size: 21px; }
  .module-heading p { font-size: 13px; }
  .module-icon { width: 42px; height: 42px; }
  .module-icon + div { flex: 1; }
  .module-tools { width: 100%; }
}
</style>
