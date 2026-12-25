"""通知 → 交易資訊的解析引擎。行為定義在 docs/SPEC.md，和 kotlin/ 的實作逐字對應。

regex 只用一般的 `( )` 群組，靠 `fields` 列出每個群組對應的欄位：
amount（必有）、currency、merchant、card4、datetime；
通知裡的日期沒有年份（甚至只有「10日」）時改用 month、day、hour、minute，缺的年、月從收到的時間推回去。
每個 pattern 依序套用在「標題＋換行＋內文」上，同一個欄位以先找到的為準。
"""

import json
import re
from dataclasses import dataclass
from datetime import datetime
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

SCHEMA_VERSION = 1

FIELDS = frozenset(
    {"amount", "currency", "merchant", "card4", "datetime", "month", "day", "hour", "minute"}
)
TYPES = frozenset({"expense", "income", "transfer"})

DEFAULT_TIMEZONE = "Asia/Taipei"
DEFAULT_CURRENCY = "TWD"
# 標題＋換行＋內文最多幾個字元（code point），超過的部分不看
MAX_INPUT_CHARS = 16384

# 通知裡常見的幣別寫法 → ISO 4217
CURRENCY_ALIASES = {
    "NT$": "TWD",
    "NTD": "TWD",
    "TWD": "TWD",
    "新臺幣": "TWD",
    "新台幣": "TWD",
    "台幣": "TWD",
    "臺幣": "TWD",
    "元": "TWD",
    "US$": "USD",
    "USD": "USD",
    "美元": "USD",
    "JPY": "JPY",
    "日圓": "JPY",
    "日幣": "JPY",
    "円": "JPY",
}

# 擷取到的值去掉兩端的這些字元（Unicode White_Space）；兩種語言內建的 strip 範圍不一樣，所以明確列出
WHITESPACE = (
    "\t\n\x0b\x0c\r \x85\xa0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006"
    "\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000"
)

# \d \w \s \b 一律用 ASCII 語意，和 JVM 的 java.util.regex 預設一樣
_FLAGS = re.ASCII
_DATE = re.compile(
    r"(\d{2,4})[/\-.年](\d{1,2})[/\-.月](\d{1,2})日?(?:\s*(\d{1,2}):(\d{2})(?::(\d{2}))?)?",
    _FLAGS,
)
_ISO_CURRENCY = re.compile(r"[A-Z]{3}", _FLAGS)
_AMOUNT = re.compile(r"[0-9]+(?:\.[0-9]+)?", _FLAGS)


class RuleError(ValueError):
    """規則檔格式不對"""


@dataclass(frozen=True)
class Message:
    channel: str  # email | push
    sender: str  # email：寄件者地址；push：App 套件名稱
    title: str  # email：主旨；push：通知標題
    body: str
    received_ms: int


@dataclass(frozen=True)
class Provider:
    id: str
    name: str
    name_en: str | None = None
    country: str | None = None
    timezone: str = DEFAULT_TIMEZONE


@dataclass(frozen=True)
class Rule:
    id: str
    name: str
    channel: str
    sender: re.Pattern[str]
    title: re.Pattern[str] | None
    patterns: tuple[tuple[re.Pattern[str], tuple[str, ...]], ...]
    provider: Provider | None = None
    type: str = "expense"
    currency: str = DEFAULT_CURRENCY
    # 規則建議的分類；使用端可以忽略
    category: str | None = None
    # 通知裡抓不到店家時用的文字（例如「帳戶轉出」）
    merchant: str = ""
    # 只有 email 規則用：Gmail 搜尋條件
    gmail_query: str | None = None

    @property
    def timezone(self) -> str:
        return self.provider.timezone if self.provider else DEFAULT_TIMEZONE

    def matches(self, m: Message) -> bool:
        return (
            m.channel == self.channel
            and self.sender.search(m.sender) is not None
            and (self.title is None or self.title.search(m.title) is not None)
        )


@dataclass(frozen=True)
class Parsed:
    rule_id: str
    provider_id: str | None
    type: str
    amount: Decimal
    currency: str
    merchant: str
    card4: str | None
    time_ms: int
    # message：時間是從通知裡解析出來的；received：通知裡沒有，用收到的時間
    time_source: str
    timezone: str
    category: str | None = None

    def to_json(self) -> dict[str, Any]:
        """跨語言比對用的標準輸出（tools/cross_check.py）"""
        return {
            "rule": self.rule_id,
            "provider": self.provider_id,
            "type": self.type,
            "amount": format_amount(self.amount),
            "currency": self.currency,
            "merchant": self.merchant,
            "card4": self.card4,
            "time": format_time(self.time_ms, self.timezone),
            "time_ms": self.time_ms,
            "time_source": self.time_source,
            "category": self.category,
        }


# ---------- 載入 ----------


def load(path: str | Path) -> list[Rule]:
    """載入一個規則檔、打包檔，或一個目錄底下所有的 rules.json（依路徑排序）"""
    p = Path(path)
    if p.is_dir():
        rules: list[Rule] = []
        for f in rule_files(p):
            rules.extend(loads(f.read_text(encoding="utf-8"), source=str(f)))
        _check_unique(rules)
        return rules
    return loads(p.read_text(encoding="utf-8"), source=str(p))


def rule_files(root: Path) -> list[Path]:
    return sorted(root.rglob("rules.json"), key=lambda f: f.relative_to(root).as_posix())


def loads(text: str, source: str = "<string>") -> list[Rule]:
    data = json.loads(text)
    if not isinstance(data, dict):
        raise RuleError(f"{source}：最外層要是物件")
    if "providers" in data:  # 打包檔
        _check_version(data, source)
        rules = [r for doc in data["providers"] for r in _document(doc, source)]
    elif "schema_version" in data:  # 單一提供者的規則檔
        rules = _document(data, source)
    elif data.get("version") == 1:  # Parmesan 的舊格式：沒有提供者
        rules = [_rule(r, None, source) for r in data["rules"]]
    else:
        raise RuleError(f"{source}：缺少 schema_version")
    _check_unique(rules)
    return rules


def _check_version(data: dict[str, Any], source: str) -> None:
    if data.get("schema_version") != SCHEMA_VERSION:
        raise RuleError(f"{source}：不支援的 schema_version {data.get('schema_version')!r}")


def _document(data: dict[str, Any], source: str) -> list[Rule]:
    _check_version(data, source)
    p = data["provider"]
    provider = Provider(
        id=p["id"],
        name=p["name"],
        name_en=p.get("name_en"),
        country=p.get("country"),
        timezone=p.get("timezone", DEFAULT_TIMEZONE),
    )
    ZoneInfo(provider.timezone)  # 時區打錯直接報錯
    return [_rule(r, provider, source) for r in data["rules"]]


def _check_unique(rules: list[Rule]) -> None:
    seen: set[str] = set()
    for r in rules:
        if r.id in seen:
            raise RuleError(f"規則 id 重複：{r.id}")
        seen.add(r.id)


def _rule(r: dict[str, Any], provider: Provider | None, source: str = "<string>") -> Rule:
    rid = r["id"]
    where = f"{source} 規則 {rid}"
    channel = r["channel"]
    if channel not in ("email", "push"):
        raise RuleError(f"{where}：channel 要是 email 或 push")
    rtype = r.get("type", "expense")
    if rtype not in TYPES:
        raise RuleError(f"{where}：不認得的 type {rtype!r}")
    patterns = []
    for p in r["patterns"]:
        regex = _compile(p["regex"], 0, where)
        fields = tuple(p["fields"])
        if unknown := set(fields) - FIELDS:
            raise RuleError(f"{where}：不認得的欄位 {sorted(unknown)}")
        if regex.groups != len(fields):
            raise RuleError(f"{where}：群組數（{regex.groups}）和 fields（{len(fields)}）對不上")
        patterns.append((regex, fields))
    if not any("amount" in f for _, f in patterns):
        raise RuleError(f"{where}：沒有任何 pattern 抓 amount")
    match = r["match"]
    sender = match.get("from") if channel == "email" else match.get("package")
    title = match.get("subject") if channel == "email" else match.get("title")
    if not sender:
        raise RuleError(f"{where}：match 缺少 {'from' if channel == 'email' else 'package'}")
    return Rule(
        id=rid,
        name=r["name"],
        channel=channel,
        sender=_compile(sender, re.IGNORECASE, where),
        title=_compile(title, 0, where) if title else None,
        patterns=tuple(patterns),
        provider=provider,
        type=rtype,
        currency=r.get("currency", DEFAULT_CURRENCY),
        category=r.get("category"),
        merchant=r.get("merchant", ""),
        gmail_query=r.get("gmail_query"),
    )


def _compile(pattern: str, flags: int, where: str) -> re.Pattern[str]:
    try:
        return re.compile(pattern, flags | _FLAGS)
    except re.error as e:
        raise RuleError(f"{where}：regex 有誤（{e}）：{pattern}") from e


def gmail_query(rules: list[Rule]) -> str:
    """所有 email 規則的 Gmail 搜尋條件合起來（OR）"""
    parts = [f"({r.gmail_query})" for r in rules if r.channel == "email" and r.gmail_query]
    return " OR ".join(parts)


# ---------- 解析 ----------


def parse(
    rules: list[Rule],
    m: Message,
    tz: str | None = None,
    max_input_chars: int = MAX_INPUT_CHARS,
) -> Parsed | None:
    """第一條對得上而且抓得到金額的規則；都對不上回傳 None。
    tz 給了就蓋過規則檔的時區。"""
    text = f"{m.title}\n{m.body}"[:max_input_chars]
    for rule in rules:
        if not rule.matches(m):
            continue
        found: dict[str, str] = {}
        for regex, fields in rule.patterns:
            hit = regex.search(text)
            if hit is None:
                continue
            for name, value in zip(fields, hit.groups(), strict=True):
                if value is not None and name not in found:
                    found[name] = value.strip(WHITESPACE)
        amount = parse_amount(found.get("amount"))
        if amount is None:
            continue
        zone = tz or rule.timezone
        time_ms = parse_datetime(found.get("datetime"), zone) or datetime_from_parts(
            found, m.received_ms, zone
        )
        return Parsed(
            rule_id=rule.id,
            provider_id=rule.provider.id if rule.provider else None,
            type=rule.type,
            amount=amount,
            currency=normalize_currency(found.get("currency")) or rule.currency,
            merchant=found.get("merchant") or rule.merchant,
            card4=found.get("card4"),
            time_ms=time_ms if time_ms is not None else m.received_ms,
            time_source="message" if time_ms is not None else "received",
            timezone=zone,
            category=rule.category,
        )
    return None


def parse_amount(value: str | None) -> Decimal | None:
    """去掉千分位後必須是「數字[.數字]」，而且大於 0"""
    if not value:
        return None
    plain = value.replace(",", "").replace("，", "")
    if not _AMOUNT.fullmatch(plain):
        return None
    try:
        amount = Decimal(plain)
    except InvalidOperation:
        return None
    return amount if amount > 0 else None


def format_amount(amount: Decimal) -> str:
    """十進位字串，不用科學記號（和 Kotlin 的 BigDecimal.toPlainString() 一樣）"""
    return f"{amount:f}"


def normalize_currency(value: str | None) -> str | None:
    if not value:
        return None
    v = value.strip(WHITESPACE)
    up = v.upper()
    return (
        CURRENCY_ALIASES.get(v)
        or CURRENCY_ALIASES.get(up)
        or (up if _ISO_CURRENCY.fullmatch(up) else None)
    )


def parse_datetime(value: str | None, tz: str) -> int | None:
    """YYYY/MM/DD[ HH:MM[:SS]]（也接受 - . 年月日）；2–3 位數的年份是民國年；沒有時間就算中午 12 點。"""
    if not value:
        return None
    hit = _DATE.search(value)
    if hit is None:
        return None
    y, mo, d, h, mi, s = hit.groups()
    year = int(y) + (1911 if len(y) <= 3 else 0)
    try:
        local = datetime(
            year, int(mo), int(d), int(h) if h else 12, int(mi) if mi else 0, int(s) if s else 0
        )
    except ValueError:
        return None
    return _epoch_ms(local, tz)


def datetime_from_parts(found: dict[str, str], received_ms: int, tz: str) -> int | None:
    """沒有年份的日期：day 必有，month、hour、minute 選填（沒有時間算中午 12 點）。
    缺的年（或年、月）取「不晚於收到通知隔天」的最近一個：1 月收到 12 月 30 日的通知算去年。"""
    try:
        day = int(found["day"])
        month = int(found["month"]) if "month" in found else None
        hour, minute = int(found.get("hour", 12)), int(found.get("minute", 0))
    except (KeyError, ValueError):
        return None
    zone = ZoneInfo(tz)
    received = datetime.fromtimestamp(received_ms / 1000, zone)
    limit = received_ms + 24 * 3600 * 1000
    if month is not None:
        candidates = [(received.year, month), (received.year - 1, month)]
    else:
        prev = (
            (received.year, received.month - 1) if received.month > 1 else (received.year - 1, 12)
        )
        candidates = [(received.year, received.month), prev]
    for y, mo in candidates:
        try:
            ms = _epoch_ms(datetime(y, mo, day, hour, minute), tz)
        except ValueError:
            continue
        if ms <= limit:
            return ms
    return None


def _epoch_ms(local: datetime, tz: str) -> int:
    # 夏令時間的空缺／重疊：fold=0 和 java.time 的 atZone 結果相同（空缺往後推、重疊取較早的）
    return int(local.replace(tzinfo=ZoneInfo(tz)).timestamp()) * 1000


def format_time(ms: int, tz: str) -> str:
    return datetime.fromtimestamp(ms // 1000, ZoneInfo(tz)).isoformat(timespec="seconds")
