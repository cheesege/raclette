/** Node.js 專用：從目錄或檔案載入規則、讀樣本（瀏覽器和 Apps Script 請用 loads()／fromJson()） */
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative, sep } from "node:path";
import { checkUnique, loads, type Message, type Rule } from "./engine.js";

function walk(dir: string, name: string): string[] {
  const out: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const p = join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walk(p, name));
    else if (entry.name === name) out.push(p);
  }
  return out;
}

/** root 底下所有叫 name 的檔案，依相對路徑排序（和 Python、Kotlin 一樣） */
export function filesNamed(root: string, name: string): string[] {
  const rel = (f: string) => relative(root, f).split(sep).join("/");
  return walk(root, name).sort((a, b) => (rel(a) < rel(b) ? -1 : rel(a) > rel(b) ? 1 : 0));
}

/** 載入一個規則檔、打包檔，或一個目錄底下所有的 rules.json（依路徑排序） */
export function load(path: string): Rule[] {
  if (!statSync(path).isDirectory()) return loads(readFileSync(path, "utf8"), path);
  const rules = filesNamed(path, "rules.json").flatMap((f) => loads(readFileSync(f, "utf8"), f));
  checkUnique(rules);
  return rules;
}

export interface Sample {
  file: string;
  name: string;
  message: Message;
  expected: Record<string, unknown> | null;
}

/** ISO 8601，一定要有時區（+08:00） */
export function epochMsFromIso(iso: string): number {
  if (!/(Z|[+-]\d{2}:\d{2})$/.test(iso)) throw new Error(`時間要帶時區：${iso}`);
  return Date.parse(iso);
}

export function loadSamples(root: string): Sample[] {
  return filesNamed(root, "samples.json").flatMap((f) => {
    const file = relative(root, f).split(sep).join("/");
    const data = JSON.parse(readFileSync(f, "utf8")) as { samples: Array<Record<string, any>> };
    return data.samples.map((s) => ({
      file,
      name: s.name as string,
      message: {
        channel: s.message.channel,
        sender: s.message.sender,
        title: s.message.title,
        body: s.message.body,
        receivedMs: epochMsFromIso(s.message.received),
      },
      expected: s.expected ?? null,
    }));
  });
}
