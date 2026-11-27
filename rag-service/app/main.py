"""合流 AI · haiku.rag 检索服务。

这是供 Spring Boot 后端调用的内部 Python sidecar。每个 workspace 使用
独立的 LanceDB 目录，文档 URI 固定为 ``heliu://<workspace>/<doc_id>``，
从而让检索、问答和删除都具备稳定且可验证的工作空间边界。
"""

from __future__ import annotations

import asyncio
import logging
import os
import re
import secrets
import shutil
import tempfile
import time
import uuid
from contextvars import ContextVar
from pathlib import Path
from typing import Any, Iterable, Optional

import httpx
from dotenv import load_dotenv
from fastapi import FastAPI, File, Form, HTTPException, Query, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from haiku.rag.client import HaikuRAG
from pydantic import BaseModel, Field

SERVICE_VERSION = "1.1.0"
SERVICE_ROOT = Path(__file__).resolve().parent.parent

# .env 用于本地部署；系统环境变量优先，不会覆盖已有配置。
load_dotenv(SERVICE_ROOT / ".env", override=False)

logging.basicConfig(
    level=os.getenv("HELIU_RAG_LOG_LEVEL", "INFO").upper(),
    format="%(asctime)s %(levelname)s %(name)s [%(request_id)s] %(message)s",
)
log = logging.getLogger("heliu.rag")


def _env_int(name: str, default: int, minimum: int = 1) -> int:
    try:
        return max(minimum, int(os.getenv(name, str(default))))
    except ValueError:
        return default


def _env_float(name: str, default: float, minimum: float = 0.1) -> float:
    try:
        return max(minimum, float(os.getenv(name, str(default))))
    except ValueError:
        return default


DATA_DIR = Path(os.getenv("HELIU_RAG_DATA_DIR", SERVICE_ROOT / "data")).resolve()
OLLAMA_BASE_URL = os.getenv(
    "OLLAMA_BASE_URL", os.getenv("HELIU_OLLAMA_BASE_URL", "http://localhost:11434")
).rstrip("/")
INGEST_TIMEOUT_S = _env_float("HELIU_RAG_INGEST_TIMEOUT", 600.0)
ASK_CONCURRENCY = _env_int("HELIU_RAG_ASK_CONCURRENCY", 2)
MAX_UPLOAD_BYTES = _env_int("HELIU_RAG_MAX_UPLOAD_MB", 50) * 1024 * 1024
API_KEY = os.getenv("HELIU_RAG_API_KEY", "").strip()
ASK_MODEL = os.getenv("HELIU_RAG_ASK_MODEL", "ollama/qwen3:8b").strip()
REQUIRED_MODELS = tuple(
    item.strip()
    for item in os.getenv(
        "HELIU_RAG_REQUIRED_MODELS", "qwen3-embedding:4b,qwen3:8b"
    ).split(",")
    if item.strip()
)
CORS_ORIGINS = tuple(
    item.strip()
    for item in os.getenv("HELIU_RAG_CORS_ORIGINS", "").split(",")
    if item.strip()
)

_WS_RE = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
_ID_RE = re.compile(r"^[A-Za-z0-9_.:-]{1,128}$")
_REQUEST_ID_RE = re.compile(r"^[A-Za-z0-9_.:-]{1,128}$")

# 每个 workspace 一把写锁：LanceDB 允许并发读，但写入串行更稳。
_locks: dict[str, asyncio.Lock] = {}
_locks_guard = asyncio.Lock()
# ask 会调用大模型，限制并发，避免把 Ollama 打满。
_ask_semaphore = asyncio.Semaphore(ASK_CONCURRENCY)
_request_id_context: ContextVar[str] = ContextVar("heliu_request_id", default="-")


class RequestIdFilter(logging.Filter):
    """为日志补齐 request_id，后台任务没有请求上下文时使用短横线。"""

    def filter(self, record: logging.LogRecord) -> bool:
        record.request_id = _request_id_context.get()
        return True


for handler in logging.getLogger().handlers:
    handler.addFilter(RequestIdFilter())


def _workspace(value: str) -> str:
    value = (value or "").strip()
    if not _WS_RE.fullmatch(value):
        raise HTTPException(
            status_code=400,
            detail="workspace 只允许 1-64 位字母、数字、下划线和短横线",
        )
    return value


def _doc_id(value: str) -> str:
    value = (value or "").strip()
    if not _ID_RE.fullmatch(value):
        raise HTTPException(
            status_code=400,
            detail="doc_id 只允许 1-128 位字母、数字、点、冒号、下划线和短横线",
        )
    return value


def _normalize_doc_ids(values: Iterable[str]) -> list[str]:
    normalized: list[str] = []
    seen: set[str] = set()
    for value in values:
        doc_id = _doc_id(str(value))
        if doc_id not in seen:
            seen.add(doc_id)
            normalized.append(doc_id)
    return normalized


def _uri(workspace: str, doc_id: str) -> str:
    return f"heliu://{workspace}/{doc_id}"


def _db_path(workspace: str) -> Path:
    path = DATA_DIR / workspace / "knowledge.lancedb"
    path.parent.mkdir(parents=True, exist_ok=True)
    return path


async def _workspace_lock(workspace: str) -> asyncio.Lock:
    async with _locks_guard:
        lock = _locks.get(workspace)
        if lock is None:
            lock = asyncio.Lock()
            _locks[workspace] = lock
        return lock


def _uri_filter(workspace: str, doc_ids: Optional[Iterable[str]]) -> Optional[str]:
    """把 contextIds 变成 LanceDB 的 uri 过滤表达式。

    haiku.rag 的 filter 会原样进入查询引擎，因此 doc_id 必须先经过白名单校验。
    """
    if not doc_ids:
        return None
    clauses = [
        f"uri = '{_uri(workspace, _doc_id(str(doc)))}'"
        for doc in _normalize_doc_ids(doc_ids)
    ]
    return f"({' OR '.join(clauses)})" if clauses else None


def _page_numbers(obj: Any) -> list[int]:
    pages = getattr(obj, "page_numbers", None)
    if not pages:
        return []
    if not isinstance(pages, (list, tuple, set)):
        pages = [pages]
    result: list[int] = []
    for page in pages:
        try:
            number = int(page)
        except (TypeError, ValueError):
            continue
        if number > 0 and number not in result:
            result.append(number)
    return result


def _location(obj: Any) -> str:
    pages = _page_numbers(obj)
    headings = None
    for attr in ("headings", "section_headings", "section", "headings_path"):
        value = getattr(obj, attr, None)
        if value:
            headings = value
            break
    parts: list[str] = []
    if pages:
        parts.append("第 " + "、".join(str(page) for page in pages) + " 页")
    if headings:
        if isinstance(headings, (list, tuple)):
            parts.append(" › ".join(str(item) for item in headings if item))
        else:
            parts.append(str(headings))
    return " · ".join(parts) if parts else "正文片段"


def _heliu_doc_id(obj: Any, workspace: str) -> Optional[str]:
    meta = getattr(obj, "document_meta", None)
    if not isinstance(meta, dict):
        meta = getattr(obj, "metadata", None)
    if isinstance(meta, dict):
        meta_workspace = meta.get("heliu_workspace")
        if meta_workspace and str(meta_workspace) != workspace:
            return None
        value = meta.get("heliu_doc_id")
        if value and _ID_RE.fullmatch(str(value)):
            return str(value)
    uri = getattr(obj, "document_uri", None) or getattr(obj, "uri", None)
    prefix = f"heliu://{workspace}/"
    if isinstance(uri, str) and uri.startswith(prefix):
        return uri[len(prefix):]
    return None


def _document_metadata(doc: Any) -> dict[str, Any]:
    metadata = getattr(doc, "metadata", None)
    return metadata if isinstance(metadata, dict) else {}


async def _ollama_models() -> tuple[bool, list[str]]:
    try:
        async with httpx.AsyncClient(timeout=3.0) as client:
            response = await client.get(f"{OLLAMA_BASE_URL}/api/tags")
            response.raise_for_status()
            payload = response.json()
            models = payload.get("models", []) if isinstance(payload, dict) else []
            names = sorted(
                str(item.get("name"))
                for item in models
                if isinstance(item, dict) and item.get("name")
            )
            return True, names
    except Exception:
        return False, []


async def _ollama_ok() -> bool:
    reachable, _ = await _ollama_models()
    return reachable


async def _read_upload(file: UploadFile) -> bytes:
    """分块读取上传内容，避免超过限额后继续把大文件留在内存中。"""
    chunks: list[bytes] = []
    total = 0
    while True:
        chunk = await file.read(1024 * 1024)
        if not chunk:
            break
        total += len(chunk)
        if total > MAX_UPLOAD_BYTES:
            limit_mb = MAX_UPLOAD_BYTES // (1024 * 1024)
            raise HTTPException(
                status_code=413, detail=f"文件超过 {limit_mb} MiB 上限"
            )
        chunks.append(chunk)
    return b"".join(chunks)


async def _get_document_by_uri(client: HaikuRAG, uri: str) -> Any:
    try:
        return await client.get_document_by_uri(uri)
    except Exception as exc:
        # haiku.rag 在不同版本中可能用 None 或专用异常表示“未找到”。
        log.debug("未找到已有文档 uri=%s: %s", uri, exc)
        return None


async def _delete_quietly(client: HaikuRAG, document_id: str) -> None:
    try:
        await client.delete_document(document_id)
    except Exception:
        log.warning("回滚临时文档失败 document_id=%s", document_id, exc_info=True)


async def _cleanup_created(workspace: str, document_id: Optional[str]) -> None:
    if not document_id:
        return
    try:
        async with HaikuRAG(str(_db_path(workspace)), create=True) as client:
            await _delete_quietly(client, document_id)
    except Exception:
        log.warning(
            "打开索引执行回滚失败 workspace=%s document_id=%s",
            workspace,
            document_id,
            exc_info=True,
        )


def _document_page_count(document: Any) -> Optional[int]:
    try:
        docling_document = document.get_docling_document()
        pages = getattr(docling_document, "pages", None)
        if isinstance(pages, (dict, list, tuple)):
            return len(pages) or None
    except Exception:
        log.debug("无法读取文档页数", exc_info=True)
    return None


class IngestResponse(BaseModel):
    document_id: str
    heliu_doc_id: str
    uri: str
    title: Optional[str] = None
    fallback: bool = False
    pages: Optional[int] = None
    elapsed_ms: int


class SearchRequest(BaseModel):
    workspace: str = Field(min_length=1, max_length=64)
    query: str = Field(min_length=1, max_length=4000)
    limit: int = Field(default=5, ge=1, le=50)
    document_ids: list[str] = Field(default_factory=list, max_length=200)


class SearchHit(BaseModel):
    document_id: Optional[str] = None
    haiku_document_id: Optional[str] = None
    chunk_id: Optional[str] = None
    document_name: Optional[str] = None
    uri: Optional[str] = None
    score: float = 0.0
    location: str = "正文片段"
    content: str = ""


class SearchResponse(BaseModel):
    query: str
    total: int
    elapsed_ms: int
    hits: list[SearchHit]


class AskRequest(BaseModel):
    workspace: str = Field(min_length=1, max_length=64)
    question: str = Field(min_length=1, max_length=8000)
    document_ids: list[str] = Field(default_factory=list, max_length=200)


class Citation(BaseModel):
    source_id: str
    source_name: str
    location: str
    chunk_id: Optional[str] = None
    chunk_ids: list[str] = Field(default_factory=list)
    score: float = 0.0
    uri: Optional[str] = None
    content: str = ""


class AskResponse(BaseModel):
    answer: str
    model: str = ASK_MODEL
    citations: list[Citation]
    elapsed_ms: int


class DocumentInfo(BaseModel):
    document_id: str
    heliu_doc_id: Optional[str] = None
    title: Optional[str] = None
    uri: Optional[str] = None
    content_type: Optional[str] = None
    filename: Optional[str] = None
    pages: Optional[int] = None


class DeleteDocumentsRequest(BaseModel):
    workspace: str = Field(min_length=1, max_length=64)
    document_ids: list[str] = Field(min_length=1, max_length=200)


class DeleteDocumentsResponse(BaseModel):
    workspace: str
    deleted: list[str]
    missing: list[str]


app = FastAPI(
    title="合流 AI · haiku.rag 检索服务",
    version=SERVICE_VERSION,
    description="工作空间隔离的文档解析、混合检索与可引用问答 sidecar。",
)

if CORS_ORIGINS:
    app.add_middleware(
        CORSMiddleware,
        allow_origins=list(CORS_ORIGINS),
        allow_credentials=False,
        allow_methods=["GET", "POST", "DELETE"],
        allow_headers=["Authorization", "Content-Type", "X-API-Key", "X-Request-ID"],
    )


@app.middleware("http")
async def request_guard(request: Request, call_next: Any) -> Any:
    supplied_request_id = request.headers.get("X-Request-ID", "")
    request_id = (
        supplied_request_id
        if _REQUEST_ID_RE.fullmatch(supplied_request_id)
        else uuid.uuid4().hex
    )
    request.state.request_id = request_id
    context_token = _request_id_context.set(request_id)

    public_paths = {
        "/",
        "/health",
        "/livez",
        "/readyz",
        "/docs",
        "/redoc",
        "/openapi.json",
    }
    try:
        if API_KEY and request.url.path not in public_paths:
            bearer = request.headers.get("Authorization", "")
            header_key = request.headers.get("X-API-Key", "")
            supplied_key = (
                bearer[7:].strip()
                if bearer.lower().startswith("bearer ")
                else header_key.strip()
            )
            if not supplied_key or not secrets.compare_digest(supplied_key, API_KEY):
                return JSONResponse(
                    status_code=401,
                    content={
                        "detail": "无效或缺失的 RAG 服务访问密钥",
                        "request_id": request_id,
                    },
                    headers={"X-Request-ID": request_id},
                )

        response = await call_next(request)
        response.headers["X-Request-ID"] = request_id
        response.headers["X-RAG-Service-Version"] = SERVICE_VERSION
        return response
    finally:
        _request_id_context.reset(context_token)


@app.get("/")
async def service_info() -> dict[str, Any]:
    return {
        "service": "heliu-rag",
        "version": SERVICE_VERSION,
        "docs": "/docs",
        "health": "/health",
    }


@app.get("/livez")
async def livez() -> dict[str, str]:
    return {"status": "alive"}


async def _readiness() -> dict[str, Any]:
    reachable, installed = await _ollama_models()
    missing = [name for name in REQUIRED_MODELS if name not in installed]
    ready = reachable and not missing
    return {
        "ready": ready,
        "ollama_reachable": reachable,
        "required_models": list(REQUIRED_MODELS),
        "missing_models": missing,
    }


@app.get("/readyz")
async def readyz() -> JSONResponse:
    checks = await _readiness()
    return JSONResponse(
        status_code=200 if checks["ready"] else 503,
        content={"status": "ready" if checks["ready"] else "not_ready", **checks},
    )


@app.get("/health")
async def health() -> dict[str, Any]:
    reachable, installed = await _ollama_models()
    missing = [name for name in REQUIRED_MODELS if name not in installed]
    databases = []
    if DATA_DIR.exists():
        databases = sorted(
            path.name
            for path in DATA_DIR.iterdir()
            if path.is_dir() and (path / "knowledge.lancedb").exists()
        )
    status = "ok" if reachable and not missing else "degraded"
    return {
        "status": status,
        "version": SERVICE_VERSION,
        "ollama": {
            "base_url": OLLAMA_BASE_URL,
            "reachable": reachable,
            "required_models": list(REQUIRED_MODELS),
            "missing_models": missing,
        },
        "data_dir": str(DATA_DIR),
        "workspaces": databases,
        "auth_enabled": bool(API_KEY),
    }


@app.post("/ingest", response_model=IngestResponse)
async def ingest(
    file: UploadFile = File(...),
    workspace: str = Form(...),
    doc_id: str = Form(...),
    title: Optional[str] = Form(default=None),
    text: Optional[str] = Form(default=None),
) -> IngestResponse:
    """把原始文件交给 Docling 解析后入索引。

    同一个 ``workspace + doc_id`` 再次上传时会替换旧索引，调用方可以安全重试。
    原始文件用于保留版面和页码；Docling 失败时退化为调用方提供的纯文本。
    """
    ws = _workspace(workspace)
    did = _doc_id(doc_id)
    started = time.monotonic()
    payload = await _read_upload(file)
    if not payload:
        raise HTTPException(status_code=400, detail="文件内容为空")

    filename = file.filename or f"{did}.bin"
    title_value = (title or filename).strip() or filename
    suffix = Path(filename).suffix.lower()[:16]
    tmp_dir = Path(tempfile.mkdtemp(prefix="heliu-rag-"))
    tmp_file = tmp_dir / f"source{suffix}"
    tmp_file.write_bytes(payload)

    fallback = False
    page_count: Optional[int] = None
    created_id: Optional[str] = None
    existing_id: Optional[str] = None
    document_uri = _uri(ws, did)
    metadata = {
        "heliu_doc_id": did,
        "heliu_workspace": ws,
        "heliu_filename": filename,
        "heliu_content_type": file.content_type or "",
        "heliu_page_count": 0,
    }
    if text and len(text.encode("utf-8")) > MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail="降级文本超过上传大小上限")
    lock = await _workspace_lock(ws)
    try:
        async with lock:
            async with HaikuRAG(str(_db_path(ws)), create=True) as client:
                existing = await _get_document_by_uri(client, document_uri)
                existing_id = str(existing.id) if existing is not None else None
                try:
                    document = await asyncio.wait_for(
                        client.create_document_from_source(
                            str(tmp_file),
                            title=title_value,
                            metadata=metadata,
                            uri=document_uri,
                        ),
                        timeout=INGEST_TIMEOUT_S,
                    )
                except Exception as exc:
                    log.warning(
                        "Docling 解析失败，尝试纯文本索引 workspace=%s doc=%s: %s",
                        ws,
                        did,
                        exc,
                    )
                    if not text or not text.strip():
                        raise HTTPException(
                            status_code=422,
                            detail="文档解析失败，且调用方没有提供可用的纯文本",
                        ) from exc
                    fallback = True
                    fallback_file = tmp_dir / "fallback.md"
                    fallback_file.write_text(text, encoding="utf-8")
                    document = await asyncio.wait_for(
                        client.create_document_from_source(
                            str(fallback_file),
                            title=title_value,
                            metadata=metadata,
                            uri=document_uri,
                        ),
                        timeout=INGEST_TIMEOUT_S,
                    )

                if isinstance(document, list):
                    if not document:
                        raise ValueError("haiku.rag 未生成文档")
                    primary = next(
                        (
                            item
                            for item in document
                            if getattr(item, "uri", None) == document_uri
                        ),
                        document[0],
                    )
                    for extra in document:
                        if extra is not primary and getattr(extra, "id", None):
                            await _delete_quietly(client, str(extra.id))
                    document = primary
                created_id = str(document.id)
                page_count = _document_page_count(document)
                metadata["heliu_page_count"] = page_count or 0

                await client.update_document(
                    document_id=document.id,
                    uri=document_uri,
                    title=title_value,
                    metadata=metadata,
                )
    except HTTPException:
        if created_id and created_id != existing_id:
            await _cleanup_created(ws, created_id)
        raise
    except Exception as exc:
        log.exception("文档入索引失败 workspace=%s doc=%s", ws, did)
        if created_id and created_id != existing_id:
            await _cleanup_created(ws, created_id)
        raise HTTPException(
            status_code=500,
            detail="文档向量化失败，请检查 Ollama 与解析日志",
        ) from exc
    finally:
        shutil.rmtree(tmp_dir, ignore_errors=True)

    elapsed_ms = int((time.monotonic() - started) * 1000)
    log.info(
        "ingest ws=%s doc=%s haiku=%s pages=%s fallback=%s elapsed_ms=%d",
        ws,
        did,
        created_id,
        page_count,
        fallback,
        elapsed_ms,
    )
    return IngestResponse(
        document_id=created_id,
        heliu_doc_id=did,
        uri=_uri(ws, did),
        title=title_value,
        fallback=fallback,
        pages=page_count,
        elapsed_ms=elapsed_ms,
    )


@app.post("/search", response_model=SearchResponse)
async def search(request: SearchRequest) -> SearchResponse:
    ws = _workspace(request.workspace)
    query = request.query.strip()
    if not query:
        raise HTTPException(status_code=400, detail="query 不能为空")
    started = time.monotonic()

    try:
        async with HaikuRAG(str(_db_path(ws)), create=True) as client:
            results = await client.search(
                query=query,
                limit=request.limit,
                filter=_uri_filter(ws, request.document_ids),
            )
    except Exception as exc:
        log.exception("检索失败 workspace=%s", ws)
        raise HTTPException(status_code=503, detail="检索服务暂时不可用") from exc

    hits: list[SearchHit] = []
    prefix = f"heliu://{ws}/"
    for hit in results:
        doc_id = _heliu_doc_id(hit, ws)
        uri = getattr(hit, "document_uri", None) or getattr(hit, "uri", None)
        if doc_id is None and not (
            isinstance(uri, str) and uri.startswith(prefix)
        ):
            log.warning("忽略不属于当前工作空间的检索结果 workspace=%s uri=%s", ws, uri)
            continue
        hits.append(
            SearchHit(
                document_id=doc_id,
                haiku_document_id=(
                    str(getattr(hit, "document_id"))
                    if getattr(hit, "document_id", None) is not None
                    else None
                ),
                chunk_id=getattr(hit, "chunk_id", None),
                document_name=getattr(hit, "document_title", None),
                uri=uri,
                score=float(getattr(hit, "score", 0.0) or 0.0),
                location=_location(hit),
                content=(getattr(hit, "content", "") or "").strip(),
            )
        )
    return SearchResponse(
        query=query,
        total=len(hits),
        elapsed_ms=int((time.monotonic() - started) * 1000),
        hits=hits,
    )


@app.post("/ask", response_model=AskResponse)
async def ask(request: AskRequest) -> AskResponse:
    ws = _workspace(request.workspace)
    question = request.question.strip()
    if not question:
        raise HTTPException(status_code=400, detail="question 不能为空")
    started = time.monotonic()

    try:
        async with _ask_semaphore:
            async with HaikuRAG(str(_db_path(ws)), create=True) as client:
                answer, cites = await client.ask(
                    question,
                    filter=_uri_filter(ws, request.document_ids),
                )
    except Exception as exc:
        log.exception("问答失败 workspace=%s", ws)
        raise HTTPException(status_code=503, detail="问答服务暂时不可用") from exc

    citations: list[Citation] = []
    seen: set[tuple[str, str]] = set()
    prefix = f"heliu://{ws}/"
    for cite in cites or []:
        doc_id = _heliu_doc_id(cite, ws)
        uri = getattr(cite, "document_uri", None) or getattr(cite, "uri", None)
        if doc_id is None and not (
            isinstance(uri, str) and uri.startswith(prefix)
        ):
            log.warning("忽略越界问答引用 workspace=%s uri=%s", ws, uri)
            continue
        location = _location(cite)
        source_id = doc_id or uri
        key = (str(source_id), getattr(cite, "chunk_id", None) or location)
        if key in seen:
            continue
        seen.add(key)
        citations.append(
            Citation(
                source_id=str(source_id),
                source_name=(
                    getattr(cite, "document_title", None) or "未命名文档"
                ),
                location=location,
                chunk_id=getattr(cite, "chunk_id", None),
                chunk_ids=list(getattr(cite, "chunk_ids", None) or []),
                score=float(getattr(cite, "score", 0.0) or 0.0),
                uri=uri,
                content=(getattr(cite, "content", "") or "").strip(),
            )
        )

    return AskResponse(
        answer=(answer or "").strip(),
        model=ASK_MODEL,
        citations=citations,
        elapsed_ms=int((time.monotonic() - started) * 1000),
    )


@app.get("/documents", response_model=list[DocumentInfo])
async def list_documents(
    workspace: str = Query(...),
    limit: int = Query(default=100, ge=1, le=500),
) -> list[DocumentInfo]:
    ws = _workspace(workspace)
    try:
        async with HaikuRAG(str(_db_path(ws)), create=True) as client:
            docs = await client.list_documents(limit=limit)
    except Exception as exc:
        log.exception("文档列表读取失败 workspace=%s", ws)
        raise HTTPException(status_code=503, detail="文档索引暂时不可用") from exc

    prefix = f"heliu://{ws}/"
    result: list[DocumentInfo] = []
    for doc in docs:
        uri = getattr(doc, "uri", None)
        # 即便底库被误用，也不向调用方暴露其他工作空间的 URI。
        if not isinstance(uri, str) or not uri.startswith(prefix):
            continue
        metadata = _document_metadata(doc)
        pages = metadata.get("heliu_page_count")
        result.append(
            DocumentInfo(
                document_id=str(doc.id),
                heliu_doc_id=(
                    metadata.get("heliu_doc_id")
                    or uri[len(prefix):]
                ),
                title=getattr(doc, "title", None),
                uri=uri,
                content_type=metadata.get("heliu_content_type"),
                filename=metadata.get("heliu_filename"),
                pages=int(pages) if pages else None,
            )
        )
    return result


@app.delete("/documents/{doc_id}")
async def delete_document(doc_id: str, workspace: str = Query(...)) -> dict[str, Any]:
    ws = _workspace(workspace)
    did = _doc_id(doc_id)
    lock = await _workspace_lock(ws)
    try:
        async with lock:
            async with HaikuRAG(str(_db_path(ws)), create=True) as client:
                document = await _get_document_by_uri(client, _uri(ws, did))
                if document is None:
                    raise HTTPException(status_code=404, detail="文档不在索引中")
                await client.delete_document(document.id)
    except HTTPException:
        raise
    except Exception as exc:
        log.exception("删除文档失败 workspace=%s doc=%s", ws, did)
        raise HTTPException(status_code=503, detail="文档索引暂时不可用") from exc
    return {"deleted": did, "workspace": ws}


@app.post("/documents/delete", response_model=DeleteDocumentsResponse)
async def delete_documents(request: DeleteDocumentsRequest) -> DeleteDocumentsResponse:
    ws = _workspace(request.workspace)
    doc_ids = _normalize_doc_ids(request.document_ids)
    deleted: list[str] = []
    missing: list[str] = []
    lock = await _workspace_lock(ws)
    try:
        async with lock:
            async with HaikuRAG(str(_db_path(ws)), create=True) as client:
                for did in doc_ids:
                    document = await _get_document_by_uri(client, _uri(ws, did))
                    if document is None:
                        missing.append(did)
                        continue
                    await client.delete_document(document.id)
                    deleted.append(did)
    except Exception as exc:
        log.exception("批量删除文档失败 workspace=%s", ws)
        raise HTTPException(status_code=503, detail="文档索引暂时不可用") from exc
    return DeleteDocumentsResponse(workspace=ws, deleted=deleted, missing=missing)


@app.get("/stats")
async def stats(workspace: str = Query(...)) -> dict[str, Any]:
    ws = _workspace(workspace)
    documents = await list_documents(workspace=ws, limit=500)
    return {
        "workspace": ws,
        "documents": len(documents),
        "pages": sum(document.pages or 0 for document in documents),
        "database": str(_db_path(ws)),
        "version": SERVICE_VERSION,
    }
