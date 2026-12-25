"""建置線上測試頁（GitHub Pages）：site/ + 打包的規則 + 所有樣本 + JS 引擎。

(cd js && npm ci && npm run build)
uv run --project python python tools/build_site.py [輸出目錄，預設 _site]
"""

import json
import shutil
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO / "tools"))

from bundle import bundle  # noqa: E402


def main(argv: list[str]) -> int:
    out = Path(argv[0]) if argv else REPO / "_site"
    engine = REPO / "js" / "dist" / "raclette.browser.js"
    if not engine.exists():
        print("先建置 JS：cd js && npm ci && npm run build")
        return 1
    if out.exists():
        shutil.rmtree(out)
    shutil.copytree(REPO / "site", out)
    shutil.copy(engine, out / "raclette.browser.js")
    (out / "raclette-rules.json").write_text(
        json.dumps(bundle(), ensure_ascii=False), encoding="utf-8"
    )
    samples = []
    for f in sorted((REPO / "rules").glob("*/samples.json")):
        for s in json.loads(f.read_text(encoding="utf-8"))["samples"]:
            samples.append({"provider": f.parent.name, "name": s["name"], "message": s["message"]})
    (out / "samples.json").write_text(json.dumps(samples, ensure_ascii=False), encoding="utf-8")
    print(f"{out}：{len(samples)} 個範例")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
