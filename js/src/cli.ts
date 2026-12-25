#!/usr/bin/env node
/**
 * raclette dump <根目錄>...：把樣本的 explain 輸出成 JSON（跨語言比對用）
 * raclette check <根目錄>...：跑樣本並和 expected 比對
 * raclette redact --rules <規則> [--html] < 通知.json：遮罩一則真實通知，輸出可以貼到 PR 的樣本
 */
import { readFileSync } from "node:fs";
import { explain, parse, type Parsed } from "./engine.js";
import { htmlToText } from "./html.js";
import { epochMsFromIso, load, loadSamples } from "./node.js";
import { toSample } from "./redact.js";

const REQUIRED = ["rule", "type", "amount", "currency", "merchant", "card4", "time"];
const OPTIONAL = ["time_source", "time_precision", "instrument", "reversal", "balance", "original_amount", "original_currency", "category"];

function mismatches(got: Parsed | null, want: Record<string, unknown> | null): string[] {
  if (want === null || got === null) return want === got ? [] : [`expected ${JSON.stringify(want)}, got ${JSON.stringify(got)}`];
  const diffs: string[] = [];
  const g = got as unknown as Record<string, unknown>;
  for (const key of [...REQUIRED, ...OPTIONAL]) {
    if (!(key in want)) {
      if (REQUIRED.includes(key)) diffs.push(`expected 缺少 ${key}`);
      continue;
    }
    const same = key === "time" ? epochMsFromIso(want[key] as string) === got.time_ms : want[key] === g[key];
    if (!same) diffs.push(`${key}: expected ${JSON.stringify(want[key])}, got ${JSON.stringify(g[key])}`);
  }
  return diffs;
}

function main(argv: string[]): number {
  const [cmd, ...roots] = argv;
  if (cmd === "redact") {
    const i = roots.indexOf("--rules");
    if (i === -1 || !roots[i + 1]) {
      console.error("用法：raclette redact --rules <規則目錄或打包檔> [--html] < 通知.json");
      return 2;
    }
    const m = JSON.parse(readFileSync(0, "utf8"));
    const body = roots.includes("--html") ? htmlToText(m.body) : m.body;
    const msg = { channel: m.channel, sender: m.sender, title: m.title, body, receivedMs: epochMsFromIso(m.received) };
    process.stdout.write(JSON.stringify(toSample(load(roots[i + 1]), msg), null, 2) + "\n");
    return 0;
  }
  if ((cmd !== "dump" && cmd !== "check") || roots.length === 0) {
    console.error("用法：raclette dump|check <根目錄>...｜raclette redact --rules <規則> [--html]");
    return 2;
  }
  if (cmd === "dump") {
    const out: Record<string, unknown> = {};
    for (const root of roots) {
      const rules = load(root);
      out[root] = loadSamples(root).map((s) => ({ file: s.file, name: s.name, explain: explain(rules, s.message) }));
    }
    process.stdout.write(JSON.stringify(out, null, 1) + "\n");
    return 0;
  }
  let failed = 0;
  let total = 0;
  for (const root of roots) {
    const rules = load(root);
    for (const s of loadSamples(root)) {
      total++;
      const diffs = mismatches(parse(rules, s.message), s.expected);
      if (diffs.length) {
        failed++;
        console.log(`✗ ${root}/${s.file}：${s.name}`);
        for (const d of diffs) console.log(`    ${d}`);
      }
    }
  }
  console.log(`${total - failed}/${total} 個樣本通過`);
  return failed ? 1 : 0;
}

process.exitCode = main(process.argv.slice(2));
