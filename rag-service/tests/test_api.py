from __future__ import annotations

from fastapi.testclient import TestClient

from app import main


def test_livez_does_not_depend_on_ollama() -> None:
    with TestClient(main.app) as client:
        response = client.get("/livez")

    assert response.status_code == 200
    assert response.json() == {"status": "alive"}
    assert response.headers["X-RAG-Service-Version"] == main.SERVICE_VERSION


def test_health_and_readiness(monkeypatch) -> None:
    async def fake_models() -> tuple[bool, list[str]]:
        return True, list(main.REQUIRED_MODELS)

    monkeypatch.setattr(main, "_ollama_models", fake_models)

    with TestClient(main.app) as client:
        health = client.get("/health")
        ready = client.get("/readyz")

    assert health.status_code == 200
    assert health.json()["status"] == "ok"
    assert ready.status_code == 200
    assert ready.json()["ready"] is True


def test_readyz_reports_missing_model(monkeypatch) -> None:
    async def fake_models() -> tuple[bool, list[str]]:
        return True, ["qwen3-embedding:4b"]

    monkeypatch.setattr(main, "_ollama_models", fake_models)

    with TestClient(main.app) as client:
        response = client.get("/readyz")

    assert response.status_code == 503
    assert response.json()["missing_models"] == ["qwen3:8b"]


def test_api_key_protects_non_public_routes(monkeypatch) -> None:
    monkeypatch.setattr(main, "API_KEY", "test-secret")

    with TestClient(main.app) as client:
        rejected = client.post("/search", json={})
        accepted = client.post(
            "/search",
            json={},
            headers={"Authorization": "Bearer test-secret"},
        )

    assert rejected.status_code == 401
    assert accepted.status_code == 422


class FakeClient:
    async def __aenter__(self):
        return self

    async def __aexit__(self, exc_type, exc, tb):
        return False

    async def search(self, query: str, limit: int, filter: str | None):
        return [
            type(
                "Hit",
                (),
                {
                    "document_id": "haiku-1",
                    "document_meta": {"heliu_doc_id": "doc-1"},
                    "document_title": "需求说明",
                    "document_uri": "heliu://ws-demo/doc-1",
                    "page_numbers": [2],
                    "headings": ["风险"],
                    "score": 0.91,
                    "content": "导出能力会影响续约。",
                },
            )()
        ]

    async def ask(self, question: str, filter: str | None):
        citation_type = type(
            "Citation",
            (),
            {
                "chunk_id": "chunk-1",
                "document_meta": {"heliu_doc_id": "doc-1"},
                "document_title": "需求说明",
                "document_uri": "heliu://ws-demo/doc-1",
                "page_numbers": [2],
                "score": 0.88,
                "content": "导出能力会影响续约。",
            },
        )
        first = citation_type()
        second = citation_type()
        second.chunk_id = "chunk-2"
        second.content = "ROI 数据仍然缺失。"
        return "导出能力是续约风险。", [first, second]


class FakeDocument:
    def __init__(self, document_id: str, uri: str, title: str, metadata: dict):
        self.id = document_id
        self.uri = uri
        self.title = title
        self.metadata = dict(metadata)

    def get_docling_document(self):
        return type("DoclingDocument", (), {"pages": {1: {}, 2: {}}})()


class FakeIngestClient:
    documents: dict[str, FakeDocument] = {}

    async def __aenter__(self):
        return self

    async def __aexit__(self, exc_type, exc, tb):
        return False

    async def get_document_by_uri(self, uri: str):
        return self.documents.get(uri)

    async def create_document_from_source(
        self,
        source: str,
        title: str | None = None,
        metadata: dict | None = None,
        uri: str | None = None,
    ):
        existing = self.documents.get(uri)
        document = existing or FakeDocument(
            f"haiku-{len(self.documents) + 1}",
            uri,
            title or "",
            metadata or {},
        )
        self.documents[uri] = document
        return document

    async def update_document(
        self,
        document_id: str,
        uri: str | None = None,
        title: str | None = None,
        metadata: dict | None = None,
    ):
        document = next(
            item for item in self.documents.values() if item.id == document_id
        )
        document.uri = uri or document.uri
        document.title = title or document.title
        document.metadata = dict(metadata or {})
        return document

    async def delete_document(self, document_id: str) -> bool:
        return True


def test_search_and_ask_return_traceable_sources(monkeypatch, tmp_path) -> None:
    monkeypatch.setattr(main, "DATA_DIR", tmp_path)
    monkeypatch.setattr(main, "API_KEY", "")
    monkeypatch.setattr(main, "HaikuRAG", lambda *args, **kwargs: FakeClient())

    with TestClient(main.app) as client:
        search = client.post(
            "/search",
            json={
                "workspace": "ws-demo",
                "query": "续约风险",
                "document_ids": ["doc-1"],
            },
        )
        answer = client.post(
            "/ask",
            json={
                "workspace": "ws-demo",
                "question": "最大的续约风险是什么？",
                "document_ids": ["doc-1"],
            },
        )

    assert search.status_code == 200
    hit = search.json()["hits"][0]
    assert hit["document_id"] == "doc-1"
    assert hit["location"] == "第 2 页 · 风险"

    assert answer.status_code == 200
    payload = answer.json()
    assert payload["answer"] == "导出能力是续约风险。"
    assert len(payload["citations"]) == 2
    assert payload["citations"][0]["source_id"] == "doc-1"
    assert payload["citations"][0]["chunk_id"] == "chunk-1"


def test_ingest_uses_stable_uri_and_replaces_idempotently(monkeypatch, tmp_path) -> None:
    FakeIngestClient.documents = {}
    monkeypatch.setattr(main, "DATA_DIR", tmp_path)
    monkeypatch.setattr(main, "API_KEY", "")
    monkeypatch.setattr(
        main,
        "HaikuRAG",
        lambda *args, **kwargs: FakeIngestClient(),
    )

    with TestClient(main.app) as client:
        first = client.post(
            "/ingest",
            data={
                "workspace": "ws-demo",
                "doc_id": "doc-1",
                "title": "客户反馈",
            },
            files={"file": ("feedback.txt", b"export risk", "text/plain")},
        )
        second = client.post(
            "/ingest",
            data={
                "workspace": "ws-demo",
                "doc_id": "doc-1",
                "title": "客户反馈",
            },
            files={"file": ("feedback.txt", b"updated export risk", "text/plain")},
        )

    assert first.status_code == 200
    assert second.status_code == 200
    assert first.json()["document_id"] == second.json()["document_id"]
    assert first.json()["uri"] == "heliu://ws-demo/doc-1"
    assert first.json()["pages"] == 2
    assert len(FakeIngestClient.documents) == 1
