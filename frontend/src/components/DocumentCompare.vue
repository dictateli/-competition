<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { HeliuApi as api } from '../api';

const props = defineProps<{ files: { id?:string; name:string }[]; currentId?:string }>();
const emit = defineEmits(['close']);
const dialog = ref<HTMLDialogElement>();
const selected = ref<string[]>(props.currentId ? [props.currentId] : []);
const result = ref<{commonThemes:string[]; differences:string[]; documents:{name:string}[]}>();
const error = ref(''), busy = ref(false);
async function compare() {
  if (busy.value || selected.value.length < 2) return;
  busy.value=true; error.value=''; result.value=undefined;
  try {
    const query = new URLSearchParams();
    selected.value.forEach(id=>query.append('ids',id));
    result.value=await api.get('/documents/compare?'+query);
  } catch (e) { error.value=e instanceof Error ? e.message : '读取对比结果失败'; }
  finally { busy.value=false; }
}
onMounted(()=>dialog.value?.showModal());
</script>
<template>
  <dialog ref="dialog" class="result-dialog" aria-labelledby="compare-heading" @close="emit('close')">
    <header><h2 id="compare-heading">多文档对比</h2><button class="icon-button" aria-label="关闭对比" @click="dialog?.close()">×</button></header>
    <p>至少选择两份已上传的文档。</p>
    <fieldset :disabled="busy"><legend>选择文档</legend>
      <label v-for="f in files.filter(f=>f.id)" :key="f.id"><input type="checkbox" v-model="selected" :value="f.id" @change="result=undefined; error=''" />{{ f.name }}</label>
    </fieldset>
    <button class="btn primary" :disabled="busy || selected.length < 2" @click="compare">{{ busy ? '正在对比…' : '开始对比' }}</button>
    <p v-if="error" role="alert">{{ error }}</p>
    <section v-if="result" aria-live="polite"><h3>共同原文</h3><ul v-if="result.commonThemes.length"><li v-for="s in result.commonThemes" :key="s">{{ s }}</li></ul><p v-else>未找到各文档完全相同的句段。</p>
      <h3>差异摘录</h3><ul v-if="result.differences.length"><li v-for="(s,i) in result.differences" :key="i">{{ s }}</li></ul><p v-else>各文档的原文句段一致。</p></section>
  </dialog>
</template>