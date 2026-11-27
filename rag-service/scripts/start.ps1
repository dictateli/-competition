# 启动合流 AI · haiku.rag 检索服务（Windows）
#
# 用法：
#   .\start.ps1                  # 首次自动创建 .venv 并安装依赖
#   .\start.ps1 -Reinstall       # 强制重装依赖
#   .\start.ps1 -Port 8001       # 换端口
#   .\start.ps1 -CheckOnly       # 只做 Python、依赖与 Ollama 自检
#   .\start.ps1 -Dev             # 安装测试和 lint 工具
param(
    [int]$Port = 0,
    [switch]$Reinstall,
    [switch]$CheckOnly,
    [switch]$Dev,
    [switch]$SkipOllamaCheck
)

$ErrorActionPreference = 'Stop'
$serviceRoot = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $serviceRoot

function Import-ServiceDotEnv {
    $envFile = Join-Path $serviceRoot '.env'
    if (-not (Test-Path -LiteralPath $envFile)) { return }

    foreach ($line in Get-Content -LiteralPath $envFile) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
        $index = $trimmed.IndexOf('=')
        if ($index -lt 1) { continue }
        $name = $trimmed.Substring(0, $index).Trim()
        $value = $trimmed.Substring($index + 1).Trim().Trim('"').Trim("'")
        if (-not [Environment]::GetEnvironmentVariable($name, 'Process')) {
            [Environment]::SetEnvironmentVariable($name, $value, 'Process')
        }
    }
}

function Resolve-PythonLauncher {
    $py = Get-Command py -ErrorAction SilentlyContinue
    if ($py) {
        & $py.Source -3.12 -c "import sys" 2>$null
        if ($LASTEXITCODE -eq 0) {
            return [pscustomobject]@{ Command = $py.Source; Arguments = @('-3.12') }
        }
    }

    $python = Get-Command python -ErrorAction SilentlyContinue
    if ($python) {
        & $python.Source -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 12) else 1)" 2>$null
        if ($LASTEXITCODE -eq 0) {
            return [pscustomobject]@{ Command = $python.Source; Arguments = @() }
        }
    }
    throw '未找到 Python 3.12+，请先安装：https://www.python.org/downloads/'
}

Import-ServiceDotEnv
$effectivePort = if ($Port -gt 0) {
    $Port
} elseif ($env:HELIU_RAG_PORT) {
    [int]$env:HELIU_RAG_PORT
} else {
    8000
}

# 优先使用随项目打包的 Python 3.12（python312\），实现离线运行、无需系统安装
$bundledPython = Join-Path $serviceRoot 'python312\python.exe'
$venvPython = if (Test-Path -LiteralPath $bundledPython) {
    $bundledPython
} else {
    Join-Path $serviceRoot '.venv\Scripts\python.exe'
}
if ($Reinstall -and (Test-Path -LiteralPath '.venv')) {
    Write-Host '删除旧的虚拟环境 .venv ...' -ForegroundColor Yellow
    Remove-Item -LiteralPath '.venv' -Recurse -Force
}

if (-not (Test-Path -LiteralPath $venvPython)) {
    Write-Host '创建虚拟环境 .venv（需要 Python 3.12+）...' -ForegroundColor Cyan
    $launcher = Resolve-PythonLauncher
    & $launcher.Command @($launcher.Arguments) -m venv .venv
    if ($LASTEXITCODE -ne 0) {
        throw '创建虚拟环境失败，请检查 Python 3.12+ 安装'
    }
}

$pythonVersion = & $venvPython -c "import sys; print(f'{sys.version_info.major}.{sys.version_info.minor}')"
if ([version]$pythonVersion -lt [version]'3.12') {
    throw "当前虚拟环境使用 Python $pythonVersion；haiku.rag 要求 Python 3.12+。请删除 .venv 后重试。"
}

& $venvPython -c "import haiku.rag, fastapi, uvicorn, dotenv" 2>$null
if ($LASTEXITCODE -ne 0) {
    Write-Host '安装依赖（首次约需下载数百 MB，含 Docling 解析器）...' -ForegroundColor Cyan
    & $venvPython -m pip install --upgrade pip
    $requirements = if ($Dev) { 'requirements-dev.txt' } else { 'requirements.txt' }
    & $venvPython -m pip install -r $requirements
    if ($LASTEXITCODE -ne 0) {
        throw '依赖安装失败，请检查网络或代理设置'
    }
}

Write-Host ''
Write-Host '启动前自检：' -ForegroundColor Cyan
Write-Host ("  [OK]   Python " + $pythonVersion) -ForegroundColor Green
& $venvPython -c "import haiku.rag" 2>$null
if ($LASTEXITCODE -eq 0) {
    Write-Host '  [OK]   haiku.rag 依赖已安装' -ForegroundColor Green
} else {
    throw 'haiku.rag 依赖不可用，请使用 -Reinstall 重装'
}

if (-not $SkipOllamaCheck) {
    $ollamaBaseUrl = if ($env:OLLAMA_BASE_URL) {
        $env:OLLAMA_BASE_URL.TrimEnd('/')
    } else {
        'http://localhost:11434'
    }
    $requiredModels = if ($env:HELIU_RAG_REQUIRED_MODELS) {
        $env:HELIU_RAG_REQUIRED_MODELS.Split(',') | ForEach-Object { $_.Trim() }
    } else {
        @('qwen3-embedding:4b', 'qwen3:8b')
    }

    try {
        $ollama = Invoke-RestMethod -Uri ($ollamaBaseUrl + '/api/tags') -TimeoutSec 3
        $installedModels = @($ollama.models | ForEach-Object { $_.name })
        Write-Host ("  [OK]   Ollama " + $ollamaBaseUrl) -ForegroundColor Green
        foreach ($required in $requiredModels) {
            if ($installedModels -contains $required) {
                Write-Host ("  [OK]   模型 " + $required) -ForegroundColor Green
            } else {
                Write-Host ("  [MISS] 缺少模型 " + $required + "，请执行：ollama pull " + $required) -ForegroundColor Yellow
            }
        }
    } catch {
        Write-Host ("  [WARN] 连不上 Ollama（" + $ollamaBaseUrl + "），请先启动 Ollama 客户端") -ForegroundColor Yellow
    }
}

if ($CheckOnly) {
    Write-Host ''
    Write-Host '自检完成，未启动服务。' -ForegroundColor Green
    exit 0
}

Write-Host ''
Write-Host ("服务地址：http://localhost:" + $effectivePort + "   接口文档：http://localhost:" + $effectivePort + "/docs") -ForegroundColor Green
Write-Host '按 Ctrl+C 停止。' -ForegroundColor DarkGray
Write-Host ''

& $venvPython -m uvicorn app.main:app --host 0.0.0.0 --port $effectivePort --workers 1
