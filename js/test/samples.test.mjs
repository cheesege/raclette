// rules/ 和 conformance/ 底下每個樣本都要和 expected 一樣；HTML → 文字的共用案例
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { htmlToText } from "../dist/index.js";
import { load, loadSamples } from "../dist/node.js";

const repo = join(dirname(fileURLToPath(import.meta.url)), "..", "..");

test("所有樣本和 expected 一樣", () => {
  const out = execFileSync(process.execPath, [join(repo, "js/dist/cli.js"), "check", "rules", "conformance"], { cwd: repo, encoding: "utf8" });
  assert.match(out, /(\d+)\/\1 個樣本通過/);
});

test("每條規則都有命中的樣本", () => {
  for (const root of ["rules", "conformance"]) {
    const rules = load(join(repo, root));
    const hit = new Set(loadSamples(join(repo, root)).filter((s) => s.expected).map((s) => s.expected.rule));
    assert.deepEqual(rules.map((r) => r.id).filter((id) => !hit.has(id)), []);
  }
});

test("HTML → 文字", () => {
  const { cases } = JSON.parse(readFileSync(join(repo, "conformance/html_to_text.json"), "utf8"));
  for (const c of cases) assert.equal(htmlToText(c.html), c.text, c.name);
});
