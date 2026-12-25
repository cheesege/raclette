// conformance/redact.json：三種語言共用的遮罩案例（固定的數字序列取代亂數）
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { cycleDigits, fakeTail, redact, toSample } from "../dist/index.js";
import { epochMsFromIso, load } from "../dist/node.js";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const data = JSON.parse(readFileSync(join(repo, "conformance/redact.json"), "utf8"));
const rules = load(join(repo, data.rules));

for (const c of data.cases) {
  test(`遮罩：${c.name}`, () => {
    const m = c.message;
    const msg = { channel: m.channel, sender: m.sender, title: m.title, body: m.body, receivedMs: epochMsFromIso(m.received) };
    assert.deepEqual(toSample(rules, msg, cycleDigits(data.digits)), c.output);
  });
}

test("fakeTail", () => assert.deepEqual([1, 2, 4, 5, 8].map(fakeTail), ["4", "34", "1234", "01234", "00001234"]));

test("亂數會改變金額、格式不變", () => {
  const m = { channel: "push", sender: "x", title: "", body: "付款 NT$ 1,350 元", receivedMs: 0 };
  const outs = new Set(Array.from({ length: 20 }, () => redact(m).message.body));
  for (const o of outs) assert.ok(o.startsWith("付款 NT$ ") && o.length === m.body.length, o);
  assert.ok(outs.size > 1);
});
