import json
from decimal import Decimal

import pytest

from raclette import (
    MAX_INPUT_CHARS,
    Message,
    RuleError,
    dedup_key,
    explain,
    gmail_query,
    loads,
    parse,
    push_packages,
    recognize,
    same_transaction,
)
from raclette.engine import Parsed, canonical_number, normalize_currency, parse_amount


def doc(*rules: dict, **provider) -> str:
    p = {"id": "x", "name": "X", **provider}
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
    assert (got.rule_id, got.provider_id, got.amount_decimal) == ("x_push", None, Decimal("1200"))


def test_bundle_format() -> None:
    one = json.loads(doc(rule()))
    bundle = json.dumps({"schema_version": 1, "version": "0.0.0", "providers": [one]})
    assert [r.id for r in loads(bundle)] == ["x_push"]


def test_input_is_truncated() -> None:
    rules = loads(doc(rule()))
    body = "x" * MAX_INPUT_CHARS + "付款 100"
    assert parse(rules, push(body)) is None
    assert parse(rules, push(body), max_input_chars=MAX_INPUT_CHARS + 20) is not None


def test_time_is_taipei() -> None:
    r = rule(
        patterns=[
            {"regex": "付款\\s*([\\d,]+)", "fields": ["amount"]},
            {"regex": "(\\d{4}/\\d\\d/\\d\\d \\d\\d:\\d\\d)", "fields": ["datetime"]},
        ]
    )
    got = parse(loads(doc(r)), push("2026/11/03 12:00 付款 100"))
    assert got is not None
    assert got.to_json()["time"] == "2026-11-03T12:00:00+08:00"
    assert got.time_ms == 1793678400000
    assert (got.time_source, got.time_precision) == ("message", "minute")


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
    assert parse_amount(raw) == want


def test_canonical_number_allows_zero() -> None:
    assert canonical_number("0") == "0"
    assert canonical_number("000") == "0"
    assert canonical_number("-1") is None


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


def test_unknown_instrument_rejected() -> None:
    with pytest.raises(RuleError, match="instrument"):
        loads(doc(rule(instrument="cash")))


def test_recognize_and_explain() -> None:
    rules = loads(doc(rule(match={"package": "^com\\.x$", "title": "付款"})))
    m = push("您有一筆新訊息", title="公告")
    assert parse(rules, m) is None
    assert recognize(rules, m) == "x"
    assert recognize(rules, Message("push", "com.other", "", "", 0)) is None
    trace = explain(rules, m)
    assert trace["recognized"] == "x"
    assert trace["result"] is None
    assert trace["rules"] == [
        {
            "rule": "x_push",
            "title_matched": False,
            "patterns": [{"matched": False, "groups": {}}],
            "amount": None,
            "selected": False,
        }
    ]
    hit = explain(rules, push("付款 1,200", title="付款"))
    assert hit["rules"][0]["patterns"] == [{"matched": True, "groups": {"amount": "1,200"}}]
    assert hit["rules"][0]["selected"] and hit["result"]["amount"] == "1200"


def test_push_packages() -> None:
    assert push_packages(loads(doc(rule()))) == ["^com\\.x$"]


def parsed(**kw) -> Parsed:
    base = dict(
        rule_id="x_push",
        provider_id="x",
        type="expense",
        amount="210",
        currency="TWD",
        merchant="",
        card4=None,
        time_ms=1_793_000_000_000,
        time_source="message",
        time_precision="minute",
    )
    base.update(kw)
    return Parsed(**base)


def test_same_transaction() -> None:
    a = parsed()
    assert dedup_key(a) == dedup_key(parsed(amount="210.00")) == "x|expense|TWD|210"
    assert same_transaction(a, parsed(card4="1234", time_ms=a.time_ms + 29 * 60_000))
    assert not same_transaction(a, parsed(time_ms=a.time_ms + 31 * 60_000))
    assert not same_transaction(parsed(card4="1234"), parsed(card4="5678"))
    assert not same_transaction(a, parsed(amount="211"))
    assert not same_transaction(a, parsed(type="transfer"))
    assert not same_transaction(a, parsed(reversal="refund"))
    # 只有日期的那筆（算中午 12 點）和同一天晚上的推播
    noon = 1_793_678_400_000  # 2026-11-03 12:00 台灣時間
    day = parsed(time_ms=noon, time_precision="day")
    assert same_transaction(day, parsed(time_ms=noon + 9 * 3600_000))
    assert not same_transaction(day, parsed(time_ms=noon + 12 * 3600_000))
