/**
 * 遮罩：把一則真實通知改成可以公開的樣本（docs/SPEC.md §5、docs/SAMPLES.md）。
 *
 * 依序套用替換，已經替換過的片段不會再被後面的規則改到。日期、時間、店家不會自動改，請自己看過。
 * 和 python/、kotlin/ 的實作逐字對應，案例在 conformance/redact.json。
 */
import { formatTime, parse, type Message, type Rule } from "./engine.js";

export type Digits = () => number;

const OPEN = "";
const CLOSE = "";
const PROTECTED = /([-]+)/g;

const EMAIL = /[A-Za-z0-9._%+-]+@((?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,})/g;
const MOBILE = /(?<![0-9])09[0-9]{2}([- ]?)[0-9]{3}([- ]?)[0-9]{3}(?![0-9])/g;
const NATIONAL_ID = /(?<![A-Za-z0-9])[A-Z][1289][0-9]{8}(?![0-9])/g;
const OTP = /(驗證碼|認證碼|OTP|動態密碼)([^0-9\n]{0,10})([0-9]{4,8})/g;
const MASKED = /[0-9*＊●•]+(?:-[0-9*＊●•]+)*/g;
const LAST_FOUR = /(末四碼|末4碼|後四碼|後4碼|末四位|尾號)([ \t:：(（]*)([0-9]{4})(?![0-9])/g;
const NUM = String.raw`[0-9][0-9,]*(?:\.[0-9]+)?`;
const AMOUNT_BEFORE = new RegExp(String.raw`(NT\$|US\$|TWD|USD|JPY|新臺幣|新台幣|台幣|日圓|\$)([ \t]*)(` + NUM + ")", "g");
const AMOUNT_AFTER = new RegExp(String.raw`(?<![0-9,.])(` + NUM + String.raw`)([ \t]*元)`, "g");
const GROUPED = /(?<![0-9,.])[0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]+)?(?![0-9])/g;
const LONG_DIGITS = /[0-9]{5,}/g;
const NAME_TITLE = /[一-鿿]{2,3}(?=[ \t]*(?:先生|小姐|女士))/g;
const NAME_FIELD = /(戶名|姓名|收款人|付款人|持卡人)([ \t]*[:：][ \t]*)([一-鿿]{2,4})/g;

const MASK_CHARS = "*＊●•";
export const NOTES = ["日期、時間、店家沒有自動更動，請自己確認是否會透露個人資訊"];

export function randomDigits(): Digits {
  // 瀏覽器、Node 19+ 有 Web Crypto；Apps Script、舊版 Node 沒有就退回 Math.random
  const crypto = (globalThis as { crypto?: { getRandomValues(a: Uint8Array): Uint8Array } }).crypto;
  if (!crypto) return () => Math.floor(Math.random() * 10);
  return () => {
    const buf = new Uint8Array(1);
    for (;;) {
      crypto.getRandomValues(buf);
      if (buf[0] < 250) return buf[0] % 10;
    }
  };
}

/** 測試用：依序重複給 digits 裡的數字 */
export function cycleDigits(digits: string): Digits {
  let i = 0;
  return () => Number(digits[i++ % digits.length]);
}

/** 末段 n 位數字的假值：1234 靠右，前面補 0 */
export function fakeTail(n: number): string {
  return ("0".repeat(Math.max(0, n - 4)) + "1234").slice(-n);
}

class Redactor {
  saved: string[] = [];
  counts = new Map<string, number>();
  constructor(private digits: Digits) {}

  /** 替換好的片段先換成看不見的佔位字元，後面的規則就不會再改到它 */
  keep(text: string, kind: string): string {
    this.counts.set(kind, (this.counts.get(kind) ?? 0) + 1);
    this.saved.push(text);
    const idx = [...String(this.saved.length - 1)].map((d) => String.fromCharCode(0xe010 + Number(d))).join("");
    return OPEN + idx + CLOSE;
  }

  restore(text: string): string {
    return text.replace(PROTECTED, (_, idx: string) => this.saved[Number([...idx].map((c) => c.charCodeAt(0) - 0xe010).join(""))]);
  }

  randomNumber(n: string): string {
    let first = true;
    return [...n].map((c) => {
      if (c < "0" || c > "9") return c;
      const d = this.digits();
      const out = first ? (d % 9) + 1 : d;
      first = false;
      return String(out);
    }).join("");
  }

  masked(token: string): string {
    if (![...token].some((c) => MASK_CHARS.includes(c)) || !/[0-9]/.test(token)) return token;
    const groups = token.match(/[0-9]+|[^0-9]+/g) as string[];
    let lastDigits = -1;
    groups.forEach((g, i) => { if (/[0-9]/.test(g[0])) lastDigits = i; });
    const out = groups.map((g, i) => {
      if (!/[0-9]/.test(g[0])) return g;
      if (i === lastDigits && i === groups.length - 1) return fakeTail(g.length);
      return "0".repeat(g.length);
    });
    return this.keep(out.join(""), "account");
  }

  text(input: string, senderDomain: string | null): string {
    let t = input;
    t = t.replace(EMAIL, (all, domain: string) => (senderDomain && domain.toLowerCase() === senderDomain ? all : this.keep("someone@example.com", "email")));
    t = t.replace(MOBILE, (_, a: string, b: string) => this.keep(`0900${a}000${b}000`, "phone"));
    t = t.replace(NATIONAL_ID, () => this.keep("A000000000", "national_id"));
    t = t.replace(OTP, (_, a: string, b: string, code: string) => a + b + this.keep("0".repeat(code.length), "otp"));
    t = t.replace(MASKED, (token: string) => this.masked(token));
    t = t.replace(LAST_FOUR, (_, a: string, b: string) => a + b + this.keep("1234", "card4"));
    t = t.replace(AMOUNT_BEFORE, (_, a: string, b: string, n: string) => a + b + this.keep(this.randomNumber(n), "amount"));
    t = t.replace(AMOUNT_AFTER, (_, n: string, yuan: string) => this.keep(this.randomNumber(n), "amount") + yuan);
    t = t.replace(GROUPED, (n: string) => this.keep(this.randomNumber(n), "amount"));
    t = t.replace(LONG_DIGITS, (n: string) => this.keep(fakeTail(n.length), "account"));
    t = t.replace(NAME_TITLE, () => this.keep("○○○", "name"));
    t = t.replace(NAME_FIELD, (_, a: string, b: string) => a + b + this.keep("○○○", "name"));
    return t;
  }
}

export interface Redacted {
  message: Message;
  replaced: Record<string, number>;
}

/** 回傳遮罩後的通知，以及每一類替換了幾處 */
export function redact(m: Message, digits: Digits = randomDigits()): Redacted {
  const r = new Redactor(digits);
  const at = m.sender.lastIndexOf("@");
  const domain = m.channel === "email" && at !== -1 ? m.sender.slice(at + 1).toLowerCase() : null;
  const title = r.text(m.title, domain);
  const body = r.text(m.body, domain);
  const replaced: Record<string, number> = {};
  for (const k of [...r.counts.keys()].sort()) replaced[k] = r.counts.get(k) as number;
  return { message: { ...m, title: r.restore(title), body: r.restore(body) }, replaced };
}

const EXPECTED_KEYS = ["rule", "type", "amount", "currency", "merchant", "card4", "time"] as const;
const OPTIONAL_KEYS = ["instrument", "reversal", "balance", "original_amount", "original_currency", "category"] as const;

export interface SampleDraft {
  sample: {
    name: string;
    observed: string;
    message: { channel: string; sender: string; title: string; body: string; received: string };
    expected: Record<string, unknown> | null;
  };
  replaced: Record<string, number>;
  notes: string[];
}

/** 遮罩後做成一筆 samples.json 的樣本；expected 用目前的規則預填，沒命中就是 null */
export function toSample(rules: Rule[], m: Message, digits: Digits = randomDigits()): SampleDraft {
  const { message: red, replaced } = redact(m, digits);
  const got = parse(rules, red) as Record<string, unknown> | null;
  let expected: Record<string, unknown> | null = null;
  if (got) {
    expected = {};
    for (const k of EXPECTED_KEYS) expected[k] = got[k];
    for (const k of OPTIONAL_KEYS) if (got[k] !== null) expected[k] = got[k];
  }
  return {
    sample: {
      name: "（請填寫：哪一家、什麼通知、有什麼特別的地方）",
      observed: formatTime(m.receivedMs).slice(0, 7),
      message: { channel: red.channel, sender: red.sender, title: red.title, body: red.body, received: formatTime(red.receivedMs) },
      expected,
    },
    replaced,
    notes: [...NOTES],
  };
}
