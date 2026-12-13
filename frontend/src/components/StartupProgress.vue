<template>
  <div class="startup-progress" role="status" aria-live="polite">
    <div class="startup-stage">{{ label }}</div>
    <div class="startup-value">正在启动 {{ percent }}%</div>
    <progress :value="percent" max="100" aria-label="启动进度"></progress>
  </div>
</template>

<script setup lang="ts">
defineProps<{ percent: number; label: string }>();
</script>

<style scoped>
.startup-progress { width: 100%; margin-top: 16px; text-align: left; color: inherit; }
.startup-stage { font-size: 13px; opacity: .85; }
.startup-value { margin: 4px 0 8px; font-size: 16px; font-weight: 600; font-variant-numeric: tabular-nums; }
progress { display: block; width: 100%; height: 6px; border: 0; appearance: none; }
progress::-webkit-progress-bar { background: #81988b44; border-radius: 8px; }
progress::-webkit-progress-value { background: #90b6a2; border-radius: 8px; }
</style>
