"""樣本檔（samples.json）：讀取、執行、和 expected 比對。測試和 CLI 共用。"""

import json
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any

from raclette.engine import Message, Rule, explain, load, parse

# expected 一定要寫的欄位；其他選填（沒寫就不比）
REQUIRED = ("rule", "type", "amount", "currency", "merchant", "card4", "time")
OPTIONAL = (
    "time_source",
    "time_precision",
    "instrument",
    "reversal",
    "balance",
    "original_amount",
    "original_currency",
    "category",
)


@dataclass(frozen=True)
class Sample:
    file: str  # 相對於根目錄的路徑
    name: str
    message: Message
    expected: dict[str, Any] | None


def epoch_ms(iso: str) -> int:
    """ISO 8601，一定要有時區（+08:00）"""
    d = datetime.fromisoformat(iso)
    if d.tzinfo is None:
        raise ValueError(f"時間要帶時區：{iso}")
    return int(d.timestamp() * 1000)


def sample_files(root: Path) -> list[Path]:
    return sorted(root.rglob("samples.json"), key=lambda f: f.relative_to(root).as_posix())


def load_samples(root: Path) -> list[Sample]:
    out = []
    for f in sample_files(root):
        data = json.loads(f.read_text(encoding="utf-8"))
        for s in data["samples"]:
            m = s["message"]
            out.append(
                Sample(
                    file=f.relative_to(root).as_posix(),
                    name=s["name"],
                    message=Message(
                        m["channel"], m["sender"], m["title"], m["body"], epoch_ms(m["received"])
                    ),
                    expected=s["expected"],
                )
            )
    return out


def run(rules: list[Rule], sample: Sample) -> dict[str, Any] | None:
    got = parse(rules, sample.message)
    return got.to_json() if got else None


def mismatches(got: dict[str, Any] | None, want: dict[str, Any] | None) -> list[str]:
    """和 expected 不同的地方；空的就是通過"""
    if want is None or got is None:
        return [] if want is got else [f"expected {want!r}, got {got!r}"]
    diffs = []
    for key in REQUIRED + OPTIONAL:
        if key not in want:
            if key in REQUIRED:
                diffs.append(f"expected 缺少 {key}")
            continue
        w, g = want[key], got[key]
        if key == "time":
            w, g = epoch_ms(w), got["time_ms"]
        if w != g:
            diffs.append(f"{key}: expected {want[key]!r}, got {got[key]!r}")
    return diffs


def dump(root: Path) -> list[dict[str, Any]]:
    """root 底下所有樣本的完整 explain 輸出（含解析結果），給 tools/cross_check.py 比對各語言"""
    rules = load(root)
    return [
        {"file": s.file, "name": s.name, "explain": explain(rules, s.message)}
        for s in load_samples(root)
    ]
