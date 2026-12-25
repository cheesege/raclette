"""個資偵測：掃 repo 裡的 .json、.md、.yml、.txt，找看起來像真實卡號、帳號、身分證、電話、Email 的字串。

    uv run --project python python tools/scan_pii.py [檔案或目錄...]

錯誤（✗）會讓 CI 失敗；警告（!）只提示，審 PR 時人工確認。
全部同一個數字（0000000000000000）視為明顯的假資料。去識別化的做法見 docs/SAMPLES.md。
"""

import re
import sys
from collections.abc import Iterator
from dataclasses import dataclass
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
SUFFIXES = {".json", ".md", ".yml", ".yaml", ".txt"}
SKIP_DIRS = {".git", ".venv", "build", ".gradle", "node_modules", "dist", ".pytest_cache"}
# 遮罩工具的測試輸入：故意放了虛構的卡號、手機、身分證格式，用來確認會被換掉
EXEMPT = {"conformance/redact.json"}

# 前後不是英數字（中文字旁邊也要抓得到，所以不用 \b）
_L = r"(?<![0-9A-Za-z])"
_R = r"(?![0-9A-Za-z])"

CARD = re.compile(_L + r"\d(?:[ -]?\d){12,18}" + _R)
LONG_DIGITS = re.compile(r"\d{10,}")
TW_ID = re.compile(_L + r"[A-Z][1289]\d{8}" + _R)
TW_MOBILE = re.compile(_L + r"09\d{2}[- ]?\d{3}[- ]?\d{3}" + _R)
EMAIL = re.compile(r"[A-Za-z0-9._%+-]+@((?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,})")
SAFE_DOMAINS = re.compile(r"(^|\.)(example\.(com|net|org)|example|test|invalid|localhost)$", re.I)

NAME_TITLE = re.compile(r"[一-鿿]{2,3}\s*(?:先生|小姐|女士)")
NAME_FIELD = re.compile(r"(?:戶名|姓名|收款人|付款人|持卡人)\s*[:：]\s*[一-鿿]{2,4}")
ADDRESS = re.compile(
    r"[一-鿿]{1,6}(?:路|街|大道)(?:[一二三四五六七八九十\d]+段)?\d+(?:巷\d+)?(?:弄\d+)?號"
)


@dataclass(frozen=True)
class Finding:
    path: str
    line: int
    level: str  # error | warning
    kind: str
    text: str


def luhn(digits: str) -> bool:
    total = 0
    for i, ch in enumerate(reversed(digits)):
        d = int(ch)
        if i % 2 == 1:
            d = d * 2 - 9 if d > 4 else d * 2
        total += d
    return total % 10 == 0


def obviously_fake(digits: str) -> bool:
    return len(set(digits)) == 1


def scan_text(text: str, path: str = "<text>") -> list[Finding]:
    out: list[Finding] = []
    senders = {m.group(1).lower() for m in re.finditer(r'"sender":\s*"[^"@]*@([^"]+)"', text)}

    def add(level: str, kind: str, m: re.Match[str]) -> None:
        line = text.count("\n", 0, m.start()) + 1
        out.append(Finding(path, line, level, kind, m.group(0)))

    for m in CARD.finditer(text):
        digits = re.sub(r"\D", "", m.group(0))
        if luhn(digits) and not obviously_fake(digits):
            add("error", "疑似信用卡號（通過 Luhn 檢查）", m)
    for m in LONG_DIGITS.finditer(text):
        if not obviously_fake(m.group(0)):
            add("error", "連續 10 位以上的數字（帳號、電話、身分證？）", m)
    for m in TW_ID.finditer(text):
        add("error", "疑似身分證／居留證號", m)
    for m in TW_MOBILE.finditer(text):
        if not obviously_fake(re.sub(r"\D", "", m.group(0))[2:]):
            add("error", "疑似手機號碼", m)
    for m in EMAIL.finditer(text):
        domain = m.group(1).lower()
        if SAFE_DOMAINS.search(domain):
            continue
        if domain in senders:  # 樣本自己的寄件者（銀行）
            continue
        add("error", "Email 地址（請換成 example.com）", m)
    for pattern, kind in (
        (NAME_TITLE, "疑似姓名"),
        (NAME_FIELD, "疑似姓名"),
        (ADDRESS, "疑似地址"),
    ):
        for m in pattern.finditer(text):
            add("warning", kind, m)
    return out


def files(targets: list[Path]) -> Iterator[Path]:
    for t in targets:
        if t.is_file():
            yield t
            continue
        for f in sorted(t.rglob("*")):
            if f.is_file() and f.suffix in SUFFIXES and not SKIP_DIRS & set(f.parts):
                yield f


def main(argv: list[str]) -> int:
    targets = [Path(a) for a in argv] or [REPO]
    findings: list[Finding] = []
    for f in files(targets):
        try:
            rel = f.resolve().relative_to(REPO).as_posix()
        except ValueError:
            rel = str(f)
        if rel in EXEMPT:
            continue
        findings.extend(scan_text(f.read_text(encoding="utf-8"), rel))
    errors = [x for x in findings if x.level == "error"]
    for x in sorted(findings, key=lambda x: (x.level, x.path, x.line)):
        mark = "✗" if x.level == "error" else "!"
        print(f"{mark} {x.path}:{x.line}：{x.kind}：{x.text}")
    print(f"{len(errors)} 個錯誤，{len(findings) - len(errors)} 個警告")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
