@echo off
rem 启动合流 AI · haiku.rag 检索服务
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start.ps1" %*
