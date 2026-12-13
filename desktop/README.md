# 合流 AI 桌面客户端

Windows 安装版和单文件便携版均内置 Vue 工作台、Spring Boot 后端和 JDK 17。

## 启动与登录

打开客户端后，登录页由本机随机端口提供。提交账号时，客户端先打开本地账号库核对密码。验证成功后启动业务后端，登录页会显示当前阶段和百分比。工作台完成用户、工作空间和项目数据加载后显示 100%。退出客户端会关闭它启动的后端。

本地数据库与录音等数据位于 Electron 用户数据目录的 `service/data` 子目录，启动日志在同目录上一级的 `backend.log`。更新安装版前请退出旧版，以便安装程序备份旧账号库。便携版与安装版在同一 Windows 用户下使用相同的账号库。

## 开发与打包

在 `frontend` 运行 `npm ci` 和 `npm run build`。在 `backend` 运行 `.\mvnw.cmd package` 和 `.\scripts\sync-dist.ps1`。确认 `backend/dist/jdk-17` 已就位后，在 `desktop` 运行以下命令。

```powershell
npm ci
npm start
npm run dist
```

构建目录 `desktop/release` 中的 `合流 AI Setup <版本>.exe` 是安装程序，`合流 AI Portable <版本>.exe` 是可直接运行的便携版。

便携版每次启动都使用独立的临时解压目录。重复双击时，第二次启动会切回已有窗口，只清理自己解压的文件。打包后可在登录页再次双击同一个便携版，等第二次启动结束，再从原窗口登录以验证此行为。

## 使用外部后端

默认情况下，内置业务服务只监听本机的随机可用端口。用 `HELIU_API_BASE` 指定其他后端的完整 API 地址，或设置 `HELIU_NO_BACKEND=1` 使用已有服务（默认地址为 `http://127.0.0.1:8080/api/v1`）。连接已经运行的服务时直接验证账号，然后加载工作台。
