<script setup lang="ts">
import { imagePath, type Block } from './richNote'
defineProps<{ blocks: Block[]; id?: string }>()
</script>

<template>
  <div class="note-view">
    <template v-for="(b,i) in blocks" :key="i">
      <figure v-if="b.type === 'image'">
        <a :href="b.preview || imagePath(id || '', b.fileId)" target="_blank" rel="noopener">
          <img loading="lazy" :src="b.preview || imagePath(id || '', b.fileId)" :alt="b.text || '笔记图片'">
        </a>
        <figcaption v-if="b.text">{{ b.text }}</figcaption>
      </figure>
      <div v-else-if="b.type === 'code'" class="source">
        <small v-if="b.language">{{ b.language }}</small><pre><code>{{ b.text }}</code></pre>
      </div>
      <div v-else-if="b.type === 'table'" class="scroll-table">
        <table><tbody><tr v-for="(row,r) in b.rows" :key="r">
          <component :is="r ? 'td' : 'th'" v-for="(cell,c) in row" :key="c">{{ cell }}</component>
        </tr></tbody></table>
      </div>
      <component v-else :is="b.type === 'heading' ? 'h4' : b.type === 'quote' ? 'blockquote' : 'p'">
        <span v-for="(run,j) in b.runs" :key="j" :style="{
          fontWeight: run.bold ? 'bold' : undefined, fontStyle: run.italic ? 'italic' : undefined,
          textDecoration: run.underline ? 'underline' : undefined,
        }">{{ run.text }}</span>
      </component>
    </template>
  </div>
</template>

<style scoped>
.note-view { min-width:0; line-height:1.75; overflow-wrap:anywhere; margin-block:12px }
.note-view :is(h4,p,blockquote,figure,.source,.scroll-table) { margin:10px 0; white-space:pre-wrap }
.note-view h4 { font-size:19px }
.note-view blockquote { padding:8px 14px; border-left:3px solid #78a3ff; background:#f4f8ff }
figure { text-align:center }
img { max-width:100%; max-height:540px; border-radius:8px }
figcaption { font-size:13px; color:var(--muted) }
.source { background:#16243b; color:#edf4ff; border-radius:10px; padding:14px }
.source small { color:#add0ff }
pre { white-space:pre; overflow:auto; margin:0; tab-size:2; font:14px/1.65 Consolas,monospace }
.scroll-table { overflow:auto }
table { border-collapse:collapse; width:100%; font-size:14px }
th,td { text-align:left; min-width:95px; border:1px solid #d4dded; padding:8px 12px }
th { background:#eef4ff; color:#294b93 }
</style>
