"""比對各語言實作對所有樣本的完整輸出（explain，含解析結果），任何一筆不同就失敗。

python -m raclette dump rules conformance > py.json
（kotlin）./gradlew dumpSamples -Pout=kt.json
（js）node js/dist/cli.mjs dump rules conformance > js.json
python tools/cross_check.py py.json kt.json js.json
"""

import json
import sys


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print("至少要兩個檔案")
        return 2
    outputs = {path: json.loads(open(path, encoding="utf-8").read()) for path in argv}
    base_path, *others = argv
    base = outputs[base_path]
    diffs = total = 0
    for root in sorted(set().union(*outputs.values())):
        tables = {
            path: {(r["file"], r["name"]): r["explain"] for r in out.get(root, [])}
            for path, out in outputs.items()
        }
        keys = sorted(set().union(*tables.values()))
        for key in keys:
            total += 1
            values = {path: t.get(key, "（沒有這個樣本）") for path, t in tables.items()}
            if any(v != values[base_path] for v in values.values()):
                diffs += 1
                print(f"✗ {root}/{key[0]}：{key[1]}")
                for path, v in values.items():
                    print(f"    {path}: {json.dumps(v, ensure_ascii=False)}")
    if not base and not others:
        total = 0
    print(f"{total} 個樣本，{diffs} 個不一致（{len(argv)} 個實作）")
    return 1 if diffs or total == 0 else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
