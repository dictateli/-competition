<script setup lang="ts">
import { onMounted, ref, watch } from 'vue';
import { HeliuApi } from '../api';
const props = defineProps<{tasks: any[]}>();
let requestId = 0;
const emit = defineEmits(['navigate','open-modal','send-command']);
const data = ref<any>(null), error = ref(''), loading = ref(false);
const command = ref('');
async function load() {
  const id = ++requestId;
  loading.value = true;
  error.value = '';
  try { const result = await HeliuApi.get('/dashboard'); if (id === requestId) data.value = result; }
  catch { if (id === requestId) error.value = '未能读取当前工作空间的统计'; }
  finally { if (id === requestId) loading.value = false; }
}
function ask() {
  if (command.value.trim()) { emit('send-command',command.value.trim()); command.value = ''; }
}
onMounted(load);
watch(() => props.tasks, load, {deep: true});
</script>
<template>
  <main class="page">
    <header class="page-head"><div><h1 class="page-title">工作概览</h1><p class="page-subtitle">当前工作空间的任务、会议与文档</p></div>
      <div class="head-actions"><button class="btn" @click="load" :disabled="loading">刷新</button><button class="btn" @click="emit('open-modal','upload')">导入文档</button><button class="btn primary" @click="emit('open-modal','new-task')">新建任务</button></div>
    </header>
    <p v-if="error" role="status">{{ error }}</p><p v-else-if="loading" role="status">正在读取概览…</p>
    <template v-if="data && !error">
      <div class="metrics-row"><div class="metric" v-for="[key,label] in [['tasks','全部任务'],['completedTasks','已完成'],['overdueTasks','逾期未完成']]" :key="key"><div class="metric-label">{{ label }}</div><div class="metric-value">{{ data.metrics[key] }}</div></div></div>
      <div class="dashboard-grid mt-16"><section class="card"><div class="card-head"><h2 class="card-title">优先关注的任务</h2><button class="card-link" @click="emit('navigate','projects')">项目看板 →</button></div>
        <p v-if="!data.focus.length">暂无待办任务</p><div class="focus-item" v-for="row in data.focus" :key="row.index"><div class="focus-main"><strong>{{ row.title }}</strong><div class="focus-meta">{{ row.reason }}</div></div><span>{{ row.time }}</span></div>
      </section><section class="card"><div class="card-head"><h2 class="card-title">最近会议 · {{ data.metrics.meetings }} 场</h2><button class="card-link" @click="emit('navigate','meetings')">查看会议 →</button></div>
        <p v-if="!data.schedule.length">暂无会议记录</p><div class="focus-item" v-for="(row,i) in data.schedule" :key="i"><strong>{{ row.title }}</strong><span class="focus-meta">{{ row.tag }}</span></div>
      </section><section class="card"><h2 class="card-title">工作空间资料</h2><div class="head-actions mt-16"><button class="btn" @click="emit('navigate','documents')">文档 · {{ data.metrics.documents }} 份</button><button class="btn" @click="emit('navigate','automation')">工作流 · {{ data.metrics.workflows }} 个</button></div></section>
      <section class="card"><h2 class="card-title">询问 Copilot</h2><form class="head-actions mt-16" @submit.prevent="ask"><input v-model="command" class="form-input" aria-label="输入工作问题" placeholder="询问项目风险或下一步行动" /><button class="btn" :disabled="!command.trim()">发送</button></form></section></div>
    </template>
  </main>
</template>