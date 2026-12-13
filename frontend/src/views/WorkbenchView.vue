<script setup lang="ts">
import { ref } from 'vue';

defineOptions({ inheritAttrs: false });
const props = defineProps<{ workspaceName: string; apiReady: boolean; chatBusy?: boolean }>();
const emit = defineEmits<{
  (event: 'send-command', text: string): void;
  (event: 'open-modal', type: 'upload'): void;
}>();
const command = ref('');
const detailed = ref(false);
const suggestions = [
  { label: '生成项目周报', icon: 'file', prompt: '总结本周项目进展、风险与下周计划，生成项目周报。' },
  { label: '整理会议待办', icon: 'list', prompt: '整理今天会议中的待办事项，列出负责人和截止时间。' },
  { label: '检查项目风险', icon: 'target', prompt: '检查当前项目里程碑是否存在延期风险。' }
];

function submit(text = command.value) {
  const prompt = text.trim();
  if (!prompt || props.chatBusy) return;
  emit('send-command', detailed.value ? prompt + '\n请详细分析，列出依据和可执行的下一步。' : prompt);
  command.value = '';
}

function onEnter(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault();
    submit();
  }
}
</script>

<template>
  <main class="workbench">
    <div class="workbench-body">
      <div class="workbench-intro">
        <div class="planet-mark" aria-hidden="true"><i></i><b></b></div>
        <h1>连接工作 汇聚灵感</h1>
        <p>连接会议、文档与项目，让每一个想法都有下一步</p>
      </div>
      <form class="workbench-composer" @submit.prevent="submit()">
        <textarea v-model="command" aria-label="输入工作问题" placeholder="描述一个工作问题，或者直接粘贴一段会议记录……" @keydown="onEnter"></textarea>
        <div class="composer-tools">
          <button type="button" class="composer-upload" title="导入文档" aria-label="导入文档" @click="emit('open-modal', 'upload')"><app-icon name="plus" :size="18" /></button>
          <div class="composer-modes" role="group" aria-label="回答方式">
            <button type="button" :aria-pressed="!detailed" @click="detailed = false">常规</button>
            <button type="button" :aria-pressed="detailed" @click="detailed = true">详细</button>
          </div>
          <span class="composer-assistant"><app-icon name="spark" :size="13" /> Copilot</span>
          <button type="submit" class="composer-send" :disabled="chatBusy || !command.trim()" aria-label="发送问题" title="发送问题"><span aria-hidden="true">↑</span></button>
        </div>
      </form>
      <div class="workbench-suggestions" aria-label="快捷提问">
        <button v-for="item in suggestions" :key="item.label" type="button" :disabled="chatBusy" @click="submit(item.prompt)"><app-icon :name="item.icon" :size="15" />{{ item.label }}</button>
      </div>
    </div>
    <footer class="workbench-footer">{{ workspaceName }}<span aria-hidden="true">·</span>{{ apiReady ? '已连接工作空间' : '离线演示数据' }}</footer>
  </main>
</template>

<style scoped>
.workbench {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 0 clamp(20px, 4vw, 80px);
  color: #192332;
}
.workbench-body { width: min(100%, 968px); margin-top: max(38px, calc(19.5svh - var(--topbar))); }
.workbench-intro { text-align: center; }
.planet-mark { width: 52px; height: 36px; margin: 0 auto; position: relative; color: #192332; }
.planet-mark i { position: absolute; width: 30px; height: 30px; left: 11px; top: 3px; border-radius: 50%; background: currentColor; }
.planet-mark b { position: absolute; width: 47px; height: 12px; left: 2px; top: 12px; transform: rotate(-25deg); border: 3px solid; border-top-color: transparent; border-radius: 50%; box-shadow: 0 2px 0 var(--paper); }
.planet-mark::before, .planet-mark::after { content: '✦'; position: absolute; line-height: 1; }
.planet-mark::before { left: 0; top: 6px; font-size: 11px; }
.planet-mark::after { right: 0; top: 17px; font-size: 8px; }
.workbench-intro h1 { margin: 23px 0 0; font: 600 clamp(35px, 3.25vw, 50px)/1.32 'Songti SC', 'Noto Serif CJK SC', SimSun, serif; letter-spacing: .07em; }
.workbench-intro p { margin: 22px 0 0; color: #647083; font-size: clamp(14px, 1.3vw, 18px); line-height: 1.65; }
.workbench-composer { margin-top: clamp(38px, 7vh, 64px); background: white; border: 1px solid #e4e0d8; border-radius: 10px; box-shadow: 0 2px 8px #4135240c, 0 1px 3px #4135240a; padding: 20px 24px 17px; }
.workbench-composer:focus-within { border-color: #a3b6d4; }
.workbench-composer textarea { display: block; resize: none; width: 100%; height: 98px; padding: 2px 0; background: transparent; color: #273347; border: 0; outline: none; font-size: 16px; line-height: 1.6; }
.workbench-composer textarea::placeholder { color: #8893a4; }
.composer-tools, .composer-assistant, .workbench-suggestions, .workbench-suggestions button { display: flex; align-items: center; }
.composer-tools { gap: 10px; }
.composer-tools button, .workbench-suggestions button { cursor: pointer; }
.composer-upload, .composer-send { display: grid; place-items: center; width: 35px; height: 36px; border: none; border-radius: 7px; }
.composer-upload { color: #364254; background: transparent; }
.composer-upload:hover { background: #f4f3ee; }
.composer-modes { display: flex; gap: 1px; padding: 2px; border: 1px solid #e5e0d7; border-radius: 5px; }
.composer-modes button { border: 0; padding: 3px 9px; border-radius: 3px; color: #727d90; background: transparent; font-size: 12px; }
.composer-modes button[aria-pressed="true"] { background: #f4f2eb; color: #202b3a; font-weight: 600; }
.composer-assistant { margin: 0 10px 0 auto; gap: 7px; font: 12px ui-monospace, Consolas, monospace; }
.composer-send { background: #244da6; color: white; font-size: 20px; }
.composer-send:disabled { color: #afb6c0; background: #efede7; cursor: default; }
.workbench-suggestions { margin-top: 32px; justify-content: center; flex-wrap: wrap; gap: 8px; }
.workbench-suggestions button { gap: 7px; border-radius: 99px; border: 1px solid #e6e0d4; color: #49566a; background: #f7f5ed; padding: 7px 13px; }
.workbench-suggestions svg { color: #2757a9; }
.workbench-suggestions button:hover { background: white; border-color: #b4c1d4; }
.workbench-footer { display: flex; align-items: center; gap: 8px; justify-content: center; margin-top: auto; padding: 36px 0 14px; color: #748097; font-size: 12px; }
@media (max-width: 760px) {
  .workbench { padding: 0 16px; }
  .workbench-body { margin-top: max(36px, 9svh); }
  .workbench-intro h1 { font-size: clamp(27px, 7vw, 38px); }
  .workbench-intro p { margin-top: 15px; }
  .workbench-composer { padding: 16px; }
  .workbench-suggestions { margin-top: 20px; gap: 6px; }
  .workbench-suggestions button { padding: 6px 9px; font-size: 12px; }
}
</style>
