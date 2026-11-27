# 合流 AI · haiku.rag 检索服务

这是合流 AI 的 Python RAG sidecar。它负责文档解析、向量化、混合检索、
带页码引用的问答和索引生命周期管理，业务鉴权与最终权限判断仍由 Java
后端负责。

## 能力

- Docling 解析原始 PDF、Office 和文本文件，保留页码与章节结构。
- haiku.rag 提供向量检索、重排和基于原文的问答。
- 每个 workspace 使用独立 LanceDB，URI 固定为
  `heliu://<workspace>/<doc_id>`，避免跨工作空间检索。
- 同一 `workspace + doc_id` 重复上传时替换旧索引，可安全重试。
- 支持文档列表、单篇删除、批量删除和基础索引统计。
- 提供存活、就绪和依赖状态检查，以及可选服务访问密钥。
- 上传限额、解析超时、问答并发和日志级别均可通过环境变量配置。

## 环境要求

1. Windows 10/11。
2. Python 3.12 或更高版本。若仓库内已存在 `python312/`（打包了内置 Python 3.12 + 全部依赖），
   启动脚本会**优先使用它**：目标机器无需安装 Python、无需联网、无需 `pip install`。
3. Ollama，并提前下载以下模型：

```powershell
ollama pull qwen3-embedding:4b
ollama pull qwen3:8b
```

本服务使用 `haiku-rag-slim[docling]`，只安装文档解析和核心检索所需组件。
首次安装仍会下载 Docling 相关依赖，耗时和体积较大。

## 启动

```powershell
cd D:\competition\rag-service
Copy-Item .env.example .env
.\scripts\start.cmd
```

也可以直接双击 `scripts\start.cmd`。首次启动会自动创建 `.venv` 并安装依赖。

常用参数：

```powershell
.\scripts\start.ps1 -CheckOnly       # 只检查 Python、依赖和 Ollama
.\scripts\start.ps1 -Port 8001       # 修改端口
.\scripts\start.ps1 -Reinstall       # 重建依赖环境
.\scripts\start.ps1 -Dev             # 安装 pytest 和 ruff
```

启动后：

- 服务信息：<http://localhost:8000/>
- 健康检查：<http://localhost:8000/health>
- 就绪检查：<http://localhost:8000/readyz>
- 接口文档：<http://localhost:8000/docs>

## 配置

服务会自动读取 `rag-service/.env`。已经有值的系统环境变量不会被 `.env`
覆盖。

| 变量 | 默认值 | 说明 |
|---|---|---|
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Ollama 地址 |
| `HELIU_RAG_DATA_DIR` | `rag-service/data` | LanceDB 数据目录 |
| `HELIU_RAG_INGEST_TIMEOUT` | `600` | 单文档解析超时，单位秒 |
| `HELIU_RAG_ASK_CONCURRENCY` | `2` | 同时执行的大模型问答数 |
| `HELIU_RAG_MAX_UPLOAD_MB` | `50` | 单文件上限，单位 MiB |
| `HELIU_RAG_API_KEY` | 空 | 非空时启用 Bearer/X-API-Key 鉴权 |
| `HELIU_RAG_CORS_ORIGINS` | 空 | 允许跨域的前端地址，逗号分隔 |
| `HELIU_RAG_REQUIRED_MODELS` | `qwen3-embedding:4b,qwen3:8b` | 就绪检查要求的模型 |
| `HELIU_RAG_LOG_LEVEL` | `INFO` | 日志级别 |
| `HELIU_RAG_PORT` | `8000` | 默认监听端口 |

启用访问密钥后，健康检查和接口文档保持公开，其余接口需要：

```http
Authorization: Bearer <HELIU_RAG_API_KEY>
```

或：

```http
X-API-Key: <HELIU_RAG_API_KEY>
```

## API

| 方法 | 路径 | 用途 |
|---|---|---|
| `GET` | `/health` | 依赖、模型和工作空间状态 |
| `GET` | `/livez` | 进程存活检查 |
| `GET` | `/readyz` | Ollama、模型和数据是否就绪 |
| `POST` | `/ingest` | 上传并解析文档 |
| `POST` | `/search` | 检索相关片段 |
| `POST` | `/ask` | 基于文档回答问题 |
| `GET` | `/documents` | 列出工作空间文档 |
| `DELETE` | `/documents/{doc_id}` | 删除单篇文档 |
| `POST` | `/documents/delete` | 批量删除文档 |
| `GET` | `/stats` | 文档和页数统计 |

### 上传文档

```powershell
curl.exe -X POST http://localhost:8000/ingest `
  -F "file=@D:\data\customer-feedback.pdf" `
  -F "workspace=ws-demo" `
  -F "doc_id=doc-feedback-001" `
  -F "title=客户反馈报告"
```

上传成功后返回 haiku 文档 ID、稳定的合流 URI、页数、耗时和是否发生纯文本
降级。调用方应保存 `heliu_doc_id`；后续检索、问答和删除都以它作为文档边界。

### 检索

```http
POST /search
Content-Type: application/json

{
  "workspace": "ws-demo",
  "query": "客户对数据导出有哪些意见？",
  "document_ids": ["doc-feedback-001"],
  "limit": 5
}
```

`document_ids` 为空时检索当前 workspace 的全部文档；非空时只允许指定文档，
便于 Java 后端把已经校验过的权限范围传给本服务。

### 问答

```http
POST /ask
Content-Type: application/json

{
  "workspace": "ws-demo",
  "question": "哪些问题会影响客户续约？",
  "document_ids": ["doc-feedback-001"]
}
```

响应中的每条引用包含 `source_id`、`source_name`、`location`、`score`、
`uri` 和 `content`，可直接映射到合流 AI 的 `AiCitation`。

### 删除

```http
DELETE /documents/doc-feedback-001?workspace=ws-demo
```

批量删除：

```http
POST /documents/delete
Content-Type: application/json

{
  "workspace": "ws-demo",
  "document_ids": ["doc-001", "doc-002"]
}
```

## 与 Java 后端集成

Java 后端应在文档上传、知识检索和问答处调用本服务，并把当前用户已经通过
权限校验的 `workspace` 与 `document_ids` 显式传入。不要直接信任前端提交的
workspace。

推荐环境变量：

```powershell
$env:HELIU_RAG_BASE_URL='http://localhost:8000'
$env:HELIU_RAG_API_KEY='与 rag-service/.env 保持一致'
```

建议映射关系：

| Java 领域对象 | RAG 字段 |
|---|---|
| `WorkspaceContext.current()` | `workspace` |
| `DocumentEntity.id` | `doc_id` / `document_ids` |
| `DocumentEntity.name` | `title` |
| 已上传文件 | `file` |
| Tika 提取正文 | `text`，作为 Docling 失败时的降级内容 |
| `AiCitation.documentId` | `citation.source_id` |
| `AiCitation.location` | `citation.location` |
| `AiCitation.confidence` | `citation.score` |

## 数据与安全边界

- 数据目录结构为 `data/<workspace>/knowledge.lancedb`。
- 所有文档 URI 使用 `heliu://<workspace>/<doc_id>`。
- `doc_id` 经过字符白名单校验后才进入 LanceDB 过滤表达式。
- 列表接口只返回当前 workspace 前缀的文档 URI。
- 单篇和批量删除都先解析稳定 URI，再按 haiku 文档 ID 删除。
- 文本抽取和向量化是内部能力；最终越权判断仍由 Java 业务服务完成。

## 测试

```powershell
.\scripts\start.ps1 -Dev -CheckOnly
.\.venv\Scripts\python.exe -m pytest
.\.venv\Scripts\python.exe -m ruff check app tests
```

测试使用伪造的 haiku 客户端，不需要启动 Ollama。

## 排错

`/health` 返回 `degraded` 时，先检查 Ollama 是否运行，以及
`/api/tags` 中是否存在配置的两个模型。`/readyz` 返回 503 表示服务进程
正常，但当前不能可靠完成向量化或问答。

如果修改了 embedding 模型或 `vector_dim`，必须重建已有 workspace 索引，
否则查询维度会不匹配：

```powershell
Remove-Item -LiteralPath .\data\<workspace> -Recurse
```

这不是普通服务重启步骤。只有确认需要重建向量后才能执行。
