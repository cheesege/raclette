import json
from decimal import Decimal

import pytest

from raclette import MAX_INPUT_CHARS, Message, RuleError, gmail_query, loads, parse
from raclette.engine import normalize_currency, parse_amount


def doc(*rules: dict, **provider) -> str:
    p = {"id": "x", "name": "X", "timezone": "Asia/Taipei", **provider}
    return json.dumps({"schema_version": 1, "provider": p, "rules": list(rules)})


def rule(**kw) -> dict:
    r = {
        "id": "x_push",
        "name": "x",
        "channel": "push",
        "match": {"package": "^com\\.x$"},
        "patterns": [{"regex": "付款\\s*([\\d,]+)", "fields": ["amount"]}],
        "type": "expense",
    }
    r.update(kw)
    return r


def push(body: str, title: str = "", ms: int = 1_700_000_000_000) -> Message:
    return Message("push", "com.x", title, body, ms)


def test_group_count_must_match_fields() -> None:
    bad = rule(patterns=[{"regex": "(\\d+)", "fields": ["amount", "card4"]}])
    with pytest.raises(RuleError, match="群組數"):
        loads(doc(bad))


def test_unknown_field_rejected() -> None:
    with pytest.raises(RuleError, match="不認得的欄位"):
        loads(doc(rule(patterns=[{"regex": "(\\d+)", "fields": ["amount_twd"]}])))


def test_amount_pattern_required() -> None:
    with pytest.raises(RuleError, match="amount"):
        loads(doc(rule(patterns=[{"regex": "(\\d{4})", "fields": ["card4"]}])))


def test_unknown_schema_version_rejected() -> None:
    with pytest.raises(RuleError, match="schema_version"):
        loads(json.dumps({"schema_version": 99, "provider": {"id": "x", "name": "x"}, "rules": []}))


def test_duplicate_ids_rejected() -> None:
    with pytest.raises(RuleError, match="重複"):
        loads(doc(rule(), rule()))


def test_legacy_parmesan_format() -> None:
    legacy = json.dumps({"version": 1, "rules": [rule()]})
    got = parse(loads(legacy), push("付款 1,200"))
    assert got is not None
    assert (got.rule_id, got.provider_id, got.amount, got.timezone) == (
        "x_push",
        None,
        Decimal("1200"),
        "Asia/Taipei",
    )


def test_bundle_format() -> None:
    one = json.loads(doc(rule()))
    bundle = json.dumps({"schema_version": 1, "version": "0.0.0", "providers": [one]})
    assert [r.id for r in loads(bundle)] == ["x_push"]


def test_input_is_truncated() -> None:
    rules = loads(doc(rule()))
    body = "x" * MAX_INPUT_CHARS + "付款 100"
    assert parse(rules, push(body)) is None
    assert parse(rules, push(body), max_input_chars=MAX_INPUT_CHARS + 20) is not None


def test_timezone_from_provider_and_override() -> None:
    r = rule(
        patterns=[
            {"regex": "付款\\s*([\\d,]+)", "fields": ["amount"]},
            {"regex": "(\\d{4}/\\d\\d/\\d\\d \\d\\d:\\d\\d)", "fields": ["datetime"]},
        ]
    )
    body = "2026/11/03 12:00 付款 100"
    tokyo = parse(loads(doc(r, timezone="Asia/Tokyo")), push(body))
    taipei = parse(loads(doc(r)), push(body))
    assert tokyo and taipei
    assert taipei.time_ms - tokyo.time_ms == 3600 * 1000
    assert tokyo.to_json()["time"] == "2026-11-03T12:00:00+09:00"
    override = parse(loads(doc(r, timezone="Asia/Tokyo")), push(body), tz="Asia/Taipei")
    assert override and override.time_ms == taipei.time_ms


def test_sender_case_insensitive_title_case_sensitive() -> None:
    rules = loads(doc(rule(match={"package": "^com\\.x$", "title": "Pay"})))
    assert parse(rules, Message("push", "COM.X", "Pay", "付款 1", 0)) is not None
    assert parse(rules, Message("push", "com.x", "pay", "付款 1", 0)) is None


def test_ascii_digits_only() -> None:
    # \d 是 ASCII 語意：全形數字不算（和 JVM 一樣）
    assert parse(loads(doc(rule())), push("付款 １００")) is None


@pytest.mark.parametrize(
    ("raw", "want"),
    [
        ("1,280", "1280"),
        ("12.99", "12.99"),
        ("1，000", "1000"),
        ("0", None),
        ("1_000", None),
        ("１２", None),
        ("1e3", None),
        ("", None),
        (None, None),
    ],
)
def test_parse_amount(raw, want) -> None:
    got = parse_amount(raw)
    assert (str(got) if got is not None else None) == want


@pytest.mark.parametrize(
    ("raw", "want"),
    [
        ("NT$", "TWD"),
        ("新臺幣", "TWD"),
        ("usd", "USD"),
        ("eur", "EUR"),
        ("円", "JPY"),
        ("$", None),
        ("", None),
        ("EURO", None),
    ],
)
def test_normalize_currency(raw, want) -> None:
    assert normalize_currency(raw) == want


def test_gmail_query() -> None:
    email = rule(
        id="x_mail",
        channel="email",
        match={"from": "x\\.example"},
        gmail_query="from:x.example",
    )
    assert gmail_query(loads(doc(rule(), email))) == "(from:x.example)"
