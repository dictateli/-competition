<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { HeliuApi as api } from '../api';
const props = defineProps<{source: {id?:string; sourceId?:string; type?:string; sourceName?:string; title?:string; quote?:string; startMs?:number; location?:string}}>();
const emit = defineEmits(['close']);
const dialog = ref<HTMLDialogElement>(), player = ref<HTMLAudioElement>();
const data = ref<any>(), error = ref(''), audioError = ref(''), audioUrl = ref(''), hasRecording = ref(false);
let closed = false;
const id = encodeURIComponent(props.source.sourceId || props.source.id || '');
const kind = ref(props.source.type || '');
const text = computed(() => data.value?.extractedText || '');
const offset = computed(() => props.source.quote ? text.value.indexOf(props.source.quote) : -1);
async function play(time:number) {
  try {
    if (!audioUrl.value) {
      const blob = await api.download('/meetings/'+id+'/recording');
      if (closed) return;
      audioUrl.value = URL.createObjectURL(blob);
      await nextTick();
    }
    player.value!.currentTime = time / 1000;
    await player.value!.play();
  } catch { audioError.value = '暂时无法播放原声'; }
}
onMounted(async () => {
  dialog.value?.showModal();
  try {
    if (!kind.value) {
      const hits = await api.get('/search?q='+encodeURIComponent(props.source.sourceName || '')+'&limit=50');
      kind.value = hits.items.find((item:any)=>item.id === (props.source.sourceId || props.source.id))?.type;
    }
    const routes:Record<string,string> = {DOCUMENT:'/documents/'+id, TASK:'/tasks/'+id, MEETING:'/meetings/'+id+'/minutes', PROJECT:'/projects/'+id, WORKFLOW:'/workflows/'+id};
    if (!id || !routes[kind.value]) throw Error('未找到引用来源');
    data.value = await api.get(routes[kind.value]);
    await nextTick();
    dialog.value?.querySelector('mark')?.scrollIntoView({block:'nearest'});
    if (kind.value === 'MEETING') hasRecording.value = (await api.get('/meetings/'+id+'/recording/status')).available;
  } catch (e) { error.value = e instanceof Error ? e.message : '无法读取来源'; }
});
onBeforeUnmount(()=>{ closed=true; if(audioUrl.value) URL.revokeObjectURL(audioUrl.value); });
</script>
<template>
  <dialog ref="dialog" class="source-dialog" aria-labelledby="source-heading" @close="emit('close')">
    <header><h2 id="source-heading">{{ data?.name || data?.title || source.sourceName || source.title || '引用来源' }}</h2><button class="icon-button" autofocus aria-label="关闭来源" @click="dialog?.close()">×</button></header>
    <p v-if="error" role="alert">{{ error }}</p><p v-else-if="!data">正在读取来源…</p>
    <section v-else-if="kind==='DOCUMENT'">
      <p class="muted">{{ source.location || '原文' }}</p>
      <p v-if="source.quote && offset < 0">此引用与当前文档版本不匹配。</p>
      <div class="source-content" v-if="offset>=0">{{ text.slice(0,offset) }}<mark>{{ source.quote }}</mark>{{ text.slice(offset+(source.quote?.length || 0)) }}</div>
      <div v-else class="source-content">{{ text || '当前文档没有可显示的正文' }}</div>
    </section>
    <section v-else-if="kind==='MEETING'"><p>{{ data.summary }}</p><div v-for="(row,i) in data.transcript" :key="i" class="source-row">
      <button v-if="hasRecording" class="btn sm" @click="play(row.startMs)">回听 {{ Math.floor(row.startMs/60000) }}:{{ String(Math.floor(row.startMs/1000)%60).padStart(2,'0') }}</button>
      <strong>{{ row.speaker }}</strong> <mark v-if="row.startMs===source.startMs">{{ row.content }}</mark><span v-else>{{ row.content }}</span></div>
      <audio v-if="audioUrl" ref="player" controls :src="audioUrl"></audio><p v-if="audioError">{{ audioError }}</p></section>
    <section v-else><p class="source-content">{{ data.description || data.prompt }}</p><p v-if="data.owner">负责人　{{ data.owner }}</p><p v-if="data.status">状态　{{ data.status }}</p><p v-if="data.dueDate">截止日期　{{ data.dueDate }}</p><p v-if="data.triggerType">触发方式　{{ data.triggerType }}</p></section>
  </dialog>
</template>
<style scoped>
.source-dialog { width:min(680px,94vw); max-height:80dvh; border:1px solid #dedbd4; border-radius:12px; padding:24px; color:#273347; overflow:auto; }
.source-dialog::backdrop { background:#19243355; }
header { display:flex; align-items:center; justify-content:space-between; gap:16px; } h2 { margin:0; font-size:20px; }
.source-content { white-space:pre-wrap; overflow-wrap:anywhere; line-height:1.85; }
.source-row { padding:9px 0; border-bottom:1px solid #edeae1; }
mark { background:#fff0af; } audio { margin-top:12px; width:100%; }
</style>