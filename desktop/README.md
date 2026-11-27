# 合流 AI 桌面客户端

把前端（Vue 3）与后端（Spring Boot）装进一个 Windows 桌面窗口，双击即可使用：
自动拉起本地后端、自动托管前端、自动连上 `http://localhost:8080/api/v1`。
关闭窗口时自动停掉后端，不残留 java 进程。

## 前置条件

- Node.js 18+（与前端一致）
- 首次 `npm install` 需要联网下载 Electron（约 100 MB，仅一次）

## 启动（开发/演示用）

```powershell
# 1) 先构建前端，确保 frontend/dist 是最新产物
cd D:\competition\frontend
npm run build

# 2) 安装并启动桌面客户端
cd D:\competition\desktop
npm install
npm start
```

启动后客户端会做三件事：

1. 在后台启动本地后端 `backend/dist/app.jar`（优先用自带 `jdk-17`）；
2. 在 `127.0.0.1` 随机空闲端口起一个本地静态服务，托管 `frontend/dist`；
3. 打开桌面窗口，加载登录页并注入后端地址。

> 为什么用本地静态服务而不是 `file://`：`file://` 下不同 HTML 页面可能拿到不同的
> 会话存储（sessionStorage），会导致登录后 token 丢失；走本地 http 则和 Web 版行为
> 完全一致。

## 连接后端的方式

| 场景 | 设置 |
|---|---|
| 默认：连本机后端并自动启动 | 什么都不用设 |
| 连本机后端，但不要自动启动 | `HELIU_NO_BACKEND=1` |
| 连远程后端 | `HELIU_API_BASE=http://192.168.1.10:8080/api/v1` |

只有 `HELIU_API_BASE` 的主机是 `localhost` / `127.0.0.1` 时，客户端才会尝试自动
启动本地后端；指向远程地址时只连接、不启动。示例（PowerShell）：

```powershell
$env:HELIU_NO_BACKEND = '1'
$env:HELIU_API_BASE = 'http://192.168.1.10:8080/api/v1'
npm start
```

## 打包成独立 exe（可选）

需要联网下载 electron-builder 及其打包工具：

```powershell
cd D:\competition\desktop
npm run dist
```

产物在 `desktop/release/`：

- `合流 AI-<版本>-portable.exe` —— 单文件便携版，双击即用
- `合流 AI Setup <版本>.exe` —— 安装版

打包会把 `frontend/dist` 和 `backend/dist`（含自带 JDK 17，但不含 H2 数据，首次启动
自动重建演示数据）一起打进去，因此 exe 体积较大、但完全离线可用。

## 目录结构

```text
desktop/
├─ main.js               # 主进程：窗口、静态服务、后端生命周期
├─ backend-manager.js    # 启动 / 健康检查 / 停止本地后端
├─ static-server.js      # 托管 frontend/dist 的极简静态服务
├─ preload.js            # 通过 contextBridge 暴露桌面端信息
├─ package.json          # electron + electron-builder 配置
└─ README.md
```

## 排错

- **提示“缺少前端构建产物”**：先在 `frontend` 目录执行 `npm run build`。
- **后端没起来、窗口显示离线演示**：查看日志
  `%APPDATA%\heliu-ai-desktop\backend.log`；也可手动运行
  `backend\dist\run.cmd` 确认后端本身能正常启动。
- **端口占用**：默认连 8080；若 8080 已被占用，设
  `HELIU_API_BASE=http://localhost:9090/api/v1` 并保证后端以 9090 启动。
- **登录后仍是离线数据**：确认后端已就绪（`http://localhost:8080/actuator/health`
  返回 UP），再重新登录。
