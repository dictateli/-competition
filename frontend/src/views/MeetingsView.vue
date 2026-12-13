<template>
<main class="page">
      <div class="page-head">
        <div>
          <div class="eyebrow">AI 会议 · 实时协作</div>
          <h1 class="page-title">会议不只是记录，<br />而是行动的起点。</h1>
          <p class="page-subtitle">语音识别、说话人分离、决策提取与任务分配在同一工作流中完成。每个结论都能回听原始片段。</p>
        </div>
        <div class="head-actions">
          <button class="btn" @click="$emit('navigate', 'knowledge')"><app-icon name="book"></app-icon>关联知识库</button>
          <button class="btn coral" @click="$emit('open-modal', 'meeting')"><app-icon name="video"></app-icon>开始新会议</button>
        </div>
      </div>

      <section class="meeting-hero">
        <div>
          <select v-if="meetings.length" aria-label="选择会议录音" class="btn" :value="selected" :disabled="busy || recording || !!pending" @change="selectMeeting(($event.target as HTMLSelectElement).value)">
            <option v-for="m in meetings" :key="m.id" :value="m.id">{{ m.title }}</option>
          </select>
          <h2>{{ title }}</h2>
          <p>原声来自本机麦克风或导入的会议录音。</p>
          <div class="head-actions mt-16">
            <button class="btn lime" :disabled="!available || busy" @click="playAt()"><app-icon name="play" />{{ playing ? '暂停回听' : available ? '回听原声' : '暂无原声' }}</button>
            <button class="btn subtle" @click="copyMinutes"><app-icon name="file" />复制纪要</button>
            <button class="btn" :class="{ coral: recording }" :disabled="busy || !!pending || !api.enabled()" @click="recording ? stopRecording() : startRecording()"><app-icon name="mic" />{{ recording ? '停止并保存 · ' + clock(elapsed * 1000) : '开始麦克风录音' }}</button>
            <button v-if="selected && !available && !recording && !pending" class="btn" :disabled="busy" @click="picker?.click()">导入已有原声</button>
            <button v-if="available && meetingStatus !== 'FINISHED' && (!transcript.length || transcript.every(r => ['我','待区分'].includes(r.name)))" class="btn" :disabled="busy || recording" @click="retryTranscript">按发言人转写原声</button>
            <input ref="picker" type="file" hidden accept=".webm,.ogg,.wav,.m4a,.mp4" @change="importAudio">
          </div>
          <audio v-if="audioUrl" ref="player" :src="audioUrl" controls preload="auto" class="mt-10" aria-label="会议原声" @timeupdate="updatePosition" @play="playing = true" @pause="playing = false" @ended="playing = false"></audio>
          <p v-if="message || busy" role="status">{{ busy ? '正在处理…' : message }}</p>
          <div v-if="pending && !busy" class="head-actions">
            <button class="btn" @click="saveRecording(pendingMeeting, pending)">重试保存</button>
            <button class="btn" @click="downloadPending">下载本地副本</button>
            <button class="btn" @click="pending = undefined; message = ''">取消重试</button>
          </div>
        </div>
        <div class="meeting-stats">
          <div v-if="demo" class="meeting-stat"><strong>6</strong><span>参与人</span></div>
          <div v-if="demo" class="meeting-stat"><strong>4</strong><span>关键决策</span></div>
          <div class="meeting-stat"><strong>{{ actions.length }}</strong><span>待办事项</span></div>
          <div v-if="demo" class="meeting-stat"><strong>3</strong><span>争议点</span></div>
        </div>
      </section>

      <div class="split-layout mt-16">
        <section class="card">
          <div class="card-head">
            <div><h2 class="card-title"><app-icon name="mic"></app-icon>会议内容与证据链</h2><p class="card-note">有原声时，点击发言可从该时间开始回听</p></div>
            <span class="badge gray">{{ recording ? "正在录音" : available ? "已有原声" : "文字记录" }}</span>
          </div>
          <div class="transcript">
            <div v-for="(row, index) in transcript" :key="index" class="transcript-row" :class="{ playing: playing && currentIndex === index }" :role="available ? 'button' : undefined" :tabindex="available ? 0 : undefined" @click="playAt(row.startMs / 1000)" @keydown.enter="playAt(row.startMs / 1000)">
              <div class="transcript-avatar">{{ row.name.slice(0,1) }}</div>
              <div><div class="transcript-name">{{ row.name }} <span class="transcript-time">{{ row.time }}</span><span v-if="available" class="transcript-play">{{ playing && currentIndex === index ? '播放中' : '点击回听' }}</span></div><div class="transcript-text">{{ row.text }}</div></div>
            </div>
          </div>
          <div class="empty-line"></div>
          <div v-if="summary || demo" class="generated-note">
            <h4><app-icon name="spark" :size="14"></app-icon> AI 提取的关键决策</h4>
            <p>{{ summary || '数据导出能力进入第二阶段候选范围；周一前完成技术方案与资源影响评估后最终确认。' }}</p>
          </div>
        </section>

        <div class="stack">
          <section class="card tint-lime">
            <div class="insight-header"><h3>会后行动</h3><span>{{ actions.length }} 项 · 已关联 {{ linkedCount }} 项</span></div>
            <label v-for="item in actions" :key="item.id" class="insight-row">
              <input v-if="item.projectTaskId" type="checkbox" :aria-label="item.title" checked disabled />
              <input v-else type="checkbox" :aria-label="item.title" v-model="checked" :value="item.id" :disabled="busy" />
              <span><strong class="insight-text">{{ item.title }}</strong>
                <span class="insight-owner">{{ item.owner || '待分配' }} · {{ item.dueDate || '待定' }}{{ item.projectTaskId ? ' · 已关联' : '' }}</span></span>
            </label>
            <p v-if="!busy && !actions.length">本场会议暂无行动项。</p>
            <button v-if="selected && !actions.length && transcript.length && !recording && meetingStatus !== 'FINISHED'" class="btn lime sm" :disabled="busy" @click="finishMeeting">生成纪要与行动项</button>
            <button v-if="linkedCount" class="btn lime sm mt-10" :disabled="busy" @click="viewLinked">查看已关联的 {{ linkedCount }} 个任务</button>
            <button v-if="actions.length > linkedCount" class="btn sm mt-10" :disabled="busy || !checked.length" @click="writeChecked">写入选中的 {{ checked.length }} 项</button>
            <p v-if="conversionMessage" role="status">{{ conversionMessage }}</p>
          </section>
          <section v-if="demo" class="card">
            <div class="card-head"><div><h2 class="card-title"><app-icon name="message"></app-icon>AI 会中追问</h2><p class="card-note">基于当前发言与历史资料</p></div></div>
            <div class="qa-card"><div class="qa-q">这个需求为什么被提升优先级？</div><div class="qa-a">近 30 天客户访谈中 5/7 家明确提及，且与续约意愿呈正相关。</div><div class="qa-source">来源：客户访谈记录 · 09/12</div></div>
            <div class="qa-card"><div class="qa-q">如进入本迭代，最大风险是什么？</div><div class="qa-a">设计资源冲突。影响 3 个下游任务，关键路径可能延迟 3 天。</div><div class="qa-source">来源：项目排期 · 实时计算</div></div>
          </section>
        </div>
      </div>
    </main>
</template>
<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { HeliuApi as api } from '../api';

const props = defineProps<{ meetingId?: string; projectId?: string }>();
const emit = defineEmits(['navigate', 'open-modal', 'tasks-written', 'open-linked-tasks', 'meeting-created', 'toast']);
type Row = {name: string; time: string; text: string; startMs: number};
type Meeting = {id: string; title: string; status: string};
const meetings = ref<Meeting[]>([]);
const selected = ref('');
const demoTitle = '星海计划 · 第二阶段需求评审';
const demoRows: Row[] = [
        { name: '周可', startMs: 12000, time: '00:12', text: '第二阶段的核心目标仍然是提升客户留存。我们希望把数据导出能力放进这次迭代。' },
        { name: '陈默', startMs: 41000, time: '00:41', text: '如果数据导出必须进入本迭代，设计资源会成为关键路径，现有排期预计增加 3 天。' },
        { name: '林然', startMs: 78000, time: '01:18', text: '先确认这是高优先级客户的共性需求还是单点需求。周一前给出影响范围和替代方案。' },
        { name: '李慧', startMs: 125000, time: '02:05', text: '客户访谈中 7 家里有 5 家提到了数据导出，可以认为是高优先级普遍需求。' }
      ];
const transcript = ref<Row[]>(demoRows);
const title = computed(() => meetings.value.find(m => m.id === selected.value)?.title || demoTitle);
type Action = {id:string; title:string; owner:string; dueDate?:string; projectTaskId?:string};
const actions = ref<Action[]>([]);
const checked = ref<string[]>([]);
const linkedCount = computed(() => actions.value.filter(item => item.projectTaskId).length);
const meetingStatus = computed(() => meetings.value.find(m => m.id === selected.value)?.status);
const conversionMessage = ref('');
function clearActions() {
  actions.value = [];
  checked.value = [];
  conversionMessage.value = '';
}
async function finishMeeting() {
  if (busy.value || !selected.value) return;
  const id = selected.value;
  busy.value = true;
  try {
    const result = await api.post(endpoint(id) + '/finish', {});
    if (closed || selected.value !== id) return;
    actions.value = result.actionItems;
    checked.value = [];
    summary.value = result.summary;
    const meeting = meetings.value.find(m => m.id === id);
    if (meeting) meeting.status = result.status;
  } catch (error) { fail(error); }
  finally { busy.value = false; }
}
async function writeChecked() {
  if (busy.value || !checked.value.length) return;
  const id = selected.value;
  busy.value = true;
  try {
    const result = await api.post(endpoint(id) + '/actions/convert-selected', {
      projectId:props.projectId, actionIds:[...checked.value]
    });
    if (closed || selected.value !== id) return;
    actions.value = result.actionItems;
    checked.value = [];
    conversionMessage.value = result.alreadyLinkedCount + ' 项已关联，本次新增 ' + result.createdCount + ' 项';
    emit('toast', conversionMessage.value);
    emit('tasks-written');
  } catch (error) { fail(error); }
  finally { busy.value = false; }
}
async function viewLinked() {
  if (busy.value) return;
  const id = selected.value;
  busy.value = true;
  try {
    const tasks = await api.get(endpoint(id) + '/linked-tasks');
    if (closed || selected.value !== id) return;
    emit('open-linked-tasks', tasks);
    emit('toast', tasks.length + ' 项已关联，本次新增 0 项');
  } catch (error) { fail(error); }
  finally { busy.value = false; }
}
const demo = computed(() => title.value === demoTitle);
const summary = ref('');
const available = ref(false);
const busy = ref(false);
const recording = ref(false);
const playing = ref(false);
const elapsed = ref(0);
const message = ref('');
const audioUrl = ref('');
const player = ref<HTMLAudioElement>();
const picker = ref<HTMLInputElement>();
const pending = ref<Blob>();
const currentIndex = ref(-1);
let pendingMeeting = '';
let recorder: MediaRecorder | undefined;
let recognition: any;
let timer: number;
let startTime = 0;
let version = 0;
let closed = false;
let segmentWrites = Promise.resolve();
let segmentFailed = false;
const limit = 50 * 1024 * 1024;
const endpoint = (id: string) => '/meetings/' + encodeURIComponent(id);
const clock = (ms: number) => {
  const seconds = Math.floor(ms / 1000);
  return String(Math.floor(seconds / 60)).padStart(2, '0') + ':' + String(seconds % 60).padStart(2, '0');
};
function fail(error: unknown) {
  message.value = error instanceof Error ? error.message : '操作失败，请重试';
  if (!closed) emit('toast', message.value);
}
function clearAudio() {
  player.value?.pause();
  if (audioUrl.value) URL.revokeObjectURL(audioUrl.value);
  audioUrl.value = '';
  currentIndex.value = -1;
  playing.value = false;
}
async function selectMeeting(id: string) {
  const call = ++version;
  clearAudio();
  selected.value = id;
  clearActions();
  available.value = false;
  summary.value = '';
  transcript.value = id ? [] : demoRows;
  message.value = '';
  emit('meeting-created', id);
  if (!id) return;
  busy.value = true;
  try {
    const [minutes, status] = await Promise.all([api.get(endpoint(id) + '/minutes'), api.get(endpoint(id) + '/recording/status')]);
    if (call !== version || closed) return;
    available.value = status.available;
    actions.value = minutes.actionItems;
    checked.value = [];
    summary.value = minutes.summary || '';
    transcript.value = minutes.transcript.map(s => ({name:s.speaker, text:s.content, startMs:s.startMs, time:clock(s.startMs)}));
    sessionStorage.setItem('heliu_recording_meeting', id);
  } catch (error) { if (call === version) fail(error); }
  finally { if (call === version) busy.value = false; }
}
async function loadMeetings(id?: string) {
  if (!api.enabled()) return;
  try {
    meetings.value = await api.get('/meetings');
    if (closed || recording.value || pending.value) return;
    const preferred = id || sessionStorage.getItem('heliu_recording_meeting');
    const next = meetings.value.find(m => m.id === preferred) || meetings.value.find(m => m.title === demoTitle) || meetings.value[0];
    if (next) await selectMeeting(next.id);
  } catch (error) { fail(error); }
}
onMounted(() => loadMeetings(props.meetingId));
watch(() => props.meetingId, id => {
  if (id && id !== selected.value && !recording.value && !pending.value) void loadMeetings(id);
});
async function playAt(seconds?: number) {
  if (!available.value || busy.value) return;
  if (playing.value && seconds === undefined) { player.value?.pause(); return; }
  const id = selected.value;
  busy.value = true;
  try {
    if (!audioUrl.value) {
      const blob = await api.download(endpoint(id) + '/recording');
      if (closed || selected.value !== id) return;
      audioUrl.value = URL.createObjectURL(blob);
      await nextTick();
    }
    const audio = player.value;
    if (!audio) return;
    if (audio.readyState < 1) await new Promise<void>((resolve, reject) => {
      const ready = () => { cleanup(); resolve(); };
      const failed = () => { cleanup(); reject(new Error('浏览器无法解码这份录音')); };
      const cleanup = () => { audio.removeEventListener('loadedmetadata', ready); audio.removeEventListener('error', failed); };
      audio.addEventListener('loadedmetadata', ready);
      audio.addEventListener('error', failed);
      if (audio.error) failed();
    });
    if (seconds !== undefined) {
      if (Number.isFinite(audio.duration) && seconds >= audio.duration) throw new Error('该发言时间超出录音长度');
      audio.currentTime = seconds;
    }
    await audio.play();
  } catch (error) { fail(error); }
  finally { busy.value = false; }
}
function updatePosition() {
  const ms = (player.value?.currentTime || 0) * 1000;
  currentIndex.value = transcript.value.reduce((last, row, i) => row.startMs <= ms ? i : last, -1);
}
async function saveRecording(id: string, blob: Blob) {
  pending.value = blob;
  pendingMeeting = id;
  busy.value = true;
  try {
    const form = new FormData();
    form.append('file', blob, 'meeting-audio');
    await api.upload(endpoint(id) + '/recording', form);
    pending.value = undefined;
    if (selected.value === id) available.value = true;
    if (!closed && selected.value === id && meetingStatus.value !== 'FINISHED' &&
        transcript.value.every(row => ['我','待区分'].includes(row.name))) {
      await transcribeRecording(id, blob);
      return;
    }
    message.value = segmentFailed ? '原声已保存，部分转写未同步' : '原声已保存';
  } catch (error) { fail(error); }
  finally { busy.value = false; }
}
async function transcribeRecording(id: string, blob: Blob) {
  message.value = '原声已保存，正在本机识别普通话并区分发言人…';
  const context = new AudioContext({sampleRate:16000});
  let buffer: AudioBuffer;
  try { buffer = await context.decodeAudioData(await blob.arrayBuffer()); }
  finally { await context.close(); }
  if (buffer.duration > 7200) throw Error('单次转写支持两小时内的录音，原声已保存');
  const pcm = new Int16Array(buffer.length);
  const channels = Array.from({length:buffer.numberOfChannels}, (_, i) => buffer.getChannelData(i));
  for (let i = 0; i < pcm.length; i++) {
    let value = 0;
    for (const channel of channels) value += channel[i];
    pcm[i] = Math.round(Math.max(-1, Math.min(1, value / channels.length)) * 32767);
  }
  const rows = await api.postPcm(endpoint(id) + '/recording/transcript', new Blob([pcm.buffer]));
  if (id !== selected.value || closed) return;
  transcript.value = rows.map(row => ({name:row.speaker, text:row.content, startMs:row.startMs, time:clock(row.startMs)}));
  message.value = '已按发言片段保存转写，可点击回听核对';
}
async function retryTranscript() {
  const id = selected.value;
  busy.value = true;
  try { await transcribeRecording(id, await api.download(endpoint(id)+'/recording')); }
  catch (error) { fail(error); }
  finally { busy.value = false; }
}
function importAudio(e: Event) {
  const input = e.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  if (file.size > limit || !file.size) { fail(new Error('请选择 50 MB 以内的非空录音')); return; }
  void saveRecording(selected.value, file);
}
function downloadPending() {
  if (!pending.value) return;
  const url = URL.createObjectURL(pending.value);
  const link = document.createElement('a');
  link.href = url;
  const type = pending.value.type;
  link.download = pending.value instanceof File ? pending.value.name : '会议原声.' + (type.includes('mp4') ? 'm4a' : type.includes('ogg') ? 'ogg' : 'webm');
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1500);
}
function transcribe(id: string) {
  const Speech = (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition;
  if (!Speech) { message.value = '正在录制本机麦克风，本浏览器未提供实时转写'; return; }
  const speech = recognition = new Speech();
  speech.lang = 'zh-CN';
  speech.continuous = true;
  let speechStart = 0;
  speech.onspeechstart = () => { speechStart = Date.now() - startTime; };
  speech.onresult = event => {
    for (let i = event.resultIndex; i < event.results.length; i++) {
      if (!recording.value || closed || !event.results[i].isFinal) continue;
      const text = event.results[i][0].transcript.trim();
      if (!text) continue;
      const end = Date.now() - startTime;
      const start = Math.min(speechStart, end);
      speechStart = end;
      transcript.value.push({name:'待区分', text, startMs:start, time:clock(start)});
      segmentWrites = segmentWrites.then(() => api.post(endpoint(id) + '/segments', {
        speaker:'待区分', content:text, startMs:start, endMs:end, confidence:event.results[i][0].confidence || 0
      })).catch(() => { segmentFailed = true; message.value = '部分转写未同步，原声仍在录制'; });
    }
  };
  speech.onerror = () => { message.value = '实时转写暂不可用，原声仍在录制'; };
  speech.onend = () => {
    if (recording.value && recognition === speech && !closed) {
      try { speech.start(); } catch { message.value = '实时转写已结束，原声仍在录制'; }
    }
  };
  try { speech.start(); } catch { message.value = '实时转写暂不可用，原声仍在录制'; }
}
function stopRecording() {
  if (!recorder || recorder.state === 'inactive') return;
  recording.value = false;
  busy.value = true;
  window.clearInterval(timer);
  try { recognition?.stop(); } catch { /* already stopped */ }
  recognition = undefined;
  recorder.stop();
}
async function startRecording() {
  if (busy.value || pending.value) return;
  if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
    fail(new Error('当前浏览器不能录音，可导入已有原声')); return;
  }
  busy.value = true;
  let stream: MediaStream | undefined;
  try {
    stream = await navigator.mediaDevices.getUserMedia({audio:true});
    if (closed) { stream.getTracks().forEach(t => t.stop()); return; }
    const mimeType = ['audio/webm;codecs=opus','audio/mp4','audio/ogg;codecs=opus'].find(t => MediaRecorder.isTypeSupported(t));
    const capture = new MediaRecorder(stream, { ...(mimeType ? {mimeType} : {}), audioBitsPerSecond:64000 });
    let id = selected.value;
    const current = meetings.value.find(m => m.id === id);
    if (!current || available.value || transcript.value.length || current.status === 'FINISHED') {
      const meeting = await api.post('/meetings', {title:'录音会议 · ' + new Date().toLocaleString('zh-CN')});
      if (closed) { stream.getTracks().forEach(t => t.stop()); return; }
      meetings.value.unshift(meeting);
      id = meeting.id;
      selected.value = id;
      clearActions();
      emit('meeting-created', id);
      sessionStorage.setItem('heliu_recording_meeting', id);
      clearAudio();
      available.value = false;
      transcript.value = [];
      summary.value = '';
    }
    const parts: Blob[] = [];
    let bytes = 0;
    recorder = capture;
    capture.ondataavailable = e => {
      if (e.data.size) { parts.push(e.data); bytes += e.data.size; }
      if (bytes >= limit - 1024 * 1024 && capture.state === 'recording') stopRecording();
    };
    capture.onstop = async () => {
      stream.getTracks().forEach(t => t.stop());
      window.clearInterval(timer);
      recording.value = false;
      recorder = undefined;
      const blob = new Blob(parts, {type:capture.mimeType});
      await segmentWrites;
      if (blob.size) await saveRecording(id, blob);
      else { busy.value = false; fail(new Error('本次未采集到音频')); }
    };
    capture.onerror = () => { fail(new Error('麦克风录制中断')); stopRecording(); };
    startTime = Date.now();
    elapsed.value = 0;
    segmentFailed = false;
    capture.start(1000);
    recording.value = true;
    timer = window.setInterval(() => { elapsed.value = Math.floor((Date.now() - startTime) / 1000); }, 500);
    message.value = '正在录制本机麦克风';
    transcribe(id);
  } catch (error) {
    stream?.getTracks().forEach(t => t.stop());
    const denied = error instanceof DOMException && error.name === 'NotAllowedError';
    fail(denied ? new Error('麦克风访问被拒绝，请检查浏览器和系统的麦克风权限。') : error);
  } finally { busy.value = false; }
}
async function copyMinutes() {
  try { await navigator.clipboard.writeText(title.value + '\n\n' + transcript.value.map(row => row.name + '（' + row.time + '）：' + row.text).join('\n')); emit('toast','会议纪要已复制到剪贴板'); }
  catch { fail(new Error('复制失败，请检查浏览器权限')); }
}
function warnIfUnsaved(event: BeforeUnloadEvent) {
  if (recording.value || pending.value || (recorder && busy.value)) { event.preventDefault(); event.returnValue = ''; }
}
onMounted(() => window.addEventListener('beforeunload', warnIfUnsaved));
onBeforeUnmount(() => {
  closed = true;
  window.removeEventListener('beforeunload', warnIfUnsaved);
  stopRecording();
  clearAudio();
});
</script>
