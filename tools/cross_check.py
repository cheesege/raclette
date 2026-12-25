"""比對 Python 和 Kotlin 對所有樣本的完整輸出，任何一筆不同就失敗。

python -m raclette dump rules conformance > py.json
（kotlin）./gradlew dumpSamples -Pout=kt.json
python tools/cross_check.py py.json kt.json
"""

import json
import sys


def main(argv: list[str]) -> int:
    a_path, b_path = argv
    a = json.loads(open(a_path, encoding="utf-8").read())
    b = json.loads(open(b_path, encoding="utf-8").read())
    diffs = 0
    total = 0
    for root in sorted(set(a) | set(b)):
        xs = {(r["file"], r["name"]): r["result"] for r in a.get(root, [])}
        ys = {(r["file"], r["name"]): r["result"] for r in b.get(root, [])}
        for key in sorted(set(xs) | set(ys)):
            total += 1
            if key not in xs or key not in ys:
                diffs += 1
                print(f"✗ {root}/{key[0]}：{key[1]}：只有一邊有這個樣本")
            elif xs[key] != ys[key]:
                diffs += 1
                print(
                    f"✗ {root}/{key[0]}：{key[1]}\n    {a_path}: {xs[key]}\n    {b_path}: {ys[key]}"
                )
    print(f"{total} 個樣本，{diffs} 個不一致")
    return 1 if diffs or total == 0 else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
