// ReDoS 壓力測試，產生輸入的方式和 tools/redos_check.py 一模一樣（docs/SPEC.md §6）。
// V8 的 regex 不能中途中斷，所以放到 worker 裡跑，超過時間就把 worker 砍掉。
import { test } from "node:test";
import assert from "node:assert/strict";
import { Worker } from "node:worker_threads";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { load } from "../dist/node.js";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const BUDGET_MS = 100;
const HARD_LIMIT_MS = 5000;

const worker = `
const { parentPort, workerData } = require("node:worker_threads");
const REPEAT = 10000;
const UNITS = ["1", " ", "|", "a", "1,", "\\n", "*", "：", "$", "新臺幣", "日", "。", "/", "1 ", "| "];
const META = new Set("\\\\^$.|?*+()[]{}");
function literals(source) {
  const out = []; let cur = "";
  for (let i = 0; i < source.length; i++) {
    const c = source[i];
    if (c === "\\\\" && i + 1 < source.length) {
      const next = source[++i];
      if (META.has(next) || "/-".includes(next)) cur += next; else { out.push(cur); cur = ""; }
      continue;
    }
    if (META.has(c)) { out.push(cur); cur = ""; } else cur += c;
  }
  out.push(cur);
  return [...new Set(out.filter(Boolean))].sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
}
const { raw, source, flags } = workerData;
const re = new RegExp(source, flags);
let worst = 0;
for (const prefix of ["", ...literals(raw)]) for (const unit of UNITS) {
  const text = prefix + unit.repeat(REPEAT) + "\\u0000";
  const start = performance.now();
  re.exec(text);
  worst = Math.max(worst, performance.now() - start);
}
parentPort.postMessage(worst);
`;

function worstMs(raw, regex) {
  return new Promise((resolve) => {
    const w = new Worker(worker, { eval: true, workerData: { raw, source: regex.source, flags: regex.flags } });
    const timer = setTimeout(() => { w.terminate(); resolve(Infinity); }, HARD_LIMIT_MS);
    w.on("message", (ms) => { clearTimeout(timer); w.terminate(); resolve(ms); });
  });
}

test("每個 regex 在 V8 上都夠快", async () => {
  const slow = [];
  for (const root of ["rules", "conformance"]) {
    for (const rule of load(join(repo, root))) {
      const all = [["sender", rule.senderSource, rule.sender]];
      if (rule.title) all.push(["title", null, rule.title]);
      rule.patterns.forEach(([re], i) => all.push([`pattern[${i}]`, null, re]));
      for (const [where, raw, re] of all) {
        // 字面字串從規則檔原本的 regex 抽（和 Python、Kotlin 一樣），轉換過的 source 只拿來執行
        const original = raw ?? rawSource(rule, where);
        await worstMs(original, re); // 暖身
        const ms = await worstMs(original, re);
        if (ms > BUDGET_MS) slow.push(`${rule.id} ${where}：${ms === Infinity ? "超過時間" : ms.toFixed(0) + " ms"}`);
      }
    }
  }
  assert.deepEqual(slow, []);
});

function rawSource(rule, where) {
  if (where === "title") return rule.titleSource;
  return rule.patternSources[Number(where.slice(8, -1))];
}
