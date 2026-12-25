import { test } from "node:test";
import assert from "node:assert/strict";
import {
  MAX_INPUT_CHARS, RuleError, canonicalNumber, dedupKey, decodeEntities, explain, gmailQuery, loads,
  normalizeCurrency, parse, parseAmount, parseDateTime, pushPackages, recognize, sameTransaction, toAsciiRegex, truncate,
} from "../dist/index.js";

const doc = (...rules) => JSON.stringify({ schema_version: 1, provider: { id: "x", name: "X" }, rules });
const rule = (kw = {}) => ({
  id: "x_push", name: "x", channel: "push", match: { package: "^com\\.x$" },
  patterns: [{ regex: "付款\\s*([\\d,]+)", fields: ["amount"] }], type: "expense", ...kw,
});
const push = (body, title = "", ms = 1_700_000_000_000) => ({ channel: "push", sender: "com.x", title, body, receivedMs: ms });
const rejects = (json, msg) => assert.throws(() => loads(json), (e) => e instanceof RuleError && e.message.includes(msg));

test("群組數要和 fields 一樣", () => rejects(doc(rule({ patterns: [{ regex: "(\\d+)", fields: ["amount", "card4"] }] })), "群組數"));
test("不認得的欄位", () => rejects(doc(rule({ patterns: [{ regex: "(\\d+)", fields: ["amount_twd"] }] })), "不認得的欄位"));
test("要有 amount", () => rejects(doc(rule({ patterns: [{ regex: "(\\d{4})", fields: ["card4"] }] })), "amount"));
test("schema_version", () => rejects(JSON.stringify({ schema_version: 99, provider: { id: "x", name: "x" }, rules: [] }), "schema_version"));
test("id 重複", () => rejects(doc(rule(), rule()), "重複"));
test("不認得的 instrument", () => rejects(doc(rule({ instrument: "cash" })), "instrument"));

test("Parmesan 舊格式", () => {
  const got = parse(loads(JSON.stringify({ version: 1, rules: [rule()] })), push("付款 1,200"));
  assert.deepEqual([got.rule, got.provider, got.amount], ["x_push", null, "1200"]);
});

test("打包檔", () => {
  const bundle = JSON.stringify({ schema_version: 1, version: "0", providers: [JSON.parse(doc(rule()))] });
  assert.deepEqual(loads(bundle).map((r) => r.id), ["x_push"]);
});

test("輸入截斷（以 code point 計）", () => {
  const rules = loads(doc(rule()));
  const body = "x".repeat(MAX_INPUT_CHARS) + "付款 100";
  assert.equal(parse(rules, push(body)), null);
  assert.notEqual(parse(rules, push(body), MAX_INPUT_CHARS + 20), null);
  assert.equal(truncate("🧀🧀🧀", 2), "🧀🧀");
});

test("台灣時間", () => {
  const r = rule({ patterns: [{ regex: "付款\\s*([\\d,]+)", fields: ["amount"] }, { regex: "(\\d{4}/\\d\\d/\\d\\d \\d\\d:\\d\\d)", fields: ["datetime"] }] });
  const got = parse(loads(doc(r)), push("2026/11/03 12:00 付款 100"));
  assert.equal(got.time, "2026-11-03T12:00:00+08:00");
  assert.equal(got.time_ms, 1793678400000);
  assert.deepEqual([got.time_source, got.time_precision], ["message", "minute"]);
  assert.equal(parseDateTime("0000/01/01"), null);
  assert.equal(parseDateTime("2025/02/29"), null);
  assert.notEqual(parseDateTime("2024/02/29"), null);
});

test("寄件者不分大小寫、標題分大小寫", () => {
  const rules = loads(doc(rule({ match: { package: "^com\\.x$", title: "Pay" } })));
  assert.notEqual(parse(rules, { channel: "push", sender: "COM.X", title: "Pay", body: "付款 1", receivedMs: 0 }), null);
  assert.equal(parse(rules, { channel: "push", sender: "com.x", title: "pay", body: "付款 1", receivedMs: 0 }), null);
});

test("\\d、\\s 是 ASCII 語意；. 和 $ 和 Python 一樣", () => {
  const rules = loads(doc(rule()));
  assert.equal(parse(rules, push("付款 １００")), null);
  assert.equal(parse(rules, push("付款\u3000100")), null);
  assert.ok(new RegExp(toAsciiRegex("a.c")).test("a\rc"));
  assert.ok(!new RegExp(toAsciiRegex("a.c")).test("a\nc"));
  assert.ok(new RegExp(toAsciiRegex("a$")).test("a\n"));
  assert.ok(!new RegExp(toAsciiRegex("a$")).test("a\nb"));
  assert.throws(() => toAsciiRegex("[\\S]"), RuleError);
});

test("金額", () => {
  const cases = { "1,280": "1280", "12.99": "12.99", "1，000": "1000", "0": null, "1_000": null, "１２": null, "1e3": null, "": null, "007": "7", "00.50": "0.50", "1.": null, ".5": null };
  for (const [raw, want] of Object.entries(cases)) assert.equal(parseAmount(raw), want, raw);
  assert.equal(canonicalNumber("000"), "0");
  assert.equal(canonicalNumber("-1"), null);
});

test("幣別", () => {
  const cases = { "NT$": "TWD", "新臺幣": "TWD", usd: "USD", eur: "EUR", "円": "JPY", $: null, "": null, EURO: null };
  for (const [raw, want] of Object.entries(cases)) assert.equal(normalizeCurrency(raw), want, raw);
});

test("gmailQuery、pushPackages", () => {
  const email = rule({ id: "x_mail", channel: "email", match: { from: "x\\.example" }, gmail_query: "from:x.example" });
  const rules = loads(doc(rule(), email));
  assert.equal(gmailQuery(rules), "(from:x.example)");
  assert.deepEqual(pushPackages(rules), ["^com\\.x$"]);
});

test("recognize、explain", () => {
  const rules = loads(doc(rule({ match: { package: "^com\\.x$", title: "付款" } })));
  const m = push("您有一筆新訊息", "公告");
  assert.equal(parse(rules, m), null);
  assert.equal(recognize(rules, m), "x");
  assert.equal(recognize(rules, { channel: "push", sender: "com.other", title: "", body: "", receivedMs: 0 }), null);
  assert.deepEqual(explain(rules, m), {
    recognized: "x",
    rules: [{ rule: "x_push", title_matched: false, patterns: [{ matched: false, groups: {} }], amount: null, selected: false }],
    result: null,
  });
  assert.equal(explain(rules, push("付款 1,200", "付款")).result.amount, "1200");
});

test("去重", () => {
  const p = (kw = {}) => ({ rule: "x_push", provider: "x", type: "expense", amount: "210", currency: "TWD", merchant: "", card4: null, time: "", time_ms: 1_793_000_000_000, time_source: "message", time_precision: "minute", instrument: null, reversal: null, balance: null, original_amount: null, original_currency: null, category: null, ...kw });
  const a = p();
  assert.equal(dedupKey(a), "x|expense|TWD|210");
  assert.equal(dedupKey(p({ amount: "210.00" })), dedupKey(a));
  assert.ok(sameTransaction(a, p({ card4: "1234", time_ms: a.time_ms + 29 * 60_000 })));
  assert.ok(!sameTransaction(a, p({ time_ms: a.time_ms + 31 * 60_000 })));
  assert.ok(!sameTransaction(p({ card4: "1234" }), p({ card4: "5678" })));
  assert.ok(!sameTransaction(a, p({ amount: "211" })));
  assert.ok(!sameTransaction(a, p({ type: "transfer" })));
  assert.ok(!sameTransaction(a, p({ reversal: "refund" })));
  const noon = 1_793_678_400_000;
  const day = p({ time_ms: noon, time_precision: "day" });
  assert.ok(sameTransaction(day, p({ time_ms: noon + 9 * 3_600_000 })));
  assert.ok(!sameTransaction(day, p({ time_ms: noon + 12 * 3_600_000 })));
});

test("實體長度上限", () => {
  const long = "&" + "a".repeat(40) + ";";
  assert.equal(decodeEntities(long), long);
});
