'use strict';

const { app, BrowserWindow, shell, dialog, ipcMain } = require('electron');
const path = require('path');
const fs = require('fs');
const { createStaticServer } = require('./static-server');
const { BackendManager } = require('./backend-manager');

// 后端地址：默认连本机后端；可用环境变量覆盖（远程后端、自定义端口等）
const API_BASE = (process.env.HELIU_API_BASE || '').replace(/\/+$/, '');
const NO_BACKEND =
  process.env.HELIU_NO_BACKEND === '1' ||
  process.env.HELIU_NO_BACKEND === 'true' ||
  process.env.HELIU_NO_BACKEND === 'yes';

let mainWindow = null;
let server = null;
let backend = null;
let backendStopStarted = false;
let busy = false;
let authenticated = false;

function frontendDist() {
  if (app.isPackaged) return path.join(process.resourcesPath, 'frontend-dist');
  return path.join(__dirname, '..', 'frontend', 'dist');
}

function backendDist() {
  if (app.isPackaged) return path.join(process.resourcesPath, 'backend-dist');
  return path.join(__dirname, '..', 'backend', 'dist');
}

function origin() {
  return 'http://127.0.0.1:' + server.port;
}

function prepareData() {
  const workDir = path.join(app.getPath('userData'), 'service');
  const target = path.join(workDir, 'data');
  if (fs.existsSync(target)) return workDir;

  const legacyDirs = [
    path.join(backendDist(), 'data'),
    path.join(app.getPath('appData'), 'heliu-ai-desktop', 'v103-backup', 'data')
  ];
  const old = legacyDirs.find(dir => fs.existsSync(path.join(dir, 'heliu.mv.db')));
  if (old) {
    if (fs.existsSync(path.join(old, 'heliu.lock.db'))) {
      throw new Error('请关闭旧版本后再迁移本地账号库');
    }
    fs.mkdirSync(workDir, { recursive: true });
    const stage = fs.mkdtempSync(path.join(workDir, 'migration-'));
    fs.cpSync(old, stage, { recursive: true });
    fs.renameSync(stage, target);
  }
  return workDir;
}

async function runningAt(url) {
  try {
    const response = await fetch(new URL('/actuator/health', url), { signal: AbortSignal.timeout(1800) });
    return response.ok && (await response.json()).status === 'UP';
  } catch {
    return false;
  }
}

ipcMain.handle('heliu:login', async (event, request) => {
  const sender = event.sender;
  const frame = event.senderFrame;
  if (sender !== mainWindow?.webContents || !frame || frame.parent ||
      new URL(frame.url).origin !== origin() || new URL(frame.url).pathname !== '/login.html') {
    return { ok: false, message: '请从登录窗口提交' };
  }
  if (busy) return { ok: false, message: '正在启动，请稍候' };
  if (typeof request?.username !== 'string' || !request.username.trim() ||
      typeof request.password !== 'string' || !request.password) {
    return { ok: false, message: '请输入账号和密码' };
  }
  const credentials = { username: request.username.trim(), password: request.password, registering: request.registering === true };
  if (credentials.registering && credentials.password.length < 6) {
    return { ok: false, message: '密码至少 6 位' };
  }
  const progress = (percent, label) => {
    if (!sender.isDestroyed()) sender.send('heliu:progress', { percent, label });
  };
  busy = true;
  try {
    progress(8, '正在打开账号服务');
    let base = backend?.apiBase || API_BASE;
    let action = credentials.registering ? 'register' : 'login';
    const local = !base || ['localhost', '127.0.0.1', '[::1]'].includes(new URL(base).hostname);
    if (!backend?.apiBase && local && !NO_BACKEND && (!base || !(await runningAt(base)))) {
      if (!backend) {
        backend = new BackendManager({
          backendDir: backendDist(),
          workDir: prepareData(),
          logFile: path.join(app.getPath('userData'), 'backend.log')
        });
      }
      const port = base ? Number(new URL(base).port || 80) : 0;
      base = await backend.start(credentials, port, progress);
      action = 'login'; // The local identity check already committed any new registration.
    } else {
      progress(20, '正在核对账号');
    }
    base = base || 'http://127.0.0.1:8080/api/v1';
    const response = await fetch(base + '/auth/' + action, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: credentials.username, password: credentials.password }),
      signal: AbortSignal.timeout(20000)
    });
    const payload = await response.json();
    if (!response.ok || !payload.success || !payload.data?.token) throw new Error(payload.message || '登录失败');
    authenticated = true;
    progress(90, '登录成功，正在加载工作台');
    return { ok: true, token: payload.data.token, apiBase: base };
  } catch (error) {
    const message = error.message === 'fetch failed' ? '无法连接账号服务，请检查后端地址后重试' : error.message;
    return { ok: false, message };
  } finally {
    busy = false;
  }
});

async function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1440,
    height: 900,
    minWidth: 1080,
    minHeight: 720,
    title: '合流 AI',
    backgroundColor: '#14211b',
    autoHideMenuBar: true,
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  });

  // 新窗口（target=_blank 等）交给系统浏览器，不在应用内新开窗口
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });

  // 页面跳转到应用之外的地址时，交给系统浏览器
  mainWindow.webContents.on('will-navigate', (event, url) => {
    const target=new URL(url);
    if (target.origin===origin() && target.pathname==='/app.html' && !authenticated) { event.preventDefault(); return; }
    if (target.origin!==origin()) {
      event.preventDefault();
      if (/^https?:/.test(target.protocol)) shell.openExternal(url);
    }
  });

  mainWindow.once('ready-to-show', () => mainWindow.show());
  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  const appUrl = origin() + '/login.html';
  await mainWindow.loadURL(appUrl);
}

if (!app.requestSingleInstanceLock()) app.quit();
else app.whenReady().then(async () => {
  const dist = frontendDist();
  if (!fs.existsSync(path.join(dist, 'login.html'))) {
    dialog.showErrorBox(
      '缺少前端构建产物',
      '未找到 frontend/dist/login.html。\n请先在 frontend 目录执行 npm run build，再启动桌面客户端。'
    );
    app.quit();
    return;
  }

  // 1) 本地静态服务托管 frontend/dist（随机空闲端口）
  server = createStaticServer(dist, () => authenticated);
  let port;
  try {
    port = await server.listen(0, '127.0.0.1');
  } catch (e) {
    dialog.showErrorBox('启动失败', '本地静态服务无法启动：' + (e && e.message ? e.message : e));
    app.quit();
    return;
  }
  server.port = port;

  await createWindow();

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
}).catch((err) => {
  dialog.showErrorBox('启动失败', err && err.stack ? err.stack : String(err));
  app.quit();
});

app.on('second-instance',()=>{if(mainWindow){if(mainWindow.isMinimized())mainWindow.restore();mainWindow.focus();}});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});

// 退出前关闭后端，避免残留 java 进程
app.on('before-quit', (event) => {
  if (backend && backend.child && !backendStopStarted) {
    backendStopStarted = true;
    event.preventDefault();
    backend.stop().finally(() => app.quit());
  }
});
