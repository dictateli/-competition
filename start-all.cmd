@echo off
setlocal
chcp 65001 >nul
set "ROOT=%~dp0"

echo ==============================================
echo   合流 AI · 一键启动（前端 + 后端）
echo ==============================================
echo.

rem ---------- 检查 Node.js ----------
where node >nul 2>nul
if errorlevel 1 (
    echo [错误] 未找到 Node.js，请先安装 Node 18 或更高版本。
    echo        下载地址：https://nodejs.org/
    echo.
    pause
    exit /b 1
)

rem ---------- 检查后端离线包 ----------
if not exist "%ROOT%backend\dist\app.jar" (
    echo [错误] 找不到后端离线包 backend\dist\app.jar
    echo        请确认 backend\dist\ 目录完整。
    echo.
    pause
    exit /b 1
)

rem ---------- 检查前端依赖 ----------
if not exist "%ROOT%frontend\node_modules" (
    echo [提示] 前端依赖 node_modules 不存在，正在执行 npm install（需联网，仅一次）...
    pushd "%ROOT%frontend"
    call npm install
    set "INSTALL_ERR=%errorlevel%"
    popd
    if not "%INSTALL_ERR%"=="0" (
        echo [错误] npm install 失败，请检查网络后重试。
        echo.
        pause
        exit /b 1
    )
)

echo [1/3] 启动后端（backend\dist\run.cmd，端口 8080，约 20~60 秒就绪）...
start "合流AI-后端 :8080" /D "%ROOT%backend\dist" cmd /k run.cmd

echo [2/3] 启动前端（Vite 开发服务器，端口 5173）...
start "合流AI-前端 :5173" /D "%ROOT%frontend" cmd /k npm run dev

echo [3/3] 等待前端就绪后自动打开浏览器...
powershell -NoProfile -Command ^
  "for ($i=0; $i -lt 30; $i++) { try { $r = Invoke-WebRequest -Uri 'http://localhost:5173/' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200) { break } } catch { Start-Sleep 1 } }; Start-Process 'http://localhost:5173/'"

echo.
echo ----------------------------------------------------
echo   已启动：
echo     前端  http://localhost:5173/      （已自动打开浏览器）
echo     后端  http://localhost:8080/      （Swagger: /swagger-ui.html）
echo   登录账号：linran / heliu123   zhao / heliu123   demo / demo1234
echo.
echo   关闭方法：分别关闭「合流AI-后端」和「合流AI-前端」两个黑色窗口。
echo ----------------------------------------------------
echo.
pause
