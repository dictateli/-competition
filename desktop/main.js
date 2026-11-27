'use strict';

const { app, BrowserWindow, shell, dialog } = require('electron');
const path = require('path');
const fs = require('fs');
const { createStaticServer } = require('./static-server');
const { BackendManager, isLocalHost } = require('./backend-manager');

// 后端地址：默认连本机后端；可用环境变量覆盖（远程后端、自定义端口等）
const API_BASE = (process.env.HELIU_API_BASE || 'http://localhost:8080/api/v1').replace(/\/+$/, '');
const NO_BACKEND =
  process.env.HELIU_NO_BACKEND === '1' ||
  process.env.HELIU_NO_BACKEND === 'true' ||
  process.env.HELIU_NO_BACKEND === 'yes';

let mainWindow = null;
let server = null;
let backend = null;
let backendStopStarted = false;

function frontendDist() {
  if (app.isPackaged) return path.join(process.resourcesPath, 'frontend-dist');
  return path.join(__dirname, '..', 'frontend', 'dist');
}

function backendDist() {
  if (app.isPackaged) return path.join(process.resourcesPath, 'backend-dist');
  return path.join(__dirname, '..', 'backend', 'dist');
}

function isAppUrl(url) {
  // 静态服务只监听 127.0.0.1，登录后跳转到 app.html 仍是同源导航
  return url.startsWith('http://127.0.0.1') || url.startsWith('http://localhost');
}

async function startBackendIfNeeded() {
  let hostname;
  try {
    hostname = new URL(API_BASE).hostname;
  } catch (e) {
    hostname = 'localhost';
  }
  // 只有本地后端才自动拉起；指向远程地址时只连不启
  if (NO_BACKEND || !isLocalHost(hostname)) return;

  backend = new BackendManager({
    backendDir: backendDist(),
    apiBase: API_BASE,
    logFile: path.join(app.getPath('userData'), 'backend.log')
  });
  if (!backend.available()) return;
  backend.start();
  // 不阻塞窗口打开：前端在后端未就绪时会自动回退到演示数据，
  // 后端起来后用户刷新或重新登录即可拿到实时数据。
  backend.waitForHealthy();
}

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
    if (!isAppUrl(url)) {
      event.preventDefault();
      shell.openExternal(url);
    }
  });

  mainWindow.once('ready-to-show', () => mainWindow.show());
  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  const appUrl = 'http://127.0.0.1:' + server.port + '/login.html?api=' + encodeURIComponent(API_BASE);
  await mainWindow.loadURL(appUrl);
}

app.whenReady().then(async () => {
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
  server = createStaticServer(dist);
  let port;
  try {
    port = await server.listen(0, '127.0.0.1');
  } catch (e) {
    dialog.showErrorBox('启动失败', '本地静态服务无法启动：' + (e && e.message ? e.message : e));
    app.quit();
    return;
  }
  server.port = port;

  // 2) 需要且可用时拉起本地后端（不阻塞窗口）
  startBackendIfNeeded();

  // 3) 打开窗口
  await createWindow();

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
}).catch((err) => {
  dialog.showErrorBox('启动失败', err && err.stack ? err.stack : String(err));
  app.quit();
});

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
