# Git 上传命令记录

更新时间：2026-11-27

以下命令均在 `D:\competition` 目录下执行，用于提交并上传当前项目。命令中不保存 Git 账号、密码或访问令牌。

## 检查与提交

```powershell
cd D:\competition
git status --short --branch
git diff --check
git add -A
git commit -m "更新 AI 协同办公平台前后端与桌面端"
```

## 上传到 GitHub

```powershell
git push origin main
```

## 核对上传结果

```powershell
git fetch origin main
git status --short --branch
git rev-parse HEAD
git rev-parse origin/main
```

当最后两个提交哈希一致，且状态中不再显示 `ahead` 时，说明本地提交已经上传成功。
