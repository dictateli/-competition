<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { HeliuApi as api } from '../api';

const props = defineProps<{ projectId?: string }>();
const emit = defineEmits(['close']);
const dialog = ref<HTMLDialogElement>();
type Task = { title: string; owner: string; status: string; dueDate?: string; riskScore: number };
const project = ref<{name: string; owner: string}>();
const tasks = ref<Task[]>([]);
const generated = ref<Date>();
const busy = ref(false), error = ref('');
const status: Record<string,string> = { TODO:'待处理', DOING:'进行中', BLOCKED:'受阻', DONE:'已完成' };
const report = computed(() => {
  if (!project.value || !generated.value) return '';
  const today = generated.value.toLocaleDateString('sv-SE');
  const done = tasks.value.filter(t => t.status === 'DONE').length;
  const overdue = tasks.value.filter(t => t.status !== 'DONE' && t.dueDate && t.dueDate < today);
  const atRisk = tasks.value.filter(t => t.status !== 'DONE' && (t.status === 'BLOCKED' || t.riskScore >= 60));
  const describe = (t:Task) => '• '+t.title+'　'+(status[t.status] || t.status)+'　'+(t.owner || '待分配')+'　'+(t.dueDate || '未设截止日期');
  return [
    project.value.name+' · 项目进展报告',
    '生成时间　'+generated.value.toLocaleString('zh-CN'),
    '项目负责人　'+(project.value.owner || '待分配'),
    '', '进度概览',
    '任务总数 '+tasks.value.length+'　已完成 '+done+'　未完成 '+(tasks.value.length-done),
    '', '逾期未完成（'+overdue.length+'）', ...(overdue.length ? overdue.map(describe) : ['暂无']),
    '', '受阻或高风险（'+atRisk.length+'）', ...(atRisk.length ? atRisk.map(describe) : ['暂无']),
    '', '任务明细', ...(tasks.value.length ? tasks.value.map(describe) : ['暂无任务'])
  ].join('\n');
});
async function load() {
  busy.value = true; error.value = '';
  try {
    if (!props.projectId) throw Error('当前没有已连接的项目，暂时无法生成报告');
    const route = '/projects/'+encodeURIComponent(props.projectId);
    const [p,t] = await Promise.all([api.get(route),api.get(route+'/tasks')]);
    project.value=p; tasks.value=t; generated.value=new Date();
  } catch (e) { error.value=e instanceof Error ? e.message : '读取项目数据失败'; }
  finally { busy.value=false; }
}
function download() {
  const url = URL.createObjectURL(new Blob(['\ufeff',report.value],{type:'text/plain;charset=utf-8'}));
  const link = document.createElement('a');
  link.href=url; link.download=(project.value?.name || '项目').replace(/[\\/:*?"<>|]/g,'_')+'-进展报告.txt'; link.click();
  window.setTimeout(()=>URL.revokeObjectURL(url),1000);
}
onMounted(()=>{dialog.value?.showModal(); void load();});
</script>
<template>
  <dialog ref="dialog" class="result-dialog" aria-labelledby="report-heading" @close="emit('close')">
    <header><h2 id="report-heading">项目进展报告</h2><button class="icon-button" aria-label="关闭报告" @click="dialog?.close()">×</button></header>
    <p v-if="busy" role="status">正在读取项目和任务…</p>
    <div v-else-if="error" role="alert"><p>{{ error }}</p><button class="btn" @click="load">重试</button></div>
    <template v-else><pre class="report-body">{{ report }}</pre><button class="btn primary" @click="download">下载报告</button></template>
  </dialog>
</template>