"""Raclette：從銀行與支付 App 的通知刮出交易資料。規格見 docs/SPEC.md。"""

from raclette.engine import (
    MAX_INPUT_CHARS,
    SCHEMA_VERSION,
    Message,
    Parsed,
    Provider,
    Rule,
    RuleError,
    gmail_query,
    load,
    loads,
    parse,
)

__version__ = "0.1.0"

__all__ = [
    "MAX_INPUT_CHARS",
    "SCHEMA_VERSION",
    "Message",
    "Parsed",
    "Provider",
    "Rule",
    "RuleError",
    "gmail_query",
    "load",
    "loads",
    "parse",
]
