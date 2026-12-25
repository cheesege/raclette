"""conformance/html_to_text.json：三種語言共用的 HTML → 文字案例"""

import json
from pathlib import Path

import pytest

from raclette import html_to_text
from raclette.html import decode_entities

CASES = json.loads(
    (Path(__file__).resolve().parents[2] / "conformance" / "html_to_text.json").read_text()
)["cases"]


@pytest.mark.parametrize("case", CASES, ids=[c["name"] for c in CASES])
def test_html_to_text(case: dict) -> None:
    assert html_to_text(case["html"]) == case["text"]


def test_entity_length_limit() -> None:
    long = "&" + "a" * 40 + ";"
    assert decode_entities(long) == long
