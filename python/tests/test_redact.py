"""conformance/redact.json：三種語言共用的遮罩案例（固定的數字序列取代亂數）"""

import json
from pathlib import Path

import pytest

import raclette
from raclette.redact import cycle_digits, fake_tail, redact, to_sample
from raclette.samples import epoch_ms

REPO = Path(__file__).resolve().parents[2]
DATA = json.loads((REPO / "conformance" / "redact.json").read_text())
RULES = raclette.load(REPO / DATA["rules"])


def message(m: dict) -> raclette.Message:
    return raclette.Message(
        m["channel"], m["sender"], m["title"], m["body"], epoch_ms(m["received"])
    )


@pytest.mark.parametrize("case", DATA["cases"], ids=[c["name"] for c in DATA["cases"]])
def test_redact(case: dict) -> None:
    assert (
        to_sample(RULES, message(case["message"]), cycle_digits(DATA["digits"])) == case["output"]
    )


def test_fake_tail() -> None:
    assert [fake_tail(n) for n in (1, 2, 4, 5, 8)] == ["4", "34", "1234", "01234", "00001234"]


def test_random_digits_change_amount() -> None:
    m = raclette.Message("push", "x", "", "付款 NT$ 1,350 元", 0)
    outs = {redact(m)[0].body for _ in range(20)}
    assert all(o.startswith("付款 NT$ ") and len(o) == len(m.body) for o in outs)
    assert len(outs) > 1
