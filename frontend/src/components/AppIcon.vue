<template>
<svg :width="size" :height="size" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" :role="label ? 'img' : null" :aria-label="label || null" :aria-hidden="label ? null : 'true'" focusable="false"><title v-if="label">{{ label }}</title><path v-for="(d, i) in paths" :key="i" :d="d"></path></svg>
</template>

<script lang="ts">
import { defineComponent } from 'vue';

// 图标路径表：键为 name，值为一组 <path> 的 d 属性（24x24 描边风格）。
const paths: Record<string, string[]> = {
  alert: [
    'M21.73 18l-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z',
    'M12 9v4',
    'M12 17h.01'
  ],
  automation: [
    'M13 2 3 14h9l-1 8 10-12h-9l1-8z'
  ],
  bell: [
    'M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9',
    'M10.3 21a1.94 1.94 0 0 0 3.4 0'
  ],
  book: [
    'M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z',
    'M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z'
  ],
  calendar: [
    'M8 2v4',
    'M16 2v4',
    'M3 10h18',
    'M5 4h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z'
  ],
  check: ['M20 6 9 17l-5-5'],
  chevronDown: ['m6 9 6 6 6-6'],
  clock: [
    'M2 12a10 10 0 1 1 20 0a10 10 0 1 1-20 0z',
    'M12 6v6l4 2'
  ],
  file: [
    'M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7z',
    'M14 2v4a2 2 0 0 0 2 2h4'
  ],
  filter: ['M22 3H2l8 9.46V19l4 2v-8.54L22 3z'],
  folder: ['M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z'],
  home: [
    'm3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z',
    'M9 22V12h6v10'
  ],
  kanban: [
    'M6 5v11',
    'M12 5v6',
    'M18 5v14'
  ],
  link: [
    'M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71',
    'M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71'
  ],
  list: [
    'M8 6h13',
    'M8 12h13',
    'M8 18h13',
    'M3 6h.01',
    'M3 12h.01',
    'M3 18h.01'
  ],
  menu: [
    'M3 12h18',
    'M3 6h18',
    'M3 18h18'
  ],
  message: ['M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z'],
  mic: [
    'M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z',
    'M19 10v2a7 7 0 0 1-14 0v-2',
    'M12 19v3'
  ],
  more: [
    'M5 12h.01',
    'M12 12h.01',
    'M19 12h.01'
  ],
  network: [
    'M18 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z',
    'M6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z',
    'M18 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z',
    'm8.59 13.51 6.83 3.98',
    'M15.41 6.51l-6.82 3.98'
  ],
  panel: [
    'M3 3h18a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z',
    'M9 3v18'
  ],
  pen: ['M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z'],
  play: ['M6 3l14 9-14 9V3z'],
  plus: [
    'M12 5v14',
    'M5 12h14'
  ],
  search: [
    'M3 11a8 8 0 1 1 16 0a8 8 0 1 1-16 0z',
    'm21 21-4.35-4.35'
  ],
  send: [
    'm22 2-7 20-4-9-9-4Z',
    'M22 2 11 13'
  ],
  shield: ['M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1 1 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z'],
  spark: [
    'M9.937 15.5A2 2 0 0 0 8.5 14.063l-6.135-1.582a.5.5 0 0 1 0-.962L8.5 9.936A2 2 0 0 0 9.937 8.5l1.582-6.135a.5.5 0 0 1 .963 0L14.063 8.5A2 2 0 0 0 15.5 9.937l6.135 1.581a.5.5 0 0 1 0 .964L15.5 14.063a2 2 0 0 0-1.437 1.437l-1.582 6.135a.5.5 0 0 1-.963 0z',
    'M20 3v4',
    'M22 5h-4',
    'M4 17v2',
    'M5 18H3'
  ],
  target: [
    'M2 12a10 10 0 1 1 20 0a10 10 0 1 1-20 0z',
    'M6 12a6 6 0 1 1 12 0a6 6 0 1 1-12 0z',
    'M10 12a2 2 0 1 1 4 0a2 2 0 1 1-4 0z'
  ],
  trending: [
    'M23 6l-9.5 9.5-5-5L1 18',
    'M17 6h6v6'
  ],
  upload: [
    'M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4',
    'M17 8l-5-5-5 5',
    'M12 3v12'
  ],
  users: [
    'M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2',
    'M23 21v-2a4 4 0 0 0-3-3.87',
    'M16 3.13a4 4 0 0 1 0 7.75',
    'M5 9a4 4 0 1 1 8 0a4 4 0 1 1-8 0z'
  ],
  video: [
    'M23 7l-7 5 7 5V7z',
    'M1 5h13a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H1a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z'
  ],
  wand: [
    'M15 4V2',
    'M15 16v-2',
    'M8 9h2',
    'M20 9h2',
    'M17.8 11.8 19 13',
    'M17.8 6.2 19 5',
    'M3 21l9-9'
  ],
  workflow: [
    'M5 3h4a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z',
    'M7 11v4a2 2 0 0 0 2 2h4',
    'M15 13h4a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2h-4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2z'
  ],
  x: [
    'M18 6 6 18',
    'm6 6 12 12'
  ]
};

export default defineComponent({
  name: 'AppIcon',
  props: {
    name: { type: String, default: 'spark' },
    size: { type: [Number, String], default: 18 },
    label: { type: String, default: '' }
  },
  computed: {
    paths: function (): string[] {
      return paths[this.name] || paths.spark;
    }
  }
});
</script>
