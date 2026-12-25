"""把 rules/ 底下所有提供者打包成一個檔案（不含樣本），給使用端固定版本使用。

uv run --project python python tools/bundle.py [輸出路徑，預設 dist/raclette-rules.json]
"""

import json
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO / "python" / "src"))

import raclette  # noqa: E402
from raclette.engine import rule_files  # noqa: E402


def bundle() -> dict:
    providers = []
    for f in rule_files(REPO / "rules"):
        doc = json.loads(f.read_text(encoding="utf-8"))
        doc.pop("$schema", None)
        providers.append(doc)
    return {
        "schema_version": raclette.SCHEMA_VERSION,
        "version": (REPO / "VERSION").read_text().strip(),
        "license": "Apache-2.0",
        "source": "https://github.com/cheesege/raclette",
        "providers": providers,
    }


def main(argv: list[str]) -> int:
    out = Path(argv[0]) if argv else REPO / "dist" / "raclette-rules.json"
    data = bundle()
    text = json.dumps(data, ensure_ascii=False, indent=1) + "\n"
    rules = raclette.loads(text)  # 打包出來的檔案要能載入
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(text, encoding="utf-8")
    print(f"{out}：{len(data['providers'])} 個提供者、{len(rules)} 條規則，版本 {data['version']}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
