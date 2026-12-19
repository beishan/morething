<script setup lang="ts">
const paths = {
  home: 'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
  calendar: 'M3 5h18v16H3ZM7 3v4m10-4v4M3 10h18',
  plus: 'M4 12h16M12 4v16',
  next: 'M9 5l7 7-7 7',
  ideas: 'M9 18h6m-5 4h4M8 15c0-3-3-3-3-7a7 7 0 0 1 14 0c0 4-3 4-3 7Z',
  tasks: 'M5 3h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2V5q0-2 2-2Zm2 9 3 3 7-7',
  projects: 'M2 7V5q0-2 2-2h6l3 3h7q2 0 2 2v10q0 2-2 2H4q-2 0-2-2ZM2 10h20',
  manuals: 'M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1v14',
  stock: 'M5 5h14v14H5ZM9 9h6v6H9ZM9 2v3m6-3v3M9 19v3m6-3v3M2 9h3m-3 6h3m14-6h3m-3 6h3',
  resources: 'M4 3v18M9 3v18m5-17 6 16',
  user: 'M16 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM4 21a8 6 0 0 1 16 0',
  lock: 'M7 10V7a5 5 0 1 1 10 0v3M5 10h14q1 0 1 1v9q0 1-1 1H5q-1 0-1-1v-9q0-1 1-1ZM12 14v3',
  eye: 'M2 12Q12-4 22 12 12 28 2 12Zm13 0a3 3 0 1 1-6 0 3 3 0 1 1 6 0',
  hide: 'M3 3l18 18M9 5q8-1 13 7l-3 4M5 7l-3 5q6 10 15 6',
  refresh: 'M20 10a8 8 0 1 0-2 8M20 4v6h-6',
  arrow: 'M4 12h16m-6-6 6 6-6 6',
  exit: 'M10 4H4v16h6m-1-8h13m-5-5 5 5-5 5',
}
defineProps<{ name: keyof typeof paths }>()
</script>

<template>
  <svg aria-hidden="true" width="19" height="19" viewBox="0 0 24 24" fill="none"
    stroke="currentColor" stroke-width="1.75" stroke-linejoin="round" stroke-linecap="round">
    <path :d="paths[name]" />
  </svg>
</template>
