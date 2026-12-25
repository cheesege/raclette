/**
 * 通知 → 交易資訊的解析引擎。行為定義在 docs/SPEC.md，和 python/、kotlin/ 的實作逐字對應。
 *
 * regex 只用一般的 ( ) 群組，`fields` 列出每個群組對應的欄位；pattern 依序套用在「標題＋換行＋內文」上，
 * 同一個欄位以先找到的為準。JavaScript 的 \s、.、$ 和 Python／Java 不一樣，載入時先轉成相同的意義（toAsciiRegex）。
 */

export const SCHEMA_VERSION = 1;
export const DEFAULT_CURRENCY = "TWD";
/** 標題＋換行＋內文最多幾個字元（code point），超過的部分不看 */
export const MAX_INPUT_CHARS = 16384;
/** 台灣從 1980 年起都是 UTC+8、沒有夏令時間 */
const OFFSET_MS = 8 * 3600 * 1000;

export const FIELDS: ReadonlySet<string> = new Set([
  "amount", "currency", "merchant", "card4", "datetime", "month", "day", "hour", "minute",
  "balance", "original_amount", "original_currency",
]);
export const TYPES: ReadonlySet<string> = new Set(["expense", "income", "transfer"]);
export const INSTRUMENTS: ReadonlySet<string> = new Set(["credit_card", "debit_card", "account", "e_wallet"]);
export const REVERSALS: ReadonlySet<string> = new Set(["refund", "cancellation"]);

/** 通知裡常見的幣別寫法 → ISO 4217 */
const CURRENCY_ALIASES: Record<string, string> = {
  "NT$": "TWD", NTD: "TWD", TWD: "TWD", "新臺幣": "TWD", "新台幣": "TWD", "台幣": "TWD", "臺幣": "TWD", "元": "TWD",
  "US$": "USD", USD: "USD", "美元": "USD",
  JPY: "JPY", "日圓": "JPY", "日幣": "JPY", "円": "JPY",
};

/** 擷取到的值去掉兩端的這些字元（Unicode White_Space）；各語言內建的 trim 範圍不一樣，所以明確列出 */
const WHITESPACE = new Set(
  "\t\n\u000b\u000c\r \u0085         " +
    "        　",
);

const ASCII_SPACE = "\\t\\n\\v\\f\\r ";
const DATE = toAsciiRegex(String.raw`(\d{2,4})[/\-.年](\d{1,2})[/\-.月](\d{1,2})日?(?:\s*(\d{1,2}):(\d{2})(?::(\d{2}))?)?`);
const NUMBER = /^([0-9]+)(\.[0-9]+)?$/;
const DIGITS = /^[0-9]+$/;
const ISO_CURRENCY = /^[A-Z]{3}$/;

export class RuleError extends Error {}

export interface Message {
  /** email | push */
  channel: string;
  /** email：寄件者地址；push：App 套件名稱 */
  sender: string;
  /** email：主旨；push：通知標題 */
  title: string;
  /** email 是 HTML 的話先用 htmlToText() 轉成文字 */
  body: string;
  receivedMs: number;
}

export interface Provider {
  id: string;
  name: string;
  nameEn: string | null;
}

export interface Rule {
  id: string;
  name: string;
  channel: string;
  sender: RegExp;
  title: RegExp | null;
  patterns: Array<[RegExp, string[]]>;
  provider: Provider | null;
  type: string;
  currency: string;
  /** 通知裡抓不到店家時用的文字（例如「帳戶轉出」） */
  merchant: string;
  instrument: string | null;
  reversal: string | null;
  /** 建議分類；使用端可以忽略 */
  category: string | null;
  /** 只有 email 規則用：Gmail 搜尋條件 */
  gmailQuery: string | null;
  /** 規則檔裡原本的 regex（RegExp.source 是轉換過的） */
  senderSource: string;
  titleSource: string | null;
  patternSources: string[];
}

export interface Parsed {
  rule: string;
  provider: string | null;
  type: string;
  /** 十進位字串（canonicalNumber） */
  amount: string;
  currency: string;
  merchant: string;
  card4: string | null;
  time: string;
  time_ms: number;
  /** message：時間是從通知裡解析出來的；received：通知裡沒有，用收到的時間 */
  time_source: "message" | "received";
  /** second | minute | day：通知裡的時間精確到哪裡（received 算 second） */
  time_precision: "second" | "minute" | "day";
  instrument: string | null;
  reversal: string | null;
  balance: string | null;
  original_amount: string | null;
  original_currency: string | null;
  category: string | null;
}

export interface PatternTrace {
  matched: boolean;
  groups: Record<string, string | null>;
}

export interface RuleTrace {
  rule: string;
  title_matched: boolean;
  patterns: PatternTrace[];
  amount: string | null;
  selected: boolean;
}

export interface Explanation {
  recognized: string | null;
  rules: RuleTrace[];
  result: Parsed | null;
}

// ---------- regex ----------

/**
 * 把規則的 regex（Python／Java 的可攜子集）轉成 JavaScript 意義相同的寫法：
 * \s → ASCII 空白，. → 換行以外的字元，$ → 結尾或結尾的換行前面。
 */
export function toAsciiRegex(source: string): string {
  let out = "";
  let inClass = false;
  for (let i = 0; i < source.length; i++) {
    const c = source[i];
    if (c === "\\" && i + 1 < source.length) {
      const next = source[i + 1];
      i++;
      if (next === "s") out += inClass ? ASCII_SPACE : `[${ASCII_SPACE}]`;
      else if (next === "S") {
        if (inClass) throw new RuleError(`字元類別裡不能用 \\S：${source}`);
        out += `[^${ASCII_SPACE}]`;
      } else out += c + next;
      continue;
    }
    if (inClass) {
      if (c === "]") inClass = false;
      out += c;
      continue;
    }
    if (c === "[") {
      inClass = true;
      out += c;
      if (source[i + 1] === "^") out += source[++i];
      if (source[i + 1] === "]") throw new RuleError(`字元類別開頭的 ] 要跳脫：${source}`);
      continue;
    }
    if (c === ".") out += "[^\\n]";
    else if (c === "$") out += "(?=\\n?(?![\\s\\S]))";
    else out += c;
  }
  return out;
}

function compile(source: string, flags: string, where: string): RegExp {
  try {
    return new RegExp(toAsciiRegex(source), flags);
  } catch (e) {
    throw new RuleError(`${where}：regex 有誤（${(e as Error).message}）：${source}`);
  }
}

function groupCount(re: RegExp): number {
  return (new RegExp(re.source + "|").exec("") as RegExpExecArray).length - 1;
}

// ---------- 載入 ----------

type Json = Record<string, unknown>;

function isObject(v: unknown): v is Json {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}

function str(o: Json, key: string, where: string): string {
  const v = o[key];
  if (typeof v !== "string") throw new RuleError(`${where}：缺少 ${key}`);
  return v;
}

function optStr(o: Json, key: string): string | null {
  const v = o[key];
  return typeof v === "string" ? v : null;
}

function array(o: Json, key: string, where: string): unknown[] {
  const v = o[key];
  if (!Array.isArray(v)) throw new RuleError(`${where}：缺少 ${key} 或不是陣列`);
  return v;
}

function obj(v: unknown, where: string): Json {
  if (!isObject(v)) throw new RuleError(`${where}：要是物件`);
  return v;
}

/** 從字串載入一個規則檔、打包檔，或 Parmesan 的舊格式 */
export function loads(text: string, source = "<string>"): Rule[] {
  let data: unknown;
  try {
    data = JSON.parse(text);
  } catch (e) {
    throw new RuleError(`${source}：JSON 格式錯誤（${(e as Error).message}）`);
  }
  return fromJson(data, source);
}

/** 已經 JSON.parse 過的規則檔、打包檔 */
export function fromJson(data: unknown, source = "<json>"): Rule[] {
  if (!isObject(data)) throw new RuleError(`${source}：最外層要是物件`);
  let rules: Rule[];
  if ("providers" in data) {
    checkVersion(data, source);
    rules = array(data, "providers", source).flatMap((d) => documentRules(obj(d, source), source));
  } else if ("schema_version" in data) {
    rules = documentRules(data, source);
  } else if (data.version === 1) {
    rules = array(data, "rules", source).map((r) => rule(obj(r, source), null, source));
  } else {
    throw new RuleError(`${source}：缺少 schema_version`);
  }
  checkUnique(rules);
  return rules;
}

function checkVersion(data: Json, source: string): void {
  if (data.schema_version !== SCHEMA_VERSION) {
    throw new RuleError(`${source}：不支援的 schema_version ${JSON.stringify(data.schema_version)}`);
  }
}

function documentRules(data: Json, source: string): Rule[] {
  checkVersion(data, source);
  const p = obj(data.provider, `${source}：provider`);
  const provider: Provider = { id: str(p, "id", source), name: str(p, "name", source), nameEn: optStr(p, "name_en") };
  return array(data, "rules", source).map((r) => rule(obj(r, source), provider, source));
}

export function checkUnique(rules: Rule[]): void {
  const seen = new Set<string>();
  for (const r of rules) {
    if (seen.has(r.id)) throw new RuleError(`規則 id 重複：${r.id}`);
    seen.add(r.id);
  }
}

function rule(r: Json, provider: Provider | null, source: string): Rule {
  const id = str(r, "id", source);
  const where = `${source} 規則 ${id}`;
  const channel = str(r, "channel", where);
  if (channel !== "email" && channel !== "push") throw new RuleError(`${where}：channel 要是 email 或 push`);
  const type = optStr(r, "type") ?? "expense";
  if (!TYPES.has(type)) throw new RuleError(`${where}：不認得的 type ${type}`);
  for (const [key, allowed] of [["instrument", INSTRUMENTS], ["reversal", REVERSALS]] as const) {
    const v = optStr(r, key);
    if (v !== null && !allowed.has(v)) throw new RuleError(`${where}：不認得的 ${key} ${v}`);
  }
  const patternSources: string[] = [];
  const patterns = array(r, "patterns", where).map((p): [RegExp, string[]] => {
    const o = obj(p, where);
    patternSources.push(str(o, "regex", where));
    const regex = compile(str(o, "regex", where), "", where);
    const fields = array(o, "fields", where).map((f) => {
      if (typeof f !== "string") throw new RuleError(`${where}：fields 要是字串`);
      return f;
    });
    const unknown = fields.filter((f) => !FIELDS.has(f));
    if (unknown.length) throw new RuleError(`${where}：不認得的欄位 ${JSON.stringify(unknown.sort())}`);
    const groups = groupCount(regex);
    if (groups !== fields.length) throw new RuleError(`${where}：群組數（${groups}）和 fields（${fields.length}）對不上`);
    return [regex, fields];
  });
  if (!patterns.some(([, f]) => f.includes("amount"))) throw new RuleError(`${where}：沒有任何 pattern 抓 amount`);
  const match = obj(r.match, `${where}：match`);
  const senderKey = channel === "email" ? "from" : "package";
  const sender = optStr(match, senderKey);
  if (!sender) throw new RuleError(`${where}：match 缺少 ${senderKey}`);
  const title = optStr(match, channel === "email" ? "subject" : "title");
  return {
    id,
    name: str(r, "name", where),
    channel,
    // JavaScript 的 i 對非 ASCII 字母也不分大小寫；寄件者幾乎都是 ASCII，差別可以忽略
    sender: compile(sender, "i", where),
    title: title ? compile(title, "", where) : null,
    patterns,
    provider,
    type,
    currency: optStr(r, "currency") ?? DEFAULT_CURRENCY,
    merchant: optStr(r, "merchant") ?? "",
    instrument: optStr(r, "instrument"),
    reversal: optStr(r, "reversal"),
    category: optStr(r, "category"),
    gmailQuery: optStr(r, "gmail_query"),
    senderSource: sender,
    titleSource: title,
    patternSources,
  };
}

/** 所有 email 規則的 Gmail 搜尋條件合起來（OR） */
export function gmailQuery(rules: Rule[]): string {
  return rules.filter((r) => r.channel === "email" && r.gmailQuery).map((r) => `(${r.gmailQuery})`).join(" OR ");
}

/** 推播規則的套件名稱 regex（規則檔裡的寫法） */
export function pushPackages(rules: Rule[]): string[] {
  return [...new Set(rules.filter((r) => r.channel === "push").map((r) => r.senderSource))].sort(compareCodePoints);
}

function compareCodePoints(a: string, b: string): number {
  // 和 Python、Kotlin 的字串排序一樣（BMP 以內 UTF-16 順序等於 code point 順序）
  return a < b ? -1 : a > b ? 1 : 0;
}

// ---------- 解析 ----------

function senderMatches(rule: Rule, m: Message): boolean {
  return m.channel === rule.channel && rule.sender.test(m.sender);
}

function titleMatches(rule: Rule, m: Message): boolean {
  return rule.title === null || rule.title.test(m.title);
}

export function matches(rule: Rule, m: Message): boolean {
  return senderMatches(rule, m) && titleMatches(rule, m);
}

/** 以 code point 計算長度（和 Python 的字串一樣），不切開代理對 */
export function truncate(text: string, max: number): string {
  let count = 0;
  for (let i = 0; i < text.length; i++) {
    if (count === max) return text.slice(0, i);
    const c = text.charCodeAt(i);
    if (c >= 0xd800 && c <= 0xdbff && i + 1 < text.length) {
      const d = text.charCodeAt(i + 1);
      if (d >= 0xdc00 && d <= 0xdfff) i++;
    }
    count++;
  }
  return text;
}

export function trimWhitespace(s: string): string {
  let a = 0;
  let b = s.length;
  while (a < b && WHITESPACE.has(s[a])) a++;
  while (b > a && WHITESPACE.has(s[b - 1])) b--;
  return s.slice(a, b);
}

function capture(rule: Rule, text: string): [Map<string, string>, PatternTrace[]] {
  const found = new Map<string, string>();
  const trace: PatternTrace[] = [];
  for (const [regex, fields] of rule.patterns) {
    const hit = regex.exec(text);
    const groups: Record<string, string | null> = {};
    if (hit) {
      fields.forEach((name, i) => {
        const raw = hit[i + 1];
        const v = raw === undefined ? null : trimWhitespace(raw);
        groups[name] = v;
        if (v !== null && !found.has(name)) found.set(name, v);
      });
    }
    trace.push({ matched: hit !== null, groups });
  }
  return [found, trace];
}

function result(rule: Rule, found: Map<string, string>, receivedMs: number): Parsed | null {
  const amount = parseAmount(found.get("amount"));
  if (amount === null) return null;
  const hit = parseDateTime(found.get("datetime")) ?? dateTimeFromParts(found, receivedMs);
  const timeMs = hit ? hit[0] : receivedMs;
  return {
    rule: rule.id,
    provider: rule.provider ? rule.provider.id : null,
    type: rule.type,
    amount,
    currency: normalizeCurrency(found.get("currency")) ?? rule.currency,
    merchant: found.get("merchant") || rule.merchant,
    card4: found.get("card4") ?? null,
    time: formatTime(timeMs),
    time_ms: timeMs,
    time_source: hit ? "message" : "received",
    time_precision: hit ? hit[1] : "second",
    instrument: rule.instrument,
    reversal: rule.reversal,
    balance: canonicalNumber(found.get("balance")),
    original_amount: parseAmount(found.get("original_amount")),
    original_currency: normalizeCurrency(found.get("original_currency")),
    category: rule.category,
  };
}

/** 第一條對得上而且抓得到金額的規則；都對不上回傳 null */
export function parse(rules: Rule[], m: Message, maxInputChars = MAX_INPUT_CHARS): Parsed | null {
  const text = truncate(`${m.title}\n${m.body}`, maxInputChars);
  for (const r of rules) {
    if (!matches(r, m)) continue;
    const got = result(r, capture(r, text)[0], m.receivedMs);
    if (got) return got;
  }
  return null;
}

/**
 * 寄件者對得上哪個提供者（不看標題和內文）。parse() 沒結果但這裡有，
 * 表示「應該是某家的通知，但規則抓不到」：可以提示使用者貢獻樣本。
 */
export function recognize(rules: Rule[], m: Message): string | null {
  const r = rules.find((x) => senderMatches(x, m));
  return r ? (r.provider ? r.provider.id : r.id) : null;
}

/** 除錯用：每條寄件者對得上的規則，標題、每個 pattern 有沒有命中、抓到什麼 */
export function explain(rules: Rule[], m: Message, maxInputChars = MAX_INPUT_CHARS): Explanation {
  const text = truncate(`${m.title}\n${m.body}`, maxInputChars);
  let picked: Parsed | null = null;
  const traces: RuleTrace[] = [];
  for (const r of rules) {
    if (!senderMatches(r, m)) continue;
    const [found, patterns] = capture(r, text);
    const titleOk = titleMatches(r, m);
    const got = titleOk ? result(r, found, m.receivedMs) : null;
    const selected = picked === null && got !== null;
    if (selected) picked = got;
    traces.push({ rule: r.id, title_matched: titleOk, patterns, amount: got ? got.amount : null, selected });
  }
  return { recognized: recognize(rules, m), rules: traces, result: picked };
}

/** 去掉千分位後必須是「數字[.數字]」；整數部分去掉多餘的前導 0，小數部分照原樣 */
export function canonicalNumber(value: string | null | undefined): string | null {
  if (!value) return null;
  const hit = NUMBER.exec(value.replace(/[,，]/g, ""));
  if (!hit) return null;
  return (hit[1].replace(/^0+/, "") || "0") + (hit[2] ?? "");
}

/** canonicalNumber，而且大於 0 */
export function parseAmount(value: string | null | undefined): string | null {
  const n = canonicalNumber(value);
  return n !== null && /[1-9]/.test(n) ? n : null;
}

export function normalizeCurrency(value: string | null | undefined): string | null {
  if (!value) return null;
  const v = trimWhitespace(value);
  if (!v) return null;
  const up = v.toUpperCase();
  return CURRENCY_ALIASES[v] ?? CURRENCY_ALIASES[up] ?? (ISO_CURRENCY.test(up) ? up : null);
}

/**
 * YYYY/MM/DD[ HH:MM[:SS]]（也接受 - . 年月日）；2–3 位數的年份是民國年；沒有時間就算中午 12 點。
 * 回傳 [epoch ms, 精確度]
 */
export function parseDateTime(value: string | null | undefined): [number, Parsed["time_precision"]] | null {
  if (!value) return null;
  const hit = new RegExp(DATE).exec(value);
  if (!hit) return null;
  const [, y, mo, d, h, mi, s] = hit;
  const year = Number(y) + (y.length <= 3 ? 1911 : 0);
  const ms = epochMs(year, Number(mo), Number(d), h ? Number(h) : 12, mi ? Number(mi) : 0, s ? Number(s) : 0);
  if (ms === null) return null;
  return [ms, s ? "second" : h ? "minute" : "day"];
}

/**
 * 沒有年份的日期：day 必有，month、hour、minute 選填（沒有時間算中午 12 點）。
 * 缺的年（或年、月）取「不晚於收到通知隔天」的最近一個：1 月收到 12 月 30 日的通知算去年。
 */
export function dateTimeFromParts(found: Map<string, string>, receivedMs: number): [number, Parsed["time_precision"]] | null {
  if (!found.has("day")) return null;
  // 只接受 ASCII 數字
  for (const k of ["day", "month", "hour", "minute"]) {
    const v = found.get(k);
    if (v !== undefined && !DIGITS.test(v)) return null;
  }
  const int = (k: string, dflt: number) => (found.has(k) ? Number(found.get(k)) : dflt);
  const day = int("day", 0);
  const month = found.has("month") ? int("month", 0) : null;
  const hour = int("hour", 12);
  const minute = int("minute", 0);
  const received = new Date(Math.floor(receivedMs / 1000) * 1000 + OFFSET_MS);
  const ry = received.getUTCFullYear();
  const rm = received.getUTCMonth() + 1;
  const limit = receivedMs + 24 * 3600 * 1000;
  const candidates: Array<[number, number]> =
    month !== null ? [[ry, month], [ry - 1, month]] : [[ry, rm], rm > 1 ? [ry, rm - 1] : [ry - 1, 12]];
  for (const [y, mo] of candidates) {
    const ms = epochMs(y, mo, day, hour, minute, 0);
    if (ms !== null && ms <= limit) return [ms, found.has("hour") ? "minute" : "day"];
  }
  return null;
}

function daysInMonth(year: number, month: number): number {
  if (month === 2) return (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0 ? 29 : 28;
  return [4, 6, 9, 11].includes(month) ? 30 : 31;
}

/** 台灣時間 → epoch ms；不存在的日期時間回傳 null */
export function epochMs(year: number, month: number, day: number, hour: number, minute: number, second: number): number | null {
  const ok =
    Number.isSafeInteger(year) && year >= 1 && year <= 9999 &&
    month >= 1 && month <= 12 && day >= 1 && day <= daysInMonth(year, month) &&
    hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59 && second >= 0 && second <= 59;
  if (!ok) return null;
  const d = new Date(0);
  d.setUTCFullYear(year, month - 1, day);
  d.setUTCHours(hour, minute, second, 0);
  return d.getTime() - OFFSET_MS;
}

function pad(n: number, width: number): string {
  return String(n).padStart(width, "0");
}

export function formatTime(ms: number): string {
  const d = new Date(Math.floor(ms / 1000) * 1000 + OFFSET_MS);
  return (
    `${pad(d.getUTCFullYear(), 4)}-${pad(d.getUTCMonth() + 1, 2)}-${pad(d.getUTCDate(), 2)}` +
    `T${pad(d.getUTCHours(), 2)}:${pad(d.getUTCMinutes(), 2)}:${pad(d.getUTCSeconds(), 2)}+08:00`
  );
}

// ---------- 去重 ----------

function normalizeDecimal(n: string): string {
  return n.includes(".") ? n.replace(/0+$/, "").replace(/\.$/, "") : n;
}

/** 可能是同一筆交易的候選分組用：提供者、類型、幣別、金額。同一組裡再用 sameTransaction() 確認 */
export function dedupKey(p: Parsed): string {
  return `${p.provider ?? ""}|${p.type}|${p.currency}|${normalizeDecimal(p.amount)}`;
}

function localDate(ms: number): string {
  return formatTime(ms).slice(0, 10);
}

/**
 * 推播和通知信、或同一則通知收到兩次，看起來是不是同一筆交易。
 * 同一提供者、類型、幣別、金額、退款／取消，末四碼相同或其中一邊沒有，
 * 時間相差不超過 windowMinutes（其中一邊只有日期時，比同一天）。
 */
export function sameTransaction(a: Parsed, b: Parsed, windowMinutes = 30): boolean {
  if (dedupKey(a) !== dedupKey(b) || a.reversal !== b.reversal) return false;
  if (a.card4 && b.card4 && a.card4 !== b.card4) return false;
  if (a.time_precision === "day" || b.time_precision === "day") return localDate(a.time_ms) === localDate(b.time_ms);
  return Math.abs(a.time_ms - b.time_ms) <= windowMinutes * 60 * 1000;
}
