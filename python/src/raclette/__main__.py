"""python -m raclette dump <根目錄>...：把樣本的解析結果輸出成 JSON（跨語言比對用）
python -m raclette check <根目錄>...：跑樣本並和 expected 比對"""

import argparse
import json
import sys
from pathlib import Path

from raclette import load
from raclette.samples import dump, load_samples, mismatches, run


def main() -> int:
    ap = argparse.ArgumentParser(prog="raclette")
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("dump", "check"):
        p = sub.add_parser(name)
        p.add_argument("roots", nargs="+", type=Path)
    args = ap.parse_args()

    if args.cmd == "dump":
        out = {root.as_posix(): dump(root) for root in args.roots}
        json.dump(out, sys.stdout, ensure_ascii=False, indent=1, sort_keys=True)
        print()
        return 0

    failed = total = 0
    for root in args.roots:
        rules = load(root)
        for s in load_samples(root):
            total += 1
            if diffs := mismatches(run(rules, s), s.expected):
                failed += 1
                print(f"✗ {root}/{s.file}：{s.name}")
                for d in diffs:
                    print(f"    {d}")
    print(f"{total - failed}/{total} 個樣本通過")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
