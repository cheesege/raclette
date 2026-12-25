"""通知 → 交易資訊的解析引擎。行為定義在 docs/SPEC.md，和 kotlin/、js/ 的實作逐字對應。

regex 只用一般的 `( )` 群組，靠 `fields` 列出每個群組對應的欄位（amount 必有）。
通知裡的日期沒有年份（甚至只有「10日」）時改用 month、day、hour、minute，缺的年、月從收到的時間推回去。
每個 pattern 依序套用在「標題＋換行＋內文」上，同一個欄位以先找到的為準。
"""

import json
import re
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from pathlib import Path
from typing import Any

SCHEMA_VERSION = 1

FIELDS = frozenset(
    {
        "amount",
        "currency",
        "merchant",
        "card4",
        "datetime",
        "month",
        "day",
        "hour",
        "minute",
        "balance",
        "original_amount",
        "original_currency",
    }
)
TYPES = frozenset({"expense", "income", "transfer"})
INSTRUMENTS = frozenset({"credit_card", "debit_card", "account", "e_wallet"})
REVERSALS = frozenset({"refund", "cancellation"})
CATEGORIES = frozenset({"rebate", "interest", "dividend", "fee", "salary"})

DEFAULT_CURRENCY = "TWD"
# 台灣從 1980 年起都是 UTC+8、沒有夏令時間，所以直接用固定時差
TAIPEI = timezone(timedelta(hours=8))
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

# 擷取到的值去掉兩端的這些字元（Unicode White_Space）；各語言內建的 strip 範圍不一樣，所以明確列出
WHITESPACE = "\t\n\x0b\x0c\r \x85\xa0                　"

# \d \w \s \b 一律用 ASCII 語意，和 JVM 的 java.util.regex 預設一樣
_FLAGS = re.ASCII
_DATE = re.compile(
    r"(\d{2,4})[/\-.年](\d{1,2})[/\-.月](\d{1,2})日?(?:\s*(\d{1,2}):(\d{2})(?::(\d{2}))?)?",
    _FLAGS,
)
_ISO_CURRENCY = re.compile(r"[A-Z]{3}", _FLAGS)
_NUMBER = re.compile(r"([0-9]+)(\.[0-9]+)?", _FLAGS)
_DIGITS = re.compile(r"[0-9]+", _FLAGS)


class RuleError(ValueError):
    """規則檔格式不對"""


@dataclass(frozen=True)
class Message:
    channel: str  # email | push
    sender: str  # email：寄件者地址；push：App 套件名稱
    title: str  # email：主旨；push：通知標題
    body: str  # email 是 HTML 的話先用 html_to_text() 轉成文字
    received_ms: int


@dataclass(frozen=True)
class Provider:
    id: str
    name: str
    name_en: str | None = None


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
    # 通知裡抓不到店家時用的文字（例如「帳戶轉出」）
    merchant: str = ""
    instrument: str | None = None
    reversal: str | None = None
    # 建議分類；使用端可以忽略
    category: str | None = None
    # 只有 email 規則用：Gmail 搜尋條件
    gmail_query: str | None = None

    def sender_matches(self, m: Message) -> bool:
        return m.channel == self.channel and self.sender.search(m.sender) is not None

    def title_matches(self, m: Message) -> bool:
        return self.title is None or self.title.search(m.title) is not None

    def matches(self, m: Message) -> bool:
        return self.sender_matches(m) and self.title_matches(m)


@dataclass(frozen=True)
class Parsed:
    rule_id: str
    provider_id: str | None
    type: str
    amount: str  # 十進位字串（canonical_number）
    currency: str
    merchant: str
    card4: str | None
    time_ms: int
    # message：時間是從通知裡解析出來的；received：通知裡沒有，用收到的時間
    time_source: str
    # second | minute | day：通知裡的時間精確到哪裡（received 算 second）
    time_precision: str
    instrument: str | None = None
    reversal: str | None = None
    balance: str | None = None
    original_amount: str | None = None
    original_currency: str | None = None
    category: str | None = None

    @property
    def amount_decimal(self) -> Decimal:
        return Decimal(self.amount)

    def to_json(self) -> dict[str, Any]:
        """跨語言比對用的標準輸出（tools/cross_check.py）"""
        return {
            "rule": self.rule_id,
            "provider": self.provider_id,
            "type": self.type,
            "amount": self.amount,
            "currency": self.currency,
            "merchant": self.merchant,
            "card4": self.card4,
            "time": format_time(self.time_ms),
            "time_ms": self.time_ms,
            "time_source": self.time_source,
            "time_precision": self.time_precision,
            "instrument": self.instrument,
            "reversal": self.reversal,
            "balance": self.balance,
            "original_amount": self.original_amount,
            "original_currency": self.original_currency,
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


BUNDLED = Path(__file__).with_name("raclette-rules.json")


def bundled() -> list[Rule]:
    """套件附的規則（發布時打包進去，和套件同一個版本）"""
    if not BUNDLED.exists():
        raise RuleError("這份安裝沒有附規則（從原始碼安裝時請用 load() 載入 rules/ 目錄）")
    return load(BUNDLED)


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
    provider = Provider(id=p["id"], name=p["name"], name_en=p.get("name_en"))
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
    for key, allowed in (("instrument", INSTRUMENTS), ("reversal", REVERSALS)):
        if r.get(key) is not None and r[key] not in allowed:
            raise RuleError(f"{where}：不認得的 {key} {r[key]!r}")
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
        merchant=r.get("merchant", ""),
        instrument=r.get("instrument"),
        reversal=r.get("reversal"),
        category=r.get("category"),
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


def push_packages(rules: list[Rule]) -> list[str]:
    """推播規則的套件名稱 regex（給 Android 的 NotificationListener 先過濾不相關的通知）"""
    return sorted({r.sender.pattern for r in rules if r.channel == "push"})


# ---------- 解析 ----------


def _input(m: Message, max_input_chars: int) -> str:
    return f"{m.title}\n{m.body}"[:max_input_chars]


def _capture(rule: Rule, text: str) -> tuple[dict[str, str], list[dict[str, Any]]]:
    """套用規則的每個 pattern；回傳抓到的欄位，以及每個 pattern 的比對紀錄（給 explain）"""
    found: dict[str, str] = {}
    trace: list[dict[str, Any]] = []
    for regex, fields in rule.patterns:
        hit = regex.search(text)
        groups: dict[str, str | None] = {}
        if hit is not None:
            for name, value in zip(fields, hit.groups(), strict=True):
                v = value.strip(WHITESPACE) if value is not None else None
                groups[name] = v
                if v is not None and name not in found:
                    found[name] = v
        trace.append({"matched": hit is not None, "groups": groups})
    return found, trace


def _result(rule: Rule, found: dict[str, str], received_ms: int) -> Parsed | None:
    amount = parse_amount(found.get("amount"))
    if amount is None:
        return None
    hit = parse_datetime(found.get("datetime"))
    if hit is None:
        hit = datetime_from_parts(found, received_ms)
    time_ms, precision = hit if hit is not None else (received_ms, "second")
    return Parsed(
        rule_id=rule.id,
        provider_id=rule.provider.id if rule.provider else None,
        type=rule.type,
        amount=amount,
        currency=normalize_currency(found.get("currency")) or rule.currency,
        merchant=found.get("merchant") or rule.merchant,
        card4=found.get("card4"),
        time_ms=time_ms,
        time_source="message" if hit is not None else "received",
        time_precision=precision,
        instrument=rule.instrument,
        reversal=rule.reversal,
        balance=canonical_number(found.get("balance")),
        original_amount=parse_amount(found.get("original_amount")),
        original_currency=normalize_currency(found.get("original_currency")),
        category=rule.category,
    )


def parse(rules: list[Rule], m: Message, max_input_chars: int = MAX_INPUT_CHARS) -> Parsed | None:
    """第一條對得上而且抓得到金額的規則；都對不上回傳 None。"""
    text = _input(m, max_input_chars)
    for rule in rules:
        if not rule.matches(m):
            continue
        found, _ = _capture(rule, text)
        if (got := _result(rule, found, m.received_ms)) is not None:
            return got
    return None


def recognize(rules: list[Rule], m: Message) -> str | None:
    """寄件者對得上哪個提供者（不看標題和內文）。parse() 沒結果但這裡有，
    表示「應該是某家的通知，但規則抓不到」：可以提示使用者貢獻樣本。"""
    for rule in rules:
        if rule.sender_matches(m):
            return rule.provider.id if rule.provider else rule.id
    return None


def explain(
    rules: list[Rule], m: Message, max_input_chars: int = MAX_INPUT_CHARS
) -> dict[str, Any]:
    """除錯用：每條寄件者對得上的規則，標題、每個 pattern 有沒有命中、抓到什麼"""
    text = _input(m, max_input_chars)
    traces = []
    result: Parsed | None = None
    for rule in rules:
        if not rule.sender_matches(m):
            continue
        found, patterns = _capture(rule, text)
        title_ok = rule.title_matches(m)
        got = _result(rule, found, m.received_ms) if title_ok else None
        selected = result is None and got is not None
        if selected:
            result = got
        traces.append(
            {
                "rule": rule.id,
                "title_matched": title_ok,
                "patterns": patterns,
                "amount": got.amount if got else None,
                "selected": selected,
            }
        )
    return {
        "recognized": recognize(rules, m),
        "rules": traces,
        "result": result.to_json() if result else None,
    }


def canonical_number(value: str | None) -> str | None:
    """去掉千分位後必須是「數字[.數字]」；整數部分去掉多餘的前導 0，小數部分照原樣"""
    if not value:
        return None
    plain = value.replace(",", "").replace("，", "")
    hit = _NUMBER.fullmatch(plain)
    if hit is None:
        return None
    return (hit.group(1).lstrip("0") or "0") + (hit.group(2) or "")


def parse_amount(value: str | None) -> str | None:
    """canonical_number，而且大於 0"""
    n = canonical_number(value)
    return n if n is not None and Decimal(n) > 0 else None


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


def parse_datetime(value: str | None) -> tuple[int, str] | None:
    """YYYY/MM/DD[ HH:MM[:SS]]（也接受 - . 年月日）；2–3 位數的年份是民國年；沒有時間就算中午 12 點。
    回傳 (epoch ms, 精確度)"""
    if not value:
        return None
    hit = _DATE.search(value)
    if hit is None:
        return None
    y, mo, d, h, mi, s = hit.groups()
    year = int(y) + (1911 if len(y) <= 3 else 0)
    ms = epoch_ms(
        year, int(mo), int(d), int(h) if h else 12, int(mi) if mi else 0, int(s) if s else 0
    )
    if ms is None:
        return None
    return ms, "second" if s else "minute" if h else "day"


def datetime_from_parts(found: dict[str, str], received_ms: int) -> tuple[int, str] | None:
    """沒有年份的日期：day 必有，month、hour、minute 選填（沒有時間算中午 12 點）。
    缺的年（或年、月）取「不晚於收到通知隔天」的最近一個：1 月收到 12 月 30 日的通知算去年。"""
    if "day" not in found:
        return None
    parts = [found.get(k) for k in ("day", "month", "hour", "minute")]
    # 只接受 ASCII 數字（Python 的 int() 也接受全形數字、底線，其他語言不一定）
    if any(v is not None and not _DIGITS.fullmatch(v) for v in parts):
        return None
    day = int(found["day"])
    month = int(found["month"]) if "month" in found else None
    hour, minute = int(found.get("hour", 12)), int(found.get("minute", 0))
    received = datetime.fromtimestamp(received_ms // 1000, TAIPEI)
    limit = received_ms + 24 * 3600 * 1000
    if month is not None:
        candidates = [(received.year, month), (received.year - 1, month)]
    else:
        prev = (
            (received.year, received.month - 1) if received.month > 1 else (received.year - 1, 12)
        )
        candidates = [(received.year, received.month), prev]
    for y, mo in candidates:
        ms = epoch_ms(y, mo, day, hour, minute, 0)
        if ms is not None and ms <= limit:
            return ms, "minute" if "hour" in found else "day"
    return None


def epoch_ms(year: int, month: int, day: int, hour: int, minute: int, second: int) -> int | None:
    """台灣時間 → epoch ms；不存在的日期時間回傳 None"""
    try:
        local = datetime(year, month, day, hour, minute, second, tzinfo=TAIPEI)
    except ValueError:
        return None
    return int(local.timestamp()) * 1000


def format_time(ms: int) -> str:
    return datetime.fromtimestamp(ms // 1000, TAIPEI).isoformat(timespec="seconds")


# ---------- 去重 ----------


def dedup_key(p: Parsed) -> str:
    """可能是同一筆交易的候選分組用：提供者、類型、幣別、金額。
    同一組裡再用 same_transaction() 確認。"""
    return f"{p.provider_id or ''}|{p.type}|{p.currency}|{Decimal(p.amount).normalize():f}"


def same_transaction(a: Parsed, b: Parsed, window_minutes: int = 30) -> bool:
    """推播和通知信、或同一則通知收到兩次，看起來是不是同一筆交易。
    同一提供者、類型、幣別、金額、退款／取消，末四碼相同或其中一邊沒有，
    時間相差不超過 window_minutes（其中一邊只有日期時，比同一天）。"""
    if dedup_key(a) != dedup_key(b) or a.reversal != b.reversal:
        return False
    if a.card4 and b.card4 and a.card4 != b.card4:
        return False
    if "day" in (a.time_precision, b.time_precision):
        return _local_date(a.time_ms) == _local_date(b.time_ms)
    return abs(a.time_ms - b.time_ms) <= window_minutes * 60 * 1000


def _local_date(ms: int) -> str:
    return datetime.fromtimestamp(ms // 1000, TAIPEI).date().isoformat()
