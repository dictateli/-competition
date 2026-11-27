from __future__ import annotations

import pytest
from fastapi import HTTPException

from app import main


def test_uri_filter_is_scoped_and_deduplicated() -> None:
    result = main._uri_filter(
        "ws-demo",
        ["doc-1", "doc-1", "report:2026"],
    )

    assert result == (
        "(uri = 'heliu://ws-demo/doc-1' OR "
        "uri = 'heliu://ws-demo/report:2026')"
    )


@pytest.mark.parametrize(
    "value",
    ["", "has space", "../escape", "slash/value", "a" * 65],
)
def test_workspace_rejects_unsafe_values(value: str) -> None:
    with pytest.raises(HTTPException) as error:
        main._workspace(value)

    assert error.value.status_code == 400


def test_location_contains_pages_and_heading() -> None:
    chunk = type(
        "Chunk",
        (),
        {
            "page_numbers": [2, 3, 3],
            "headings": ["风险条款", "付款条件"],
        },
    )()

    assert main._location(chunk) == "第 2、3 页 · 风险条款 › 付款条件"


def test_heliu_doc_id_prefers_metadata() -> None:
    document = type(
        "Document",
        (),
        {
            "metadata": {"heliu_doc_id": "doc-123"},
            "uri": "file:///tmp/source.pdf",
        },
    )()

    assert main._heliu_doc_id(document, "ws-demo") == "doc-123"


def test_heliu_doc_id_falls_back_to_workspace_uri() -> None:
    document = type(
        "Document",
        (),
        {
            "uri": "heliu://ws-demo/doc-456",
        },
    )()

    assert main._heliu_doc_id(document, "ws-demo") == "doc-456"
