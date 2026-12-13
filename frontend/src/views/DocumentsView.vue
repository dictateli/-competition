<template>
<main class="page">
      <div class="page-head">
        <div>
          <div class="eyebrow">智能文档 · RAG 知识分析</div>
          <h1 class="page-title">不是读得更快，<br />而是问到真正重要的事。</h1>
          <p class="page-subtitle">理解论文、合同、报告和数据表，生成摘要、风险提示，并用原始证据回答复杂问题。</p>
        </div>
        <div class="head-actions">
          <button class="btn" aria-label="多文档对比" @click="showCompare=true"><app-icon name="filter"></app-icon>多文档对比</button>
          <button class="btn primary" @click="$emit('open-modal', 'upload')"><app-icon name="upload"></app-icon>上传文档</button>
        </div>
      </div>

      <div class="docs-layout">
        <section class="card">
          <div class="card-head"><div><h2 class="card-title"><app-icon name="folder"></app-icon>文件</h2><p class="card-note">已索引 {{ files.length }} 份资料</p></div></div>
          <div class="file-list" role="listbox" aria-label="文档列表">
            <div v-for="(file, index) in files" :key="file.id || index" class="file-item" :class="{ active: activeFile === index }" role="option" :aria-selected="activeFile === index" tabindex="0" @click="selectFile(index)" @keydown.enter="selectFile(index)" @keydown.space.prevent="selectFile(index)">
              <div class="file-icon">{{ file.type }}</div>
              <div class="file-copy"><div class="file-name">{{ file.name }}</div><div class="file-meta">{{ file.meta }}</div></div>
            </div>
          </div>
          <div class="empty-line"></div>
          <p v-if="!files.length" class="muted">暂无已上传的文档。</p>
        </section>

        <section class="doc-preview">
          <div class="doc-preview-head"><div class="doc-preview-title">{{ current ? current.name : '' }}</div><span v-if="analysis" class="badge lime">已分析</span></div>
          <div class="doc-preview-pages">
            <article v-if="previewParagraphs.length" class="doc-page">
              <h2>原文摘录</h2>
              <div class="doc-page-meta">来自后端解析结果 · 已建立可追溯引用</div>
              <p v-for="(line, index) in previewParagraphs" :key="index"><template v-if="highlight && line.includes(highlight)">{{ line.slice(0, line.indexOf(highlight)) }}<mark ref="evidenceMark" tabindex="-1">{{ highlight }}</mark>{{ line.slice(line.indexOf(highlight) + highlight.length) }}</template><template v-else>{{ line }}</template></p>
            </article>
            <article v-else-if="current && !current.id && activeFile===0" class="doc-page">
              <h2>Q3 客户反馈与留存分析</h2>
              <div class="doc-page-meta">客户成功部 · 2026 年 9 月 · 内部资料</div>
              <h3>核心发现</h3>
              <p>本季度共收集有效客户反馈 1,284 条，较上季度增长 23%。高活跃客户更关注<span class="marked">跨团队协作效率与数据沉淀能力</span>，而对单项功能的敏感度持续下降。</p>
              <h3>流失信号</h3>
              <p>首次配置超过 30 分钟的客户，前两周流失概率为 28%，较平均水平高 <span class="risk-mark">11 个百分点</span>。主要阻塞点集中在权限设置、模板选择和第三方系统接入。</p>
              <h3>续约影响因素</h3>
              <p>数据表明，当客户在关键工作流中形成固定使用习惯后，续约概率可提升至 84%。因此，下一阶段产品策略应从功能覆盖转向<span class="marked">工作流价值达成</span>。</p>
              <h3>建议</h3>
              <p>优先优化首次配置体验，建立行业模板库，并将 AI 摘要嵌入日常会议与项目流程，驱动更多高频协作场景。</p>
            </article>
            <p v-else class="muted">{{ current ? '暂无可显示的原文' : '请选择文档' }}</p>
          </div>
        </section>

        <div class="stack">
          <section class="card">
            <div class="insight-tabs">
              <button class="insight-tab" :class="{ active: activeInsight === 'summary' }" @click="activeInsight = 'summary'">摘要</button>
              <button class="insight-tab" :class="{ active: activeInsight === 'risk' }" @click="activeInsight = 'risk'">风险</button>
              <button class="insight-tab" :class="{ active: activeInsight === 'qa' }" @click="activeInsight = 'qa'">问答</button>
            </div>
            <template v-if="activeInsight === 'summary'">
              <div class="qa-card"><div class="qa-q">一句话摘要</div><div class="qa-a">{{ analysis?.summary || analysisError || '暂无摘要' }}</div></div>
              <div class="qa-card"><div class="qa-q">关键数据</div><div class="qa-a">
                <template v-if="analysis && analysis.keyData && analysis.keyData.length">
                  <span v-for="(item, index) in analysis.keyData" :key="index">{{ item }}<br /></span>
                </template>
                <template v-else>暂无提取到的关键数据。</template>
              </div></div>
            </template>
            <template v-else-if="activeInsight === 'risk'">
              <template v-if="analysis && analysis.risks && analysis.risks.length">
                <div v-for="(risk, index) in analysis.risks" :key="index" class="qa-card">
                  <div class="qa-q"><span class="badge gray">待核对</span> {{ risk.title }}</div>
                  <div class="qa-a">{{ risk.evidence }}</div>
                  <button v-if="detail?.extractedText?.includes(risk.evidence)" class="btn sm" @click="locateEvidence({quote:risk.evidence})">定位原文</button>
                </div>
              </template>
              <p v-else role="status">{{ analysis ? '原文中未检出明确的风险表述。' : (analysisError || (current?.id ? '正在读取分析…' : '请选择已上传的文档')) }}</p>
            </template>
            <template v-else>
              <div class="qa-card" v-if="qaAnswer">
                <div class="qa-q">回答</div>
                <div class="qa-a">{{ qaAnswer }}</div>
                <div v-for="(cite, index) in citations" :key="index" class="qa-source">
                  <button v-if="cite.quote && detail && cite.sourceId === current.id && detail.extractedText.includes(cite.quote)" class="btn sm" @click="locateEvidence(cite)">定位证据句</button>
                  <span v-else>{{ cite.sourceName }} · {{ cite.location }}</span>
                </div>
              </div>
              <input v-model="question" class="form-input" aria-label="向文档提问" placeholder="就当前文档继续追问…" @keydown.enter="ask" />
              <button class="btn lime sm mt-10" :disabled="asking" @click="ask"><app-icon name="spark" :size="14"></app-icon>{{ asking ? '生成中…' : '继续追问' }}</button>
            </template>
          </section>
        </div>
      </div>
      <DocumentCompare v-if="showCompare" :files="files" :current-id="current?.id" @close="showCompare=false" />
    </main>
</template>

<script lang="ts">
import { defineComponent } from 'vue';
import DocumentCompare from '../components/DocumentCompare.vue';

export default defineComponent({
  components: { DocumentCompare },
  data: function () {
    return { showCompare: false, analysisError: '',
      activeFile: 0,
      activeInsight: 'summary',
      detail: null as any,
      analysis: null as any,
      question: '',
      qaAnswer: '',
      asking: false,
      citations: [] as any[],
      highlight: '',
      documentVersion: 0,
      files: [
        { name: 'Q3 客户反馈分析.pdf', meta: '32 页 · 刚刚解析', type: 'PDF' },
        { name: '星海计划阶段复盘.docx', meta: '18 页 · 09/15', type: 'DOC' },
        { name: '2026 行业趋势报告.pdf', meta: '64 页 · 09/12', type: 'PDF' },
        { name: '增长实验数据.xlsx', meta: '6 个工作表 · 09/10', type: 'XLS' }
      ] as any[]
    };
  },
  computed: {
    current: function () { return this.files[this.activeFile] || null; },
    previewParagraphs: function () {
      if (!this.detail || !this.detail.extractedText) return [];
      return this.detail.extractedText.split(/\n+/).filter(function (line) { return line.trim(); });
    }
  },
  methods: {
    apiEnabled: function () { return !!(window.HeliuApi && window.HeliuApi.enabled()); },
    loadFiles: function () {
      if (!this.apiEnabled()) return;
      var self = this;
      window.HeliuApi.get('/documents').then(function (documents) {
        if (!Array.isArray(documents)) return;
        self.files = documents.map(function (doc) {
          return {
            id: doc.id,
            name: doc.name,
            type: self.typeOf(doc.name),
            meta: self.sizeOf(doc.sizeBytes) + ' · ' + self.statusLabel(doc.status),
            summary: doc.summary
          };
        });
        self.activeFile = 0;
        self.loadDocument();
      }).catch(function () { });
    },
    typeOf: function (name) {
      var ext = String(name || '').split('.').pop().toUpperCase();
      if (ext === 'MARKDOWN') return 'MD';
      return ext.length > 4 ? 'DOC' : ext;
    },
    sizeOf: function (bytes) {
      if (!bytes) return '—';
      if (bytes < 1024) return bytes + ' B';
      return Math.round(bytes / 1024) + ' KB';
    },
    statusLabel: function (status) {
      if (status === 'READY') return '已解析';
      if (status === 'FAILED') return '解析失败';
      return '处理中';
    },
    selectFile: function (index) {
      this.activeFile = index;
      this.$emit('toast', '已切换文档，AI 正在重新建立上下文');
      this.loadDocument();
    },
    locateEvidence: function (cite) {
      this.highlight = cite.quote;
      this.$nextTick(() => {
        const mark = this.$el.querySelector('mark[tabindex]');
        if (mark) { mark.focus({preventScroll:true}); mark.scrollIntoView({block:'center', behavior:'smooth'}); }
      });
    },
    loadDocument: function () {
      const version = ++this.documentVersion;
      this.citations = [];
      this.highlight = '';
      this.asking = false;
      this.question = '';
      var file = this.current;
      this.detail = null;
      this.analysis = null;
      this.analysisError = '';
      this.qaAnswer = '';
      if (!this.apiEnabled() || !file || !file.id) return;
      var self = this;
      window.HeliuApi.get('/documents/' + encodeURIComponent(file.id))
        .then(function (detail) { if (version === self.documentVersion) self.detail = detail; })
        .catch(function () { });
      window.HeliuApi.get('/documents/' + encodeURIComponent(file.id) + '/analysis')
        .then(function (analysis) { if (version === self.documentVersion) self.analysis = analysis; })
        .catch(function () { if (version === self.documentVersion) self.analysisError = '未能读取文档分析，请重新选择文档重试'; });
    },
    ask: function () {
      if (this.asking) return;
      const version = this.documentVersion;
      var file = this.current;
      if (!this.apiEnabled() || !file || !file.id) {
        this.$emit('toast', '请连接后端并选择已上传的文档');
        return;
      }
      if (!this.question.trim()) {
        this.$emit('toast', '请输入要追问的问题');
        return;
      }
      var self = this;
      this.asking = true;
      this.citations = [];
      this.highlight = '';
      this.qaAnswer = '';
      window.HeliuApi.stream('/documents/' + encodeURIComponent(file.id) + '/ask', { question: this.question }, {
        onEvent: function (event, data) {
          if (version !== self.documentVersion) return;
          if (event === 'token') self.qaAnswer += data;
          else if (event === 'meta') self.citations = JSON.parse(data).citations || [];
        }
      }).then(function () {
        if (version !== self.documentVersion) return;
        self.asking = false;
      }).catch(function (error) {
        if (version !== self.documentVersion) return;
        self.asking = false;
        self.$emit('toast', '追问失败：' + (error && error.message ? error.message : '请检查后端服务'));
      });
    }
  },
  mounted: function () { this.loadFiles(); }
});
</script>
