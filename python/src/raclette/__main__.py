"""python -m raclette dump <根目錄>...：把樣本的 explain 輸出成 JSON（跨語言比對用）
python -m raclette check <根目錄>...：跑樣本並和 expected 比對
python -m raclette redact [--rules 路徑] [--html] < 通知.json：遮罩一則真實通知，輸出可以貼到 PR 的樣本
    通知.json：{"channel": "push", "sender": "...", "title": "...", "body": "...", "received": "2026-11-03T19:45:00+08:00"}"""

import argparse
import json
import sys
from pathlib import Path

from raclette import Message, bundled, html_to_text, load
from raclette.redact import to_sample
from raclette.samples import dump, epoch_ms, load_samples, mismatches, run


def main() -> int:
    ap = argparse.ArgumentParser(prog="raclette")
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("dump", "check"):
        p = sub.add_parser(name)
        p.add_argument("roots", nargs="+", type=Path)
    p = sub.add_parser("redact")
    p.add_argument("--rules", type=Path, help="規則目錄或打包檔，預設用套件附的規則")
    p.add_argument("--html", action="store_true", help="body 是 HTML，先轉成文字")
    args = ap.parse_args()

    if args.cmd == "redact":
        m = json.load(sys.stdin)
        body = html_to_text(m["body"]) if args.html else m["body"]
        msg = Message(m["channel"], m["sender"], m["title"], body, epoch_ms(m["received"]))
        rules = load(args.rules) if args.rules else bundled()
        json.dump(to_sample(rules, msg), sys.stdout, ensure_ascii=False, indent=2)
        print()
        return 0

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
