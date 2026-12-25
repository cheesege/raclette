"""規則檔、樣本檔的檢查：JSON Schema、語意、regex 可攜性、目錄結構。

    uv run --project python python tools/validate.py

錯誤（✗）會讓 CI 失敗；警告（!）只提示。
"""

import json
import re
import sys
from datetime import date
from pathlib import Path

import jsonschema

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO / "python" / "src"))

import raclette  # noqa: E402
from raclette.engine import RuleError  # noqa: E402

# 兩邊（Python re、java.util.regex）意義相同的跳脫
_ESCAPE_OK = re.compile(r"[dDwWsSbBnrtf]|u[0-9a-fA-F]{4}|x[0-9a-fA-F]{2}|[^0-9A-Za-z]")
_QUANT = re.compile(r"\{\d+(,\d*)?\}")
# 樣本超過幾個月沒有更新就提醒
STALE_MONTHS = 18


class Report:
    def __init__(self) -> None:
        self.errors: list[str] = []
        self.warnings: list[str] = []

    def error(self, where: str, msg: str) -> None:
        self.errors.append(f"✗ {where}：{msg}")

    def warn(self, where: str, msg: str) -> None:
        self.warnings.append(f"! {where}：{msg}")


def portability(source: str) -> list[str]:
    """regex 有沒有用到可攜子集以外的語法（規格見 docs/SPEC.md）；順便抓巢狀量詞"""
    problems: list[str] = []
    i, n = 0, len(source)
    in_class = False
    # 每層群組：裡面有沒有不定長度的量詞
    stack: list[bool] = []
    last_group_unbounded = False  # 剛結束的群組裡面有沒有不定長度的量詞
    while i < n:
        c = source[i]
        if c == "\\":
            esc = source[i + 1 : i + 6]
            m = _ESCAPE_OK.match(esc)
            if not m:
                problems.append(f"不可攜的跳脫 \\{esc[:1]}（反向參照、\\Z、\\p{{…}} 等都不能用）")
                i += 2
                continue
            if in_class and esc[0] in "bB":
                problems.append("字元類別裡不能用 \\b")
            if in_class and esc[0] == "S":
                problems.append(
                    "字元類別裡不能用 \\S（JavaScript 沒辦法換成 ASCII 語意），請改寫成 [^...]"
                )
            i += 1 + len(m.group())
            last_group_unbounded = False
            continue
        if in_class:
            if c == "[":
                problems.append("字元類別裡不能有沒跳脫的 [（Java 會當成聯集）")
            elif c == "&" and source[i + 1 : i + 2] == "&":
                problems.append("字元類別裡不能有 &&（Java 會當成交集）")
            elif c == "]":
                in_class = False
            i += 1
            continue
        if c == "[":
            in_class = True
            i += 1
            if source[i : i + 1] == "^":
                i += 1
            if source[i : i + 1] == "]":
                problems.append("字元類別開頭的 ] 要跳脫（JavaScript 的 [] 和 [^] 意義不同）")
                i += 1
            last_group_unbounded = False
            continue
        if c == "(":
            rest = source[i + 1 : i + 4]
            if rest.startswith("?"):
                if not re.match(r"\?(:|=|!|<=|<!)", rest):
                    problems.append(
                        f"不能用 ({rest}…（具名群組、inline flag、atomic group 都不可攜）"
                    )
            stack.append(False)
            i += 1
            continue
        if c == ")":
            last_group_unbounded = stack.pop() if stack else False
            i += 1
            # 群組後面的量詞
            unbounded = _unbounded_quantifier(source, i)
            if unbounded and last_group_unbounded:
                problems.append("巢狀的不定長度量詞（像 (a+)+），可能造成 ReDoS")
            if unbounded and stack:
                stack[-1] = True
            if last_group_unbounded and stack:
                stack[-1] = True
            continue
        if c == "{":
            m = _QUANT.match(source, i)
            if not m:
                problems.append("沒跳脫的 {（Java 會報錯），字面的大括號請寫 \\{")
                i += 1
                continue
            if source[m.end() : m.end() + 1] == "+":
                problems.append("不能用佔有量詞（{n,m}+）")
            if stack and m.group(1) == ",":
                stack[-1] = True
            i = m.end()
            continue
        if c in "*+?":
            if source[i + 1 : i + 2] == "+":
                problems.append("不能用佔有量詞（*+ ++ ?+）")
            if c in "*+" and stack:
                stack[-1] = True
        i += 1
    if in_class:
        problems.append("字元類別沒有結束")
    return problems


def _unbounded_quantifier(source: str, i: int) -> bool:
    if source[i : i + 1] in ("*", "+"):
        return True
    m = _QUANT.match(source, i)
    return bool(m and m.group(1) is not None and m.group(1) == ",")


def check_version(report: Report) -> None:
    version = (REPO / "VERSION").read_text().strip()
    found = {
        "python/pyproject.toml": re.search(
            r'^version = "(.+)"', (REPO / "python/pyproject.toml").read_text(), re.M
        ),
        "python/src/raclette/__init__.py": re.search(
            r'__version__ = "(.+)"', (REPO / "python/src/raclette/__init__.py").read_text()
        ),
        "js/package.json": re.search(r'"version": "(.+?)"', (REPO / "js/package.json").read_text()),
        "js/src/index.ts": re.search(r'VERSION = "(.+)"', (REPO / "js/src/index.ts").read_text()),
    }
    for where, m in found.items():
        if not m or m.group(1) != version:
            report.error(where, f"版本要和 VERSION（{version}）一樣")
    # 套件要附授權條款（PyPI、npm 不會跟著 symlink），內容必須和根目錄的一樣
    for sub in ("python", "js"):
        for name in ("LICENSE", "NOTICE"):
            if (REPO / sub / name).read_bytes() != (REPO / name).read_bytes():
                report.error(f"{sub}/{name}", f"要和根目錄的 {name} 一樣")


def check_root(root: Path, report: Report, provider_dirs: bool) -> None:
    rules_schema = json.loads((REPO / "schema/rules.schema.json").read_text())
    samples_schema = json.loads((REPO / "schema/samples.schema.json").read_text())
    all_ids: dict[str, str] = {}
    try:
        rules = raclette.load(root)
    except RuleError as e:
        report.error(str(root), str(e))
        return

    for rules_file in raclette.engine.rule_files(root):
        rel = rules_file.relative_to(REPO).as_posix()
        data = json.loads(rules_file.read_text(encoding="utf-8"))
        for err in jsonschema.Draft202012Validator(rules_schema).iter_errors(data):
            report.error(rel, f"{'/'.join(map(str, err.absolute_path))}：{err.message}")
        if not isinstance(data.get("provider"), dict):
            continue
        pid = data["provider"].get("id", "")
        if provider_dirs:
            if rules_file.parent.name != pid:
                report.error(rel, f"目錄名稱要和 provider.id（{pid}）一樣")
            if rules_file.parent.parent != root:
                report.error(rel, f"要放在 rules/{pid}/ 底下（只有一層目錄）")
        for r in data.get("rules", []):
            rid = r.get("id", "")
            if not rid.startswith(pid + "_"):
                report.error(rel, f"規則 id {rid} 要以 {pid}_ 開頭")
            if rid in all_ids:
                report.error(rel, f"規則 id {rid} 和 {all_ids[rid]} 重複")
            all_ids[rid] = rel
            regexes = [p.get("regex", "") for p in r.get("patterns", [])]
            regexes += [v for v in r.get("match", {}).values() if isinstance(v, str)]
            for src in regexes:
                for problem in portability(src):
                    report.error(f"{rel} {rid}", f"{problem}：{src}")

        samples_file = rules_file.with_name("samples.json")
        srel = samples_file.relative_to(REPO).as_posix()
        if not samples_file.exists():
            report.error(rel, "旁邊要有 samples.json")
            continue
        sdata = json.loads(samples_file.read_text(encoding="utf-8"))
        for err in jsonschema.Draft202012Validator(samples_schema).iter_errors(sdata):
            report.error(srel, f"{'/'.join(map(str, err.absolute_path))}：{err.message}")
        samples = sdata.get("samples", [])
        hit = {s["expected"]["rule"] for s in samples if s.get("expected")}
        for r in data.get("rules", []):
            if r.get("id") not in hit:
                report.error(srel, f"規則 {r.get('id')} 沒有任何命中的樣本")
        if not any(s.get("expected", 0) is None for s in samples):
            report.warn(srel, "建議加至少一個不該命中的反例（OTP、對帳單、行銷通知等）")
        if provider_dirs:
            check_observed(srel, samples, report)
        names = [s.get("name") for s in samples]
        for dup in {x for x in names if names.count(x) > 1}:
            report.error(srel, f"樣本名稱重複：{dup}")

    known = {r.id for r in rules}
    for f in sorted(root.rglob("samples.json")):
        for s in json.loads(f.read_text(encoding="utf-8")).get("samples", []):
            want = s.get("expected")
            if want and want.get("rule") not in known:
                report.error(
                    f.relative_to(REPO).as_posix(), f"{s['name']}：沒有規則 {want['rule']}"
                )


def check_observed(srel: str, samples: list[dict], report: Report) -> None:
    """命中的樣本要寫 observed（真實通知是什麼時候看到這個格式）；每條規則最新的樣本太舊就提醒"""
    newest: dict[str, str] = {}
    for s in samples:
        want = s.get("expected")
        if not want:
            continue
        observed = s.get("observed")
        if not observed:
            report.error(srel, f"{s.get('name')}：命中的樣本要寫 observed（年-月）")
            continue
        rid = want.get("rule", "")
        newest[rid] = max(newest.get(rid, ""), observed)
    today = date.today()
    for rid, observed in sorted(newest.items()):
        year, month = map(int, observed.split("-"))
        age = (today.year - year) * 12 + today.month - month
        if age > STALE_MONTHS:
            report.warn(
                srel,
                f"規則 {rid} 最新的樣本是 {observed}，超過 {STALE_MONTHS} 個月，可能需要重新確認",
            )


def main() -> int:
    report = Report()
    check_version(report)
    check_root(REPO / "rules", report, provider_dirs=True)
    check_root(REPO / "conformance", report, provider_dirs=False)
    for line in report.warnings + report.errors:
        print(line)
    n = len(raclette.load(REPO / "rules"))
    print(f"{n} 條規則；{len(report.errors)} 個錯誤，{len(report.warnings)} 個警告")
    return 1 if report.errors else 0


if __name__ == "__main__":
    sys.exit(main())
