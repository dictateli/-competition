'use strict';

// 负责在桌面客户端内启动 / 停止本地后端（backend/dist/app.jar）。
// 优先使用离线包自带的 jdk-17，与 dist/run.cmd 行为一致；没有时回退到系统 java。

const { spawn } = require('child_process');
const http = require('http');
const https = require('https');
const fs = require('fs');
const path = require('path');

function isLocalHost(hostname) {
  return hostname === 'localhost' || hostname === '127.0.0.1' || hostname === '::1';
}

function parseApiBase(apiBase) {
  let url;
  try {
    url = new URL(apiBase);
  } catch (e) {
    url = new URL('http://localhost:8080/api/v1');
  }
  const port = url.port ? Number(url.port) : (url.protocol === 'https:' ? 443 : 80);
  return { hostname: url.hostname, port, protocol: url.protocol };
}

class BackendManager {
  constructor({ backendDir, apiBase, healthTimeoutMs = 60000, logFile = null }) {
    this.backendDir = path.resolve(backendDir);
    const parsed = parseApiBase(apiBase);
    this.port = parsed.port;
    this.protocol = parsed.protocol;
    this.healthTimeoutMs = healthTimeoutMs;
    this.logFile = logFile;
    this.child = null;
  }

  jarPath() {
    return path.join(this.backendDir, 'app.jar');
  }

  javaPath() {
    const bin = process.platform === 'win32' ? 'java.exe' : 'java';
    const bundled = path.join(this.backendDir, 'jdk-17', 'bin', bin);
    if (fs.existsSync(bundled)) return bundled;
    return 'java';
  }

  available() {
    return fs.existsSync(this.jarPath());
  }

  start() {
    if (this.child) return;
    const args = ['-jar', this.jarPath(), '--server.port=' + this.port];

    let stdio = ['ignore', 'ignore', 'ignore'];
    if (this.logFile) {
      try {
        const out = fs.openSync(this.logFile, 'a');
        stdio = ['ignore', out, out];
      } catch (e) {
        // 日志打不开就静默，不阻塞启动
      }
    }

    this.child = spawn(this.javaPath(), args, {
      cwd: this.backendDir,
      windowsHide: true,
      stdio
    });
    this.child.on('exit', () => {
      this.child = null;
    });
  }

  isHealthy() {
    return new Promise((resolve) => {
      const mod = this.protocol === 'https:' ? https : http;
      const req = mod.get(
        { hostname: '127.0.0.1', port: this.port, path: '/actuator/health', timeout: 1500 },
        (res) => {
          res.resume();
          resolve(res.statusCode >= 200 && res.statusCode < 300);
        }
      );
      req.on('error', () => resolve(false));
      req.on('timeout', () => {
        req.destroy();
        resolve(false);
      });
    });
  }

  async waitForHealthy() {
    const deadline = Date.now() + this.healthTimeoutMs;
    while (Date.now() < deadline) {
      if (await this.isHealthy()) return true;
      await new Promise((r) => setTimeout(r, 500));
    }
    return false;
  }

  stop() {
    return new Promise((resolve) => {
      const child = this.child;
      this.child = null;
      if (!child) {
        resolve();
        return;
      }
      child.once('exit', () => resolve());
      child.kill();
      // 兜底：Windows 上 kill 不保证立即退出，超时后强杀
      setTimeout(() => {
        if (child.exitCode === null && !child.killed) {
          try { child.kill('SIGKILL'); } catch (e) { /* ignore */ }
        }
        resolve();
      }, 3000);
    });
  }
}

module.exports = { BackendManager, isLocalHost, parseApiBase };
