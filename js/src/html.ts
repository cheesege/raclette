/**
 * 通知信的 HTML → 純文字。規則假設信件內文是用這個方式轉出來的（docs/SPEC.md §4）。
 *
 * 表格的每一列變成一行「| 欄位 | 值 |」，區塊元素換行，script、style、head 整段去掉，
 * 空白照 HTML 的規則合併。和 python/、kotlin/ 的實作逐字對應，測試案例在 conformance/html_to_text.json。
 */

const BLOCK_TAGS = new Set(
  ("address article aside blockquote caption center dd div dl dt fieldset figcaption figure " +
    "footer form h1 h2 h3 h4 h5 h6 header hr li main nav ol p pre section table tbody tfoot thead ul").split(" "),
);
const SKIP_TAGS = new Set(["script", "style", "head", "template"]);

const ENTITIES: Record<string, string> = {
  amp: "&", lt: "<", gt: ">", quot: '"', apos: "'",
  nbsp: " ", ensp: " ", emsp: " ", thinsp: " ",
  zwnj: "‌", zwj: "‍", shy: "­",
  copy: "©", reg: "®", trade: "™", yen: "¥", middot: "·", bull: "•",
  hellip: "…", ndash: "–", mdash: "—", lsquo: "‘", rsquo: "’",
  ldquo: "“", rdquo: "”", laquo: "«", raquo: "»", times: "×", divide: "÷",
};

/** 信件預覽文字常用來填空的看不見的字元，直接刪掉 */
const INVISIBLE = new Set("​‌‍⁠﻿͏­");
/** HTML 的空白（文字節點裡的換行也只是空白） */
const HTML_SPACE = new Set(" \t\n\r\f");

const isAsciiAlnum = (c: string | undefined) => c !== undefined && /^[A-Za-z0-9]$/.test(c);
const isAsciiAlpha = (c: string | undefined) => c !== undefined && /^[A-Za-z]$/.test(c);

export function decodeEntities(s: string): string {
  let out = "";
  let i = 0;
  while (i < s.length) {
    const c = s[i];
    if (c !== "&") {
      out += c;
      i++;
      continue;
    }
    const end = s.indexOf(";", i + 1);
    const decoded = end !== -1 && end < i + 34 ? entity(s.slice(i + 1, end)) : null;
    if (decoded === null) {
      out += c;
      i++;
      continue;
    }
    out += decoded;
    i = end + 1;
  }
  return out;
}

function entity(name: string): string | null {
  if (Object.prototype.hasOwnProperty.call(ENTITIES, name)) return ENTITIES[name];
  if (!name.startsWith("#")) return null;
  let digits = name.slice(1);
  let base = 10;
  if (digits.startsWith("x") || digits.startsWith("X")) {
    digits = digits.slice(1);
    base = 16;
  }
  const valid = base === 16 ? /^[0-9a-fA-F]{1,8}$/ : /^[0-9]{1,8}$/;
  if (!valid.test(digits)) return null;
  const cp = parseInt(digits, base);
  if (cp === 0 || cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff)) return "�";
  return String.fromCodePoint(cp);
}

/** 從 < 後面開始找標籤的結尾 >（跳過引號裡的 >）；找不到回傳 length */
function tagEnd(s: string, from: number): number {
  let quote = "";
  for (let i = from; i < s.length; i++) {
    const c = s[i];
    if (quote) {
      if (c === quote) quote = "";
    } else if (c === '"' || c === "'") {
      quote = c;
    } else if (c === ">") {
      return i;
    }
  }
  return s.length;
}

/** 找 </name（標籤名稱只比 ASCII、不分大小寫） */
function findClose(s: string, name: string, from: number): number {
  let i = from;
  for (;;) {
    const j = s.indexOf("</", i);
    if (j === -1) return -1;
    const k = j + 2;
    const cand = s.slice(k, k + name.length);
    const after = k + name.length;
    if (/^[\x00-\x7f]*$/.test(cand) && cand.toLowerCase() === name && (after >= s.length || !isAsciiAlnum(s[after]))) {
      return j;
    }
    i = k;
  }
}

export function htmlToText(html: string): string {
  let out = "";
  let i = 0;
  const n = html.length;
  let textStart = 0;
  const flushText = (end: number) => {
    if (end > textStart) out += collapse(decodeEntities(html.slice(textStart, end)));
  };
  while (i < n) {
    if (html[i] !== "<") {
      i++;
      continue;
    }
    if (html.startsWith("<!--", i)) {
      flushText(i);
      const end = html.indexOf("-->", i + 4);
      i = end === -1 ? n : end + 3;
      textStart = i;
      continue;
    }
    let j = i + 1;
    const closing = j < n && html[j] === "/";
    if (closing) j++;
    if (j < n && (html[j] === "!" || html[j] === "?")) {
      flushText(i);
      i = tagEnd(html, j) + 1;
      textStart = i;
      continue;
    }
    let k = j;
    while (k < n && isAsciiAlnum(html[k])) k++;
    if (k === j || !isAsciiAlpha(html[j])) {
      i++; // 不是標籤，< 當成文字
      continue;
    }
    const name = html.slice(j, k).toLowerCase();
    flushText(i);
    i = tagEnd(html, k) + 1;
    if (!closing && SKIP_TAGS.has(name)) {
      const close = findClose(html, name, i);
      i = close === -1 ? n : tagEnd(html, close) + 1;
    } else if (name === "br") out += "\n";
    else if (name === "tr") out += closing ? " |" : "\n";
    else if (name === "td" || name === "th") {
      if (!closing) out += " | ";
    } else if (BLOCK_TAGS.has(name)) out += "\n";
    textStart = i;
  }
  flushText(n);
  return finish(out);
}

/** 文字節點：HTML 空白合併成一個空白，看不見的字元刪掉 */
function collapse(text: string): string {
  let out = "";
  let space = false;
  for (const c of text) {
    if (INVISIBLE.has(c)) continue;
    if (HTML_SPACE.has(c)) {
      space = true;
      continue;
    }
    if (space) {
      out += " ";
      space = false;
    }
    out += c;
  }
  if (space) out += " ";
  return out;
}

/** 每行：nbsp 當空白、連續空白合併、去掉頭尾空白；連續三個以上的換行變成兩個；去掉頭尾空行 */
function finish(text: string): string {
  const lines = text.replace(/ /g, " ").split("\n").map((line) => line.replace(/[ \t]+/g, " ").replace(/^ +| +$/g, ""));
  let joined = lines.join("\n");
  while (joined.includes("\n\n\n")) joined = joined.split("\n\n\n").join("\n\n");
  return joined.replace(/^\n+|\n+$/g, "");
}
