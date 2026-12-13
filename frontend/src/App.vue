<template>
<div class="app-shell" :class="{ 'sidebar-collapsed': sidebarCollapsed, 'copilot-closed': !copilotOpen, 'workbench-open': currentView === 'dashboard' }">
      <div v-if="desktopLoading" class="startup-cover">
        <div class="startup-card">
          <template v-if="startupError"><p role="alert">{{ startupError }}</p><button type="button" @click="retryStartup">重新加载</button></template>
          <StartupProgress v-else :percent="startupPercent" :label="startupLabel" />
        </div>
      </div>
      <aside id="workspace-sidebar" class="sidebar" :class="{ 'mobile-open': mobileSidebar }">
        <button type="button" class="brand" :title="sidebarToggleLabel" :aria-label="sidebarToggleLabel" aria-controls="workspace-sidebar" :aria-expanded="mobileSidebar || !sidebarCollapsed" @click="mobileSidebar ? mobileSidebar = false : sidebarCollapsed = !sidebarCollapsed">
          <div class="brand-mark"><app-icon name="network" :size="22"></app-icon></div>
          <div class="brand-copy"><div class="brand-name">合流<em> AI</em></div></div>
          <app-icon name="panel" class="brand-fold" :size="16" />
        </button>
        <nav aria-label="工作空间导航">
          <div role="group" :aria-label="group.label" v-for="group in navGroups" :key="group.label" class="nav-group">
            <button v-for="item in group.items" :key="item.id" class="nav-item" :title="item.label" :aria-label="item.label" :aria-current="currentView === item.id ? 'page' : undefined" :class="{ active: currentView === item.id }" @click="navigate(item.id)">
              <app-icon :name="item.icon"></app-icon><span class="nav-label-text">{{ item.label }}</span><span v-if="item.badge" class="nav-badge">{{ item.badge }}</span>
            </button>
          </div>
          <div class="nav-group" role="group" aria-label="快捷操作">
            <button class="nav-item" title="新建任务" aria-label="新建任务" @click="mobileSidebar = false; openModal('new-task')"><app-icon name="plus" /><span class="nav-label-text">新建任务</span></button>
            <button class="nav-item" title="导入文档" aria-label="导入文档" @click="mobileSidebar = false; openModal('upload')"><app-icon name="upload" /><span class="nav-label-text">导入文档</span></button>
          </div>
        </nav>
        <div class="sidebar-spacer"></div>
        <div class="workspace-switcher-wrap">
          <button ref="workspaceTrigger" class="workspace-switcher" :aria-label="'切换工作空间，当前为' + currentWorkspace.name" aria-controls="workspace-options" :aria-expanded="workspaceMenuOpen" @click="toggleWorkspaceMenu">
            <div class="workspace-avatar">{{ currentWorkspace.name.charAt(0) }}</div>
            <div class="workspace-copy"><div class="workspace-name">{{ currentWorkspace.name }}</div><div class="workspace-meta">{{ currentWorkspace.meta }}</div></div>
            <app-icon name="chevronDown" :size="15"></app-icon>
          </button>
          <Teleport to="body">
            <div v-if="workspaceMenuOpen" id="workspace-options" ref="workspaceMenu" class="workspace-menu" :style="workspaceMenuStyle" role="group" aria-label="切换工作空间">
              <button v-for="ws in workspaces" :key="ws.id" class="workspace-menu-item" :aria-current="ws.id === workspaceId ? 'true' : undefined" @click="switchWorkspace(ws)">
                <span class="workspace-menu-avatar" aria-hidden="true">{{ ws.name.charAt(0) }}</span>
                <span class="workspace-menu-copy"><strong :title="ws.name">{{ ws.name }}</strong><small :title="ws.meta">{{ ws.meta }}</small></span>
                <app-icon v-if="ws.id === workspaceId" class="workspace-menu-check" name="check" :size="16"></app-icon>
              </button>
            </div>
          </Teleport>
        </div>
        <div class="sidebar-footer">
          <div class="user-avatar">{{ userAvatar }}</div>
          <div class="sidebar-footer-copy"><div class="sidebar-footer-name">{{ userName }}</div><div class="sidebar-footer-role">{{ userRole }}</div></div>
          <app-icon name="more" :size="16"></app-icon>
        </div>
      </aside>

      <div v-if="mobileSidebar" class="mobile-overlay show" @click="mobileSidebar = false"></div>

      <section class="main-column">
        <header class="topbar">
          <button class="icon-button mobile-menu" title="打开导航" aria-label="打开导航" @click="mobileSidebar = true"><app-icon name="menu"></app-icon></button>
                    <div class="global-search" :class="{ 'has-results': searchOpen }">
            <app-icon name="search"></app-icon>
            <input v-model="search" @input="scheduleSearch" @focus="search && scheduleSearch()" @keydown.enter="runSearch" aria-label="全局搜索" placeholder="搜索任务、文档、会议或向 AI 提问…" />
            <span class="search-kbd">Ctrl K</span>
            <div v-if="searchOpen" class="global-search-panel">
              <div class="search-panel-head">
                <span>{{ searchBusy ? '正在检索…' : (searchResults.length + ' 条结果') }}</span>
                <button class="search-ask" @click="askSearch">问 AI</button>
              </div>
              <div v-if="searchError" class="search-empty">{{ searchError }}</div>
              <button v-for="item in searchResults" :key="item.type + item.id" class="search-result" @click="openSearchResult(item)">
                <span class="search-type">{{ item.type }}</span>
                <span class="search-result-main"><strong>{{ item.title }}</strong><small>{{ item.snippet }}</small></span>
                <span class="search-score">{{ Math.round((item.score || 0) * 100) }}%</span>
              </button>
            </div>
          </div><div class="topbar-spacer"></div>
          <div class="topbar-status" :class="{ offline: !apiReady }"><span class="status-dot"></span>{{ apiReady ? '后端已连接 · 实时数据' : '离线演示数据' }}</div>
          <div class="notification-wrap">
            <button
              class="icon-button"
              :title="unreadCount ? ('通知 · ' + unreadCount + ' 条未读') : '通知'"
              :aria-label="unreadCount ? ('通知，' + unreadCount + ' 条未读') : '通知'"
              :aria-expanded="notificationOpen"
              @click.stop="toggleNotifications"
            >
              <app-icon name="bell"></app-icon>
              <span v-if="unreadCount" class="notification-badge">{{ unreadCount > 99 ? '99+' : unreadCount }}</span>
            </button>
            <div v-if="notificationOpen" class="notification-panel" role="dialog" aria-label="通知中心" @click.stop>
              <div class="notification-head">
                <span>{{ unreadCount ? unreadCount + ' 条未读' : '全部已读' }}</span>
                <button class="card-link" :disabled="!unreadCount" @click="markAllNotificationsRead">全部已读</button>
              </div>
              <div v-if="notificationsBusy" class="search-empty">正在加载…</div>
              <div v-else-if="notificationsError" class="search-empty">{{ notificationsError }}</div>
              <button v-for="item in notifications" :key="item.id" class="notification-item" :class="{ unread: !item.read }" @click="openNotification(item)">
                <span class="notification-dot" :class="notificationTone(item.level)"></span>
                <span class="notification-main">
                  <strong>{{ item.title }}</strong>
                  <small>{{ item.message }}</small>
                  <em>{{ notificationTime(item.createdAt) }}</em>
                </span>
              </button>
            </div>
          </div>
          <button class="icon-button copilot-toggle" :aria-label="copilotOpen ? '收起 Copilot' : '打开 Copilot'" :aria-expanded="copilotOpen" @click="copilotOpen = !copilotOpen"><app-icon name="spark"></app-icon><span>{{ copilotOpen ? '收起 Copilot' : '唤起 Copilot' }}</span></button>
        </header>
        <component :is="currentComponent" :key="viewKey" v-bind="currentView === 'dashboard' ? { workspaceName: currentWorkspace.name, apiReady, chatBusy: !!chat?.busy } : {}" :tasks="currentView === 'projects' && linkedBoardTasks ? linkedBoardTasks : tasks" :linked-only="currentView === 'projects' && !!linkedBoardTasks" :project-id="projectId" :user-name="userName" :meeting-id="activeMeetingId" :initial-prompt="generationPrompt" @navigate="navigate" @open-modal="openModal" @toast="showToast" @send-command="sendCommand" @task-move="moveTask" @open-source="selectedSource = $event" @tasks-written="refreshAfterConversion" @open-linked-tasks="openLinkedTasks" @meeting-created="activeMeetingId = $event" @prompt-consumed="generationPrompt = ''"></component>
      </section>

      <copilot-panel v-if="copilotOpen" :key="workspaceId" :workspace-name="currentWorkspace.name" :busy="!!chat?.busy" :messages="chat?.messages || []" @close="copilotOpen = false" @send="sendChat" @execute="executeAction" @open-source="selectedSource = $event"></copilot-panel>
      <SourceDialog v-if="selectedSource" :key="workspaceId + (selectedSource.sourceId || selectedSource.id)" :source="selectedSource" @close="selectedSource = null" />
      <jitsi-meeting
        v-if="jitsiMeeting"
        :room="jitsiMeeting.room"
        :title="jitsiMeeting.title"
        :user-name="jitsiMeeting.userName"
        :meeting-id="jitsiMeeting.meetingId"
        :domain="jitsiDomain"
        @close="closeJitsiMeeting"
        @toast="showToast"
      ></jitsi-meeting>
      <modal-host :modal="modal" :uploading="uploading" :upload-error="uploadError" @file-changed="uploadError=''" @close="closeModal" @submit="handleModalSubmit"></modal-host>
    </div>
</template>

<script lang="ts">
import { defineComponent } from 'vue';
import SourceDialog from './components/SourceDialog.vue';

import StartupProgress from './components/StartupProgress.vue';

export default defineComponent({components: { SourceDialog, StartupProgress }, data: function () {
    return {
      desktopLoading: !!window.heliuDesktop && new URLSearchParams(location.search).has('desktopStart'),
      startupPercent: 94,
      startupLabel: '正在加载工作台',
      startupError: '',
     currentView: 'dashboard',
      userName: '林然',
      userRole: '产品负责人',
      userAvatar: '林',
      sidebarCollapsed: window.matchMedia('(min-width: 761px) and (max-width: 1100px)').matches,
     mobileSidebar: false,
      copilotOpen: false,
      chats: {} as Record<string, { id: string | null; messages: any[]; busy: boolean }>,
      selectedSource: null as any,
      generationPrompt: '',
     modal: null as any,
      uploading: false,
      uploadError: '',
      search: '',
      searchOpen: false,
      searchBusy: false,
      searchResults: [] as any[],
      searchError: '',
      searchTimer: null as number | null,
      toastMessage: '',
      toastTimer: null as number | null,
      jitsiMeeting: null as any,
      jitsiDomain: window.HELIU_JITSI_DOMAIN || 'meet.jit.si',
      workspaceId: window.HELIU_WORKSPACE_ID || 'ws-demo',
      workspaceMenuOpen: false,
      workspaceMenuStyle: {} as Record<string, string>,
      workspaces: [
        { id: 'ws-demo', name: '星海产品中心', meta: '企业空间 · 24 位成员', current: true },
        { id: 'ws-growth', name: '增长实验室', meta: '企业空间 · 9 位成员', current: false }
      ] as any[],
      linkedBoardTasks: null as any[] | null,
      projectId: null as string | null,
      activeMeetingId: null as string | null,
      apiReady: false,
      viewKey: 0,
      notificationOpen: false,
      notifications: [] as any[],
      unreadCount: 0,
      notificationsBusy: false,
      notificationsError: '',
      notificationTimer: null as number | null,
      navGroups: [
        { label: '工作空间', items: [
          { id: 'dashboard', label: 'AI 工作台', icon: 'message' },
          { id: 'meetings', label: 'AI 会议', icon: 'video', badge: '3' },
          { id: 'writing', label: '智能写作', icon: 'pen' },
          { id: 'projects', label: '项目管理', icon: 'kanban', badge: '2' },
          { id: 'documents', label: '文档分析', icon: 'file' }
        ] },
        { label: '组织智能', items: [
          { id: 'overview', label: '工作概览', icon: 'kanban' },
          { id: 'knowledge', label: '知识中枢', icon: 'network' },
          { id: 'automation', label: '自动化', icon: 'workflow', badge: 'NEW' }
        ] }
      ],
      tasks: [
        { id: 1, title: '确认第二阶段范围变更', desc: '补充技术方案和资源影响评估', type: '产品决策', project: '星海计划', owner: '林然', due: '今天', status: 'todo', tone: 'coral', color: '#ff7657', ai: 'AI 建议优先处理' },
        { id: 2, title: '整理数据导出需求清单', desc: '汇总客户访谈中的场景与优先级', type: '客户研究', project: '客户成功', owner: '周可', due: '明天', status: 'todo', tone: '', color: '#667dff' },
        { id: 3, title: '补齐续约方案 ROI 测算', desc: '需要关联增长数据与合同金额', type: '文档任务', project: '客户续约', owner: '李慧', due: '今天 14:00', status: 'doing', tone: 'blue', color: '#667dff', ai: '缺少 2 项关键数据' },
        { id: 4, title: '设计高保真交互稿', desc: '第二阶段核心工作流', type: '设计交付', project: '星海计划', owner: '陈默', due: '9月19日', status: 'doing', tone: '', color: '#a9dc3e' },
        { id: 5, title: '完成客户访谈记录结构化', desc: '7 家重点客户访谈已完成', type: '客户研究', project: '客户成功', owner: '李慧', due: '已完成', status: 'done', tone: '' },
        { id: 6, title: '发布增长实验复盘', desc: '已同步至项目知识库', type: '项目复盘', project: '增长实验', owner: '周可', due: '已完成', status: 'done', tone: '' }
      ] as any[]
    };
  },
  computed: {
    sidebarToggleLabel: function () { return this.mobileSidebar ? '关闭导航' : this.sidebarCollapsed ? '展开侧栏' : '收起侧栏'; },
    chat() {
      return this.chats[this.workspaceId];
    },
    currentComponent: function () { return 'view-' + this.currentView; },
    currentWorkspace: function () {
      var found = null;
      (this.workspaces || []).forEach(function (ws) { if (ws.id === this.workspaceId) found = ws; }, this);
      return found || { id: this.workspaceId, name: '星海产品中心', meta: '企业空间 · 24 位成员' };
    },
    currentLabel: function () {
      var found = 'AI 工作台';
      this.navGroups.forEach(function (group) {
        group.items.forEach(function (item) { if (item.id === this.currentView) found = item.label; }, this);
      }, this);
      return found;
    }
  },
  methods: {
    navigate: function (view) {
      this.selectedSource = null;
      this.linkedBoardTasks = null;
      this.currentView = view;
      this.mobileSidebar = false;
      window.scrollTo({ top: 0, behavior: 'smooth' });
      document.title = this.currentLabel + ' · 合流 AI';
    },
    openModal: function (value) {
      var presets = {
        'new-task': { type: 'new-task', title: '创建新任务', sub: 'AI 会自动推荐负责人、截止时间与关联上下文', confirmText: '创建任务' },
        'meeting': { type: 'meeting', title: '开始 AI 会议', sub: 'Jitsi Meet 视频会议 · 实时转写 · 智能纪要', confirmText: '创建 Jitsi 会议' },
        'upload': { type: 'upload', title: '上传并分析文档', sub: '自动提取摘要、数据、风险与可执行行动', confirmText: '开始分析' },
        'writing': { type: 'writing', title: '创建 AI 文档', sub: '描述任务，AI 将结合业务上下文生成初稿', confirmText: '生成初稿' }
      };
      this.uploadError = '';
      this.modal = typeof value === 'string' ? presets[value] : value;
    },
    closeModal: function () { this.modal = null; },
    handleModalSubmit: function (payload) {
      if (payload.type === 'task') {
        this.createTaskRecord(payload);
        this.currentView = 'projects';
      }
      if (payload.type === 'meeting') {
        this.openJitsiMeeting(payload);
        this.modal = null;
        return;
      }
      if (payload.type === 'upload') return this.uploadDocument(payload);
      if (payload.type === 'generate' || payload.type === 'writing') {
        this.generationPrompt = payload.prompt || payload.title || '生成一份有数据支撑的项目复盘';
        this.currentView = 'writing';
      }
      this.modal = null;
      this.showToast('已完成 · AI 正在同步关联工作流');
    },
    generateJitsiRoom: function (title) {
      var slug = (title || 'meeting').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 18) || 'meeting';
      return 'heliu-' + slug + '-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 6);
    },
    openJitsiMeeting: function (payload) {
      var data = typeof payload === 'string' ? { title: payload } : (payload || {});
      var meetingTitle = (data.title && data.title.trim()) ? data.title.trim() : '合流 AI 协作会议';
      var meeting = {
        room: this.generateJitsiRoom(meetingTitle),
        title: meetingTitle,
        userName: '林然',
        meetingId: ''
      };
      this.jitsiMeeting = meeting;
      this.currentView = 'meetings';
      this.createMeetingRecord(meeting);
      this.showToast('Jitsi 会议室已创建，正在连接');
    },
    createMeetingRecord: function (meeting) {
      var self = this;
      // 统一走 HeliuApi（会自动带上 Authorization / X-Workspace-Id 头）。
      // 之前的原生 fetch 漏掉了 token，后端 403 导致会议无法持久化。
      if (!window.HeliuApi || !window.HeliuApi.enabled()) return;
      window.HeliuApi.post('/meetings', { title: meeting.title }).then(function (data) {
        if (data && data.id && self.jitsiMeeting) {
          self.jitsiMeeting['meetingId'] = data.id;
          self.activeMeetingId = data.id;
        }
      }).catch(function () {
        // 后端未启动时，Jitsi 会议室仍可独立演示。
      });
    },
    closeJitsiMeeting: function () {
      this.jitsiMeeting = null;
      this.showToast('已退出 Jitsi 会议室');
    },
    sendCommand: function (text) {
      var value = (text || '').trim();
      if (!value) return;
      this.copilotOpen = true;
      const workspace = this.workspaceId;
      this.chats[workspace] ??= { id: null, messages: [], busy: false };
      const chat = this.chats[workspace];
      if (chat.busy) return;
      chat.busy = true;
      this.chats[workspace].messages.push({ role: 'user', text: this.escapeHtml(value), time: this.now() });
      var self = this;
      var scroll = function () {
        if (self.workspaceId !== workspace) return;
        self.$nextTick(function () {
          var body = document.querySelector('.copilot-body');
          if (body) body.scrollTop = body.scrollHeight;
        });
      };
      if (!this.apiEnabled()) {
        setTimeout(function () { chat.messages.push(self.createResponse(value)); chat.busy = false; scroll(); }, 320);
        return;
      }
      window.HeliuApi.post('/copilot/chat', {
        message: value,
        conversationId: chat.id,
        projectId: this.projectId
      }).then(function (response) {
        chat.id = response.conversationId || chat.id;
        chat.messages.push({
          role: 'assistant',
          text: self.escapeHtml(response.answer || ''),
          time: self.now(),
          citations: response.citations || [],
          action: response.action ? {
            type: response.action.type,
            title: response.action.title,
            items: response.action.items || [],
            taskId: response.action.taskId
          } : null
        });
        if (self.workspaceId === workspace && response.action && response.action.type === 'task_created') self.hydrateTasks();
        scroll();
      }).catch(function (error) {
        chat.messages.push(self.createResponse(value));
        if (self.workspaceId === workspace) self.showToast('Copilot 后端调用失败，已切换演示回答：' + (error && error.message ? error.message : ''));
        scroll();
      }).finally(() => { chat.busy = false; });
    },
    sendChat: function (text) { this.sendCommand(text); },
    createResponse: function (text) {
      if (text.indexOf('风险') > -1 || text.indexOf('延期') > -1) {
        return { role: 'assistant', text: '<p>我检查了项目计划、最近 3 次会议和 12 条任务更新，识别出 <strong>2 个关键风险</strong>：设计资源冲突和 ROI 数据缺失。</p><p>前者可能影响关键路径 3 天，建议今天完成范围确认；后者会阻塞 14:00 的客户会。</p>', time: this.now(), action: { title: 'AI 建议创建的行动', items: ['发起设计资源协调', '补齐 ROI 数据并加入会议简报'] } };
      }
      if (text.indexOf('周报') > -1 || text.indexOf('汇报') > -1) {
        return { role: 'assistant', text: '<p>周报初稿已生成，包含 14 项进展、2 个风险、3 项下周计划。</p><p>我已将结论追溯到对应的任务和会议原声，可直接进入智能写作继续调整。</p>', time: this.now() };
      }
      return { role: 'assistant', text: '<p>我已理解目标，并调用了 <strong>3 个数据源</strong>：星海计划、客户反馈分析、最近会议纪要。</p><p>建议拆成“分析 → 生成 → 分发”三个步骤执行。你可以先确认范围和输出对象，我再生成可操作方案。</p>', time: this.now(), action: { title: '建议执行步骤', items: ['汇总相关上下文并生成结论', '创建任务并同步负责人', '在完成后自动通知相关成员'] } };
    },
    executeAction: function (action) {
      if (action && action.type === 'task_created') {
        this.hydrateTasks();
        this.showToast('任务已同步到项目看板');
        return;
      }
      this.tasks.unshift({ id: Date.now(), title: '完成范围与资源评估', desc: '由 AI Copilot 创建', type: 'AI 生成', project: '星海计划', owner: '陈默', due: '9月18日', status: 'todo', tone: 'coral', color: '#ff7657' });
      this.showToast('2 项行动已创建，并同步至项目看板');
      this.hydrateTasks();
    },
    apiEnabled: function () {
      return !!(window.HeliuApi && window.HeliuApi.enabled());
    },
    retryStartup: function () { window.location.reload(); },
    loadWorkspaces: function () {
      if (!this.apiEnabled()) return Promise.resolve();
      var self = this;
      return window.HeliuApi.get('/workspaces').then(function (list) {
        if (list && list.length) self.workspaces = list;
      }).catch(function (error) { if (self.desktopLoading) throw error; });
    },
    loadCurrentUser: function () {
      if (!this.apiEnabled()) return Promise.resolve();
      var self = this;
      return window.HeliuApi.get('/me').then(function (user) {
        if (!user) return;
        self.userName = user.name || self.userName;
        self.userRole = user.role || self.userRole;
        self.userAvatar = self.userName.charAt(0);
        if (user.workspaceId) {
          self.workspaceId = user.workspaceId;
          window.HELIU_WORKSPACE_ID = user.workspaceId;
        }
      }).catch(function (error) { if (self.desktopLoading) throw error; });
    },
    toggleWorkspaceMenu: function () {
      this.workspaceMenuOpen = !this.workspaceMenuOpen;
      if (!this.workspaceMenuOpen) return;
      this.positionWorkspaceMenu();
      this.$nextTick(() => {
        const menu = this.$refs.workspaceMenu as HTMLElement;
        const current = menu?.querySelector<HTMLElement>('[aria-current="true"]') || menu?.querySelector('button');
        current?.focus({ preventScroll: true });
      });
    },
    positionWorkspaceMenu: function () {
      if (!this.workspaceMenuOpen) return;
      const trigger = this.$refs.workspaceTrigger as HTMLElement;
      const sidebar = trigger.closest('aside').getBoundingClientRect();
      const anchor = trigger.getBoundingClientRect();
      if (window.matchMedia('(max-width: 760px)').matches && !this.mobileSidebar) { this.workspaceMenuOpen = false; return; }
      const compact = sidebar.width < 100;
      const width = Math.min(256, document.documentElement.clientWidth - 16);
      const left = Math.max(8, Math.min(compact ? sidebar.right + 8 : anchor.left, document.documentElement.clientWidth - width - 8));
      const bottom = Math.max(8, window.innerHeight - (compact ? anchor.bottom : anchor.top - 6));
      this.workspaceMenuStyle = { left: left + 'px', bottom: bottom + 'px', width: width + 'px', maxHeight: Math.max(0, window.innerHeight - bottom - 8) + 'px' };
    },
    switchWorkspace: function (ws) {
      this.workspaceMenuOpen = false;
      (this.$refs.workspaceTrigger as HTMLElement)?.focus({ preventScroll: true });
      if (!ws || ws.id === this.workspaceId) return;
      this.selectedSource = null;
      this.searchOpen = false;
      this.apiReady = false;
      this.workspaceId = ws.id;
      window.HELIU_WORKSPACE_ID = ws.id;
      this.linkedBoardTasks = null;
      this.activeMeetingId = null;
      this.projectId = null;
      this.tasks = [];
      this.viewKey += 1;
      this.hydrateFromBackend();
      this.loadUnreadCount();
      this.showToast('已切换到「' + ws.name + '」');
    },
    hydrateFromBackend: function () {
      if (!this.apiEnabled()) return;
      var self = this;
      const workspace = this.workspaceId;
      return window.HeliuApi.get('/projects').then(function (projects) {
        if (self.workspaceId !== workspace) return;
        if (!projects || !projects.length) return null;
        self.projectId = projects[0].id;
        return self.hydrateTasks();
      }).then(function () {
        if (self.workspaceId === workspace) self.apiReady = true;
      }).catch(function (error) {
        if (self.desktopLoading) throw error;
        if (self.workspaceId !== workspace) return;
        self.apiReady = false;
        self.showToast('后端未连接，当前展示离线演示数据');
      });
    },
    hydrateTasks: function () {
      var self = this;
      if (!this.apiEnabled() || !this.projectId) return Promise.resolve();
      const workspace = this.workspaceId;
      var projectId = this.projectId;
      return window.HeliuApi.get('/projects/' + encodeURIComponent(projectId) + '/tasks').then(function (tasks) {
        if (self.workspaceId === workspace && self.projectId === projectId && Array.isArray(tasks)) self.tasks = tasks.map(function (task) { return self.mapTask(task); });
      });
    },
    mapTask: function (task) {
      var tone = task.priority === 'URGENT' ? 'coral' : task.priority === 'HIGH' ? 'blue' : '';
      return {
        id: task.id,
        apiId: task.id,
        title: task.title,
        desc: task.description || '暂无补充说明',
        type: task.milestone ? '里程碑' : this.priorityLabel(task.priority),
        project: '星海计划',
        owner: task.owner,
        dueDate: task.dueDate,
        due: this.formatDue(task.dueDate),
        status: this.mapStatus(task.status),
        tone: tone,
        color: tone === 'coral' ? '#ff7657' : '#667dff',
        riskScore: task.riskScore,
        ai: task.riskScore >= 60 ? 'AI 识别高风险（评分 ' + task.riskScore + '）' : null
      };
    },
    mapStatus: function (status) {
      if (status === 'DONE') return 'done';
      if (status === 'DOING' || status === 'BLOCKED') return 'doing';
      return 'todo';
    },
    priorityLabel: function (priority) {
      return { URGENT: '紧急', HIGH: '高优先级', MEDIUM: '常规', LOW: '低优先级' }[priority] || '常规';
    },
    formatDue: function (dateText) {
      if (!dateText) return '待定';
      var today: Date = new Date();
      today.setHours(0, 0, 0, 0);
      var due: Date = new Date(dateText + 'T00:00:00');
      var diff: number = Math.round((due.getTime() - today.getTime()) / 86400000);
      if (diff === 0) return '今天';
      if (diff === 1) return '明天';
      if (diff < 0) return '已逾期 ' + Math.abs(diff) + ' 天';
      return (due.getMonth() + 1) + '月' + due.getDate() + '日';
    },
    createTaskRecord: function (payload) {
      var tempId = 'local-' + Date.now();
      this.tasks.unshift({
        id: tempId, title: payload.title, desc: '由 AI 工作流创建，等待补充上下文', type: '新建任务',
        project: '星海计划', owner: payload.owner, due: payload.date.slice(5).replace('-', '/'),
        status: 'todo', tone: 'blue', color: '#667dff'
      });
      if (!this.apiEnabled() || !this.projectId) return;
      var self = this;
      window.HeliuApi.post('/projects/' + encodeURIComponent(this.projectId) + '/tasks', {
        title: payload.title,
        description: '由 AI 工作流创建，等待补充上下文',
        owner: payload.owner,
        priority: 'MEDIUM',
        dueDate: payload.date,
        dependencyIds: [],
        milestone: false
      }).then(function (task) {
        var index = self.tasks.findIndex(function (item) { return item.id === tempId; });
        if (index >= 0) (self.tasks[index] = self.mapTask(task));
      }).catch(function () {
        self.showToast('后端同步失败，已保留本地任务');
      });
    },
    async uploadDocument(payload) {
      if (this.uploading) return;
      if (!payload.file?.size) { this.uploadError = '请选择非空文件'; return; }
      if (!this.apiEnabled()) { this.uploadError = '上传文档需要连接后端'; return; }
      const modal = this.modal;
      const workspace = this.workspaceId;
      this.uploading = true;
      this.uploadError = '';
      try {
        const form = new FormData();
        form.append('file', payload.file);
        const doc = await window.HeliuApi.upload('/documents', form);
        if (this.workspaceId !== workspace) return;
        this.loadUnreadCount();
        if (this.modal === modal) {
          this.modal = null;
          this.navigate('documents');
          this.viewKey++;
        }
        this.showToast('《' + doc.name + '》已上传并完成分析');
      } catch (error) {
        if (this.modal === modal && this.workspaceId === workspace)
          this.uploadError = error instanceof Error ? error.message : '上传失败，请重试';
      } finally { this.uploading = false; }
    },
    moveTask: function (task) {
      var next = task.status === 'todo' ? 'doing' : task.status === 'doing' ? 'done' : null;
      if (!next) { this.showToast('已完成任务暂不支持回退'); return; }
      if (this.apiEnabled() && task.apiId) {
        var self = this;
        var apiStatus = next === 'doing' ? 'DOING' : 'DONE';
        window.HeliuApi.patch('/tasks/' + encodeURIComponent(task.apiId) + '/status', { status: apiStatus })
          .then(function () {
            task.status = next;
            const boardTask = self.tasks.find(item => item.id === task.id);
            if (boardTask) boardTask.status = next;
            self.showToast('任务状态已同步，AI 已重新计算项目风险');
          })
          .catch(function () { self.showToast('后端同步失败，请稍后重试'); });
      } else {
        task.status = next;
        this.showToast('任务状态已更新，AI 已重新计算项目风险');
      }
    },
    refreshAfterConversion: function () {
      this.loadUnreadCount();
      this.hydrateTasks().catch(() => this.showToast('任务已保存，项目看板暂未刷新'));
    },
    openLinkedTasks: function (tasks) {
      this.navigate('projects');
      this.linkedBoardTasks = tasks.map(task => this.mapTask(task));
    },
    showToast: function (message) {
      this.toastMessage = message;
      var el = document.getElementById('toast');
      if (!el) return;
      el.textContent = message;
      el.classList.add('show');
      clearTimeout(this.toastTimer);
      this.toastTimer = setTimeout(function () { el.classList.remove('show'); }, 2200);
    },
    loadUnreadCount: function () {
      if (!this.apiEnabled()) return;
      var self = this;
      window.HeliuApi.get('/notifications/unread-count')
        .then(function (response) {
          self.unreadCount = response && typeof response.count === 'number' ? response.count : 0;
        })
        .catch(function () { });
    },
    toggleNotifications: function () {
      this.notificationOpen = !this.notificationOpen;
      if (this.notificationOpen) this.loadNotifications();
    },
    loadNotifications: function () {
      if (!this.apiEnabled()) {
        this.notificationsError = '离线模式：连接后端后可查看通知';
        this.notifications = [];
        return;
      }
      var self = this;
      this.notificationsBusy = true;
      this.notificationsError = '';
      window.HeliuApi.get('/notifications')
        .then(function (list) {
          self.notifications = list || [];
          if (!self.notifications.length) self.notificationsError = '暂无通知';
        })
        .catch(function (error) {
          self.notificationsError = error && error.message ? error.message : '通知加载失败';
          self.notifications = [];
        })
        .then(function () { self.notificationsBusy = false; });
    },
    openNotification: function (item) {
      var self = this;
      var go = function () {
        self.notificationOpen = false;
        var view = 'knowledge';
        if (item.sourceType === 'DOCUMENT') view = 'documents';
        else if (item.sourceType === 'MEETING') view = 'meetings';
        else if (item.sourceType === 'TASK' || item.sourceType === 'PROJECT') view = 'projects';
        else if (item.sourceType === 'WORKFLOW_RUN' || item.sourceType === 'WORKFLOW') view = 'automation';
        self.navigate(view);
        self.showToast(item.title);
      };
      if (!this.apiEnabled() || item.read) { go(); return; }
      window.HeliuApi.post('/notifications/' + encodeURIComponent(item.id) + '/read', {})
        .then(function () {
          item.read = true;
          self.unreadCount = Math.max(0, self.unreadCount - 1);
        })
        .catch(function () { })
        .then(go);
    },
    markAllNotificationsRead: function () {
      if (!this.apiEnabled()) { this.showToast('离线模式：连接后端后可用'); return; }
      var self = this;
      window.HeliuApi.post('/notifications/read-all', {})
        .then(function () {
          self.notifications.forEach(function (item) { item.read = true; });
          self.unreadCount = 0;
          self.showToast('已全部标记为已读');
        })
        .catch(function (error) {
          self.showToast('操作失败：' + (error && error.message ? error.message : '请检查后端服务'));
        });
    },
    notificationTime: function (value) {
      if (!value) return '';
      var then = new Date(value);
      var diff = Date.now() - then.getTime();
      if (diff < 60000) return '刚刚';
      if (diff < 3600000) return Math.floor(diff / 60000) + ' 分钟前';
      if (diff < 86400000) return Math.floor(diff / 3600000) + ' 小时前';
      return (then.getMonth() + 1) + '月' + then.getDate() + '日';
    },
    notificationTone: function (level) {
      if (level === 'HIGH') return 'coral';
      if (level === 'SUCCESS') return 'lime';
      if (level === 'MEDIUM') return 'yellow';
      return 'gray';
    },
    now: function () { return new Date().toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' }); },
    escapeHtml: function (text) { return text.replace(/[&<>"']/g, function (char) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#039;' }[char]; }); },
    scheduleSearch: function () {
      var self = this;
      clearTimeout(this.searchTimer);
      var text = this.search.trim();
      if (!text) {
        this.searchOpen = false;
        this.searchResults = [];
        return;
      }
      this.searchOpen = true;
      this.searchTimer = setTimeout(function () { self.runSearch(); }, 260);
    },
    runSearch: function () {
      var text = this.search.trim();
      if (!text) return;
      this.searchOpen = true;
      if (!this.apiEnabled()) {
        this.searchError = '离线模式仅展示命令入口';
        this.searchResults = [];
        return;
      }
      var self = this;
      this.searchBusy = true;
      this.searchError = '';
      window.HeliuApi.get('/search?q=' + encodeURIComponent(text) + '&limit=12')
        .then(function (response) {
          self.searchResults = (response && response.items) || [];
          if (!self.searchResults.length) self.searchError = '没有找到匹配内容';
        })
        .catch(function (error) {
          self.searchError = error && error.message ? error.message : '搜索失败';
          self.searchResults = [];
        })
        .then(function () { self.searchBusy = false; });
    },
    openSearchResult: function (item) {
      this.searchOpen = false;
      this.selectedSource = item;
    },
    askSearch: function () {
      var text = this.search.trim();
      if (!text) return;
      this.searchOpen = false;
      this.sendCommand('请结合知识库回答：' + text);
    }
  },
  mounted: function () {
    document.title = '合流 AI · 协同办公工作流中枢';
    var self = this;
    this.loadCurrentUser()
      .then(function () { return self.loadWorkspaces(); })
      .then(function () {
        self.startupPercent = 97;
        self.startupLabel = '正在同步项目与任务';
        self.loadUnreadCount();
        return self.hydrateFromBackend();
      })
      .then(function () {
        if (!self.desktopLoading) return;
        self.startupPercent = 100;
        self.startupLabel = '工作台已就绪';
        window.setTimeout(() => {
          self.desktopLoading = false;
          const url = new URL(location.href);
          url.searchParams.delete('desktopStart');
          history.replaceState(null, '', url);
        }, 450);
      })
      .catch(function (error) { self.startupError = '工作台加载失败，' + (error.message || '请重试'); });
    this.notificationTimer = window.setInterval(function () { self.loadUnreadCount(); }, 30000);
    this.closeNotificationsOnOutsideClick = function (event) {
      if (!self.notificationOpen) return;
      var wrap = self.$el ? self.$el.querySelector('.notification-wrap') : null;
      if (wrap && !wrap.contains(event.target)) self.notificationOpen = false;
    };
    this.closeWorkspaceMenuOnOutsideClick = function (event) {
      if (!self.workspaceMenuOpen) return;
      var wrap = self.$el ? self.$el.querySelector('.workspace-switcher-wrap') : null;
      if (!wrap?.contains(event.target) && !self.$refs.workspaceMenu?.contains(event.target)) self.workspaceMenuOpen = false;
    };
    document.addEventListener('click', this.closeNotificationsOnOutsideClick);
    document.addEventListener('click', this.closeWorkspaceMenuOnOutsideClick);
    document.addEventListener('focusin', this.closeWorkspaceMenuOnOutsideClick);
    window.addEventListener('resize', this.positionWorkspaceMenu);
    window.addEventListener('keydown', function (event) {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        var input = document.querySelector('.global-search input') as HTMLInputElement | null;
        if (input) input.focus();
      }
      if (event.key === 'Escape' && self.workspaceMenuOpen) {
        self.workspaceMenuOpen = false;
        (self.$refs.workspaceTrigger as HTMLElement)?.focus({ preventScroll: true });
        return;
      }
      if (event.key === 'Escape') { self.modal = null; self.mobileSidebar = false; self.searchOpen = false; self.notificationOpen = false; }
    });
  },
  beforeUnmount: function () {
    if (this.notificationTimer) window.clearInterval(this.notificationTimer);
    if (this.closeNotificationsOnOutsideClick) document.removeEventListener('click', this.closeNotificationsOnOutsideClick);
    if (this.closeWorkspaceMenuOnOutsideClick) document.removeEventListener('click', this.closeWorkspaceMenuOnOutsideClick);
    document.removeEventListener('focusin', this.closeWorkspaceMenuOnOutsideClick);
    window.removeEventListener('resize', this.positionWorkspaceMenu);
    if (this.toastTimer) clearTimeout(this.toastTimer);
  },
  
});
</script>

<style scoped>
.startup-cover { position: fixed; inset: 0; z-index: 10000; display: grid; place-items: center; background: #faf9f5; }
.startup-card { width: min(360px, 85vw); padding: 28px; background: white; color: #20332b; border: 1px solid #e2ded4; border-radius: 12px; box-shadow: 0 3px 14px #2734260c; }
.startup-card .startup-progress { margin: 0; }
.startup-card button { cursor: pointer; padding: 7px 14px; }
</style>
