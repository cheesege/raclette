"""遮罩：把一則真實通知改成可以公開的樣本（docs/SPEC.md §5、docs/SAMPLES.md）。

依序套用下面的替換，已經替換過的片段不會再被後面的規則改到：
Email → someone@example.com、手機 → 0900-000-000、身分證 → A000000000、驗證碼 → 0、
有遮罩的卡號帳號（2020100***5566）→ 前段 0、末段 1234、「末四碼 5566」→ 1234、
金額（有幣別、後面接「元」、有千分位）→ 同樣格式的隨機數字、5 位以上的數字 → 0 加末段 1234、
「王小明先生」「戶名：王小明」→ ○○○。

日期、時間、店家不會自動改，請自己看過。和 kotlin/、js/ 的實作逐字對應，案例在 conformance/redact.json。
"""

import re
import secrets
from collections.abc import Callable
from typing import Any

from raclette.engine import Message, Rule, format_time, parse

Digits = Callable[[], int]

_A = re.ASCII
_PROTECT_OPEN, _PROTECT_CLOSE = "", ""
_PROTECTED = re.compile("([-]+)")

EMAIL = re.compile(r"[A-Za-z0-9._%+-]+@((?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,})", _A)
MOBILE = re.compile(r"(?<![0-9])09[0-9]{2}([- ]?)[0-9]{3}([- ]?)[0-9]{3}(?![0-9])", _A)
NATIONAL_ID = re.compile(r"(?<![A-Za-z0-9])[A-Z][1289][0-9]{8}(?![0-9])", _A)
OTP = re.compile(r"(驗證碼|認證碼|OTP|動態密碼)([^0-9\n]{0,10})([0-9]{4,8})", _A)
MASKED = re.compile(r"[0-9*＊●•]+(?:-[0-9*＊●•]+)*", _A)
LAST_FOUR = re.compile(
    r"(末四碼|末4碼|後四碼|後4碼|末四位|尾號)([ \t:：(（]*)([0-9]{4})(?![0-9])", _A
)
_NUM = r"[0-9][0-9,]*(?:\.[0-9]+)?"
AMOUNT_BEFORE = re.compile(
    r"(NT\$|US\$|TWD|USD|JPY|新臺幣|新台幣|台幣|日圓|\$)([ \t]*)(" + _NUM + ")", _A
)
AMOUNT_AFTER = re.compile(r"(?<![0-9,.])(" + _NUM + r")([ \t]*元)", _A)
GROUPED = re.compile(r"(?<![0-9,.])[0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]+)?(?![0-9])", _A)
LONG_DIGITS = re.compile(r"[0-9]{5,}", _A)
NAME_TITLE = re.compile(r"[一-鿿]{2,3}(?=[ \t]*(?:先生|小姐|女士))", _A)
NAME_FIELD = re.compile(r"(戶名|姓名|收款人|付款人|持卡人)([ \t]*[:：][ \t]*)([一-鿿]{2,4})", _A)

MASK_CHARS = "*＊●•"
NOTES = ["日期、時間、店家沒有自動更動，請自己確認是否會透露個人資訊"]


def random_digits() -> Digits:
    return lambda: secrets.randbelow(10)


def cycle_digits(digits: str) -> Digits:
    """測試用：依序重複給 digits 裡的數字"""
    state = {"i": 0}

    def nxt() -> int:
        d = int(digits[state["i"] % len(digits)])
        state["i"] += 1
        return d

    return nxt


def fake_tail(n: int) -> str:
    """末段 n 位數字的假值：1234 靠右，前面補 0"""
    return ("0" * max(0, n - 4) + "1234")[-n:]


class _Redactor:
    def __init__(self, digits: Digits) -> None:
        self.digits = digits
        self.saved: list[str] = []
        self.counts: dict[str, int] = {}

    def keep(self, text: str, kind: str) -> str:
        """替換好的片段先換成看不見的佔位字元，後面的規則就不會再改到它"""
        self.counts[kind] = self.counts.get(kind, 0) + 1
        self.saved.append(text)
        idx = "".join(chr(0xE010 + int(d)) for d in str(len(self.saved) - 1))
        return _PROTECT_OPEN + idx + _PROTECT_CLOSE

    def restore(self, text: str) -> str:
        def back(m: re.Match[str]) -> str:
            return self.saved[int("".join(str(ord(c) - 0xE010) for c in m.group(1)))]

        return _PROTECTED.sub(back, text)

    def random_number(self, number: str) -> str:
        out = []
        first = True
        for c in number:
            if "0" <= c <= "9":
                d = self.digits()
                out.append(str(d % 9 + 1) if first else str(d))
                first = False
            else:
                out.append(c)
        return "".join(out)

    def text(self, text: str, sender_domain: str | None) -> str:
        def email(m: re.Match[str]) -> str:
            if sender_domain and m.group(1).lower() == sender_domain:
                return m.group(0)
            return self.keep("someone@example.com", "email")

        def masked(m: re.Match[str]) -> str:
            token = m.group(0)
            if not any(c in MASK_CHARS for c in token) or not any(c.isdigit() for c in token):
                return token
            groups = re.findall(r"[0-9]+|[^0-9]+", token)
            last_digits = max(i for i, g in enumerate(groups) if g[0].isdigit())
            out = []
            for i, g in enumerate(groups):
                if not g[0].isdigit():
                    out.append(g)
                elif i == last_digits and i == len(groups) - 1:
                    out.append(fake_tail(len(g)))
                else:
                    out.append("0" * len(g))
            return self.keep("".join(out), "account")

        steps: list[tuple[re.Pattern[str], Callable[[re.Match[str]], str]]] = [
            (EMAIL, email),
            (MOBILE, lambda m: self.keep(f"0900{m.group(1)}000{m.group(2)}000", "phone")),
            (NATIONAL_ID, lambda m: self.keep("A000000000", "national_id")),
            (
                OTP,
                lambda m: m.group(1) + m.group(2) + self.keep("0" * len(m.group(3)), "otp"),
            ),
            (MASKED, masked),
            (
                LAST_FOUR,
                lambda m: m.group(1) + m.group(2) + self.keep("1234", "card4"),
            ),
            (
                AMOUNT_BEFORE,
                lambda m: (
                    m.group(1) + m.group(2) + self.keep(self.random_number(m.group(3)), "amount")
                ),
            ),
            (
                AMOUNT_AFTER,
                lambda m: self.keep(self.random_number(m.group(1)), "amount") + m.group(2),
            ),
            (GROUPED, lambda m: self.keep(self.random_number(m.group(0)), "amount")),
            (LONG_DIGITS, lambda m: self.keep(fake_tail(len(m.group(0))), "account")),
            (NAME_TITLE, lambda m: self.keep("○○○", "name")),
            (NAME_FIELD, lambda m: m.group(1) + m.group(2) + self.keep("○○○", "name")),
        ]
        for pattern, repl in steps:
            text = pattern.sub(repl, text)
        return text


def redact(m: Message, digits: Digits | None = None) -> tuple[Message, dict[str, int]]:
    """回傳遮罩後的通知，以及每一類替換了幾處"""
    r = _Redactor(digits or random_digits())
    domain = (
        m.sender.rsplit("@", 1)[1].lower() if m.channel == "email" and "@" in m.sender else None
    )
    title = r.text(m.title, domain)
    body = r.text(m.body, domain)
    out = Message(m.channel, m.sender, r.restore(title), r.restore(body), m.received_ms)
    return out, dict(sorted(r.counts.items()))


EXPECTED_KEYS = ("rule", "type", "amount", "currency", "merchant", "card4", "time")
OPTIONAL_KEYS = (
    "instrument",
    "reversal",
    "balance",
    "original_amount",
    "original_currency",
    "category",
)


def to_sample(rules: list[Rule], m: Message, digits: Digits | None = None) -> dict[str, Any]:
    """遮罩後做成一筆 samples.json 的樣本；expected 用目前的規則預填，沒命中就是 null"""
    red, counts = redact(m, digits)
    got = parse(rules, red)
    expected = None
    if got is not None:
        j = got.to_json()
        expected = {k: j[k] for k in EXPECTED_KEYS}
        expected.update({k: j[k] for k in OPTIONAL_KEYS if j[k] is not None})
    return {
        "sample": {
            "name": "（請填寫：哪一家、什麼通知、有什麼特別的地方）",
            "observed": format_time(m.received_ms)[:7],
            "message": {
                "channel": red.channel,
                "sender": red.sender,
                "title": red.title,
                "body": red.body,
                "received": format_time(red.received_ms),
            },
            "expected": expected,
        },
        "replaced": counts,
        "notes": NOTES,
    }
