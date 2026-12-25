"""ReDoS 壓力測試：每個 regex 對一組固定產生的惡意輸入各跑一次，超過時間上限就失敗。

輸入的產生方式（Kotlin 的 RedosTest 用一模一樣的方式，兩邊的 regex 引擎都要測）：
前綴 = 空字串，加上從 regex 原始碼抽出來的每一段字面字串；
重複單位 = UNITS；輸入 = 前綴 + 重複單位 × REPEAT + "\\u0000"。

    uv run --project python python tools/redos_check.py [根目錄...]
"""

import re
import sys
import time
from concurrent.futures import ProcessPoolExecutor, TimeoutError
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "python" / "src"))

from raclette import load  # noqa: E402

REPEAT = 10_000
BUDGET_MS = 100
HARD_LIMIT_S = 60
UNITS = ["1", " ", "|", "a", "1,", "\n", "*", "：", "$", "新臺幣", "日", "。", "/", "1 ", "| "]
META = set("\\^$.|?*+()[]{}")


def literals(source: str) -> list[str]:
    """regex 原始碼裡的字面字串（跳脫的符號算字面，其他跳脫和特殊符號當作分隔）"""
    out, cur, i = [], "", 0
    while i < len(source):
        c = source[i]
        if c == "\\" and i + 1 < len(source):
            nxt = source[i + 1]
            if nxt in META or nxt in "/-":
                cur += nxt
            else:
                out.append(cur)
                cur = ""
            i += 2
            continue
        if c in META:
            out.append(cur)
            cur = ""
        else:
            cur += c
        i += 1
    out.append(cur)
    return sorted({s for s in out if s})


def inputs(source: str) -> list[str]:
    return [p + u * REPEAT + "\u0000" for p in ["", *literals(source)] for u in UNITS]


def regexes(roots: list[Path]) -> list[tuple[str, str, int]]:
    out = []
    for root in roots:
        for rule in load(root):
            out.append((f"{rule.id} sender", rule.sender.pattern, rule.sender.flags))
            if rule.title:
                out.append((f"{rule.id} title", rule.title.pattern, rule.title.flags))
            for i, (regex, _) in enumerate(rule.patterns):
                out.append((f"{rule.id} pattern[{i}]", regex.pattern, regex.flags))
    return out


def worst_ms(source: str, flags: int) -> float:
    regex = re.compile(source, flags)
    worst = 0.0
    for text in inputs(source):
        start = time.perf_counter()
        regex.search(text)
        worst = max(worst, (time.perf_counter() - start) * 1000)
    return worst


def main(argv: list[str]) -> int:
    repo = Path(__file__).resolve().parents[1]
    roots = [Path(a) for a in argv] or [repo / "rules", repo / "conformance"]
    targets = regexes(roots)
    slow = 0
    # Python 的 re 沒辦法中途中斷，所以每個 regex 放到另一個行程跑，整體超過 HARD_LIMIT_S 就砍掉
    with ProcessPoolExecutor() as pool:
        futures = [pool.submit(worst_ms, src, flags) for _, src, flags in targets]
        deadline = time.monotonic() + HARD_LIMIT_S
        for (where, src, _), fut in zip(targets, futures, strict=True):
            try:
                ms = fut.result(timeout=max(0.0, deadline - time.monotonic()))
            except TimeoutError:
                ms = float("inf")
            if ms > BUDGET_MS:
                slow += 1
                shown = "超過時間" if ms == float("inf") else f"{ms:.0f} ms"
                print(f"✗ {where}：最慢 {shown}（上限 {BUDGET_MS} ms）\n    {src}", flush=True)
        if slow:
            for proc in pool._processes.values():  # 卡住的行程直接砍掉，不等它跑完
                proc.kill()
    print(f"{len(targets)} 個 regex，{slow} 個超過時間上限")
    return 1 if slow else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
