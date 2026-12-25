"""Raclette：從台灣的銀行與支付 App 的通知刮出交易資料。規格見 docs/SPEC.md。"""

from raclette.engine import (
    MAX_INPUT_CHARS,
    SCHEMA_VERSION,
    TAIPEI,
    Message,
    Parsed,
    Provider,
    Rule,
    RuleError,
    bundled,
    dedup_key,
    explain,
    gmail_query,
    load,
    loads,
    parse,
    push_packages,
    recognize,
    same_transaction,
)
from raclette.html import html_to_text
from raclette.redact import redact, to_sample

__version__ = "0.1.0"

__all__ = [
    "MAX_INPUT_CHARS",
    "SCHEMA_VERSION",
    "TAIPEI",
    "Message",
    "Parsed",
    "Provider",
    "Rule",
    "RuleError",
    "bundled",
    "dedup_key",
    "explain",
    "gmail_query",
    "html_to_text",
    "load",
    "loads",
    "parse",
    "push_packages",
    "recognize",
    "redact",
    "same_transaction",
    "to_sample",
]
