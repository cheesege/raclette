// Raclette 規則測試頁：全部在瀏覽器裡執行，不會送出任何資料
import { explain, fromJson, htmlToText, toSample } from "./raclette.browser.js";

const $ = (id) => document.getElementById(id);
const FIELDS = [
  ["rule", "命中的規則"], ["provider", "提供者"], ["type", "類型"], ["amount", "金額"], ["currency", "幣別"],
  ["merchant", "店家"], ["card4", "末四碼"], ["time", "時間"], ["time_source", "時間來源"], ["time_precision", "時間精確度"],
  ["instrument", "付款工具"], ["reversal", "退款／取消"], ["balance", "餘額"], ["original_amount", "原始金額"],
  ["original_currency", "原始幣別"], ["category", "建議分類"],
];
const LABELS = {
  expense: "支出", income: "收入", transfer: "轉帳", message: "通知裡的時間", received: "收到的時間",
  second: "秒", minute: "分", day: "日", credit_card: "信用卡", debit_card: "簽帳金融卡", account: "銀行帳戶",
  e_wallet: "電子錢包", refund: "退款", cancellation: "取消交易",
};

let rules = [];
let samples = [];
const providerNames = {};

function channel() {
  return document.querySelector("input[name=channel]:checked").value;
}

function updateLabels() {
  const email = channel() === "email";
  $("sender-label").textContent = email ? "寄件者地址" : "App 套件名稱";
  $("sender").placeholder = email ? "alert@o-bank.com" : "com.obank.tw.eb";
  $("title-label").textContent = email ? "信件主旨" : "通知標題";
}

function pad(n) { return String(n).padStart(2, "0"); }

function toLocalInput(ms) {
  const d = new Date(ms + 8 * 3600 * 1000);
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}T${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}:${pad(d.getUTCSeconds())}`;
}

function receivedMs() {
  const v = $("received").value;
  if (!v) return Date.now();
  const withSeconds = v.length === 16 ? v + ":00" : v;
  return Date.parse(withSeconds + "+08:00");
}

function message() {
  const raw = $("body").value;
  const body = $("html").checked ? htmlToText(raw) : raw;
  $("converted-box").classList.toggle("hidden", !$("html").checked);
  $("converted").textContent = body;
  return { channel: channel(), sender: $("sender").value.trim(), title: $("title").value, body, receivedMs: receivedMs() };
}

function show(value) {
  if (value === null || value === undefined || value === "") return "—";
  return LABELS[value] ? `${LABELS[value]}（${value}）` : String(value);
}

function el(tag, text, cls) {
  const e = document.createElement(tag);
  if (text !== undefined) e.textContent = text;
  if (cls) e.className = cls;
  return e;
}

function run() {
  const m = message();
  const out = explain(rules, m);
  const status = $("status");
  const tbody = $("result").querySelector("tbody");
  tbody.replaceChildren();
  if (out.result) {
    status.className = "status ok";
    status.textContent = `命中 ${out.result.rule}`;
    for (const [key, label] of FIELDS) {
      const tr = el("tr");
      tr.append(el("th", label), el("td", show(out.result[key])));
      tbody.append(tr);
    }
  } else if (out.recognized) {
    status.className = "status warn";
    status.textContent = `看起來是「${providerNames[out.recognized] ?? out.recognized}」的通知，但沒有規則抓得到金額。這可能是新格式——歡迎做成樣本貢獻！`;
  } else {
    status.className = "status bad";
    status.textContent = "沒有任何規則認得這個寄件者／App。";
  }
  $("result").classList.toggle("hidden", !out.result);

  const trace = $("trace");
  trace.replaceChildren();
  for (const r of out.rules) {
    const box = el("div", undefined, "trace");
    const head = el("div");
    head.append(el("b", r.rule), document.createTextNode(" "),
      el("span", r.title_matched ? "標題 ✓" : "標題 ✗", r.title_matched ? "yes" : "no"),
      document.createTextNode(r.selected ? "　← 採用" : r.amount ? `　金額 ${r.amount}` : ""));
    box.append(head);
    r.patterns.forEach((p, i) => {
      const line = el("div", undefined, p.matched ? "yes" : "no");
      const groups = Object.entries(p.groups).map(([k, v]) => `${k}=${v === null ? "—" : JSON.stringify(v)}`).join("、");
      line.textContent = `pattern ${i + 1}：${p.matched ? "命中" : "沒命中"}${groups ? "　" + groups : ""}`;
      box.append(line);
    });
    trace.append(box);
  }
  $("trace-box").classList.toggle("hidden", out.rules.length === 0);
}

function redact() {
  const draft = toSample(rules, message());
  $("sample").textContent = JSON.stringify(draft.sample, null, 2);
  $("sample-box").classList.remove("hidden");
  $("sample-box").scrollIntoView({ behavior: "smooth", block: "start" });
}

function loadExample() {
  const s = samples[Number($("example").value)];
  if (!s) return;
  document.querySelector(`input[name=channel][value=${s.message.channel}]`).checked = true;
  updateLabels();
  $("sender").value = s.message.sender;
  $("title").value = s.message.title;
  $("body").value = s.message.body;
  $("html").checked = false;
  $("received").value = toLocalInput(Date.parse(s.message.received));
  run();
}

async function init() {
  $("received").value = toLocalInput(Date.now());
  const [bundle, sampleList] = await Promise.all([
    fetch("raclette-rules.json").then((r) => r.json()),
    fetch("samples.json").then((r) => r.json()),
  ]);
  rules = fromJson(bundle, "raclette-rules.json");
  for (const p of bundle.providers) providerNames[p.provider.id] = p.provider.name;
  samples = sampleList;
  $("version").textContent = bundle.version;
  $("count").textContent = rules.length;
  samples.forEach((s, i) => {
    const o = el("option", `${providerNames[s.provider] ?? s.provider}：${s.name}`);
    o.value = String(i);
    $("example").append(o);
  });
  for (const r of document.querySelectorAll("input[name=channel]")) r.addEventListener("change", updateLabels);
  $("example").addEventListener("change", loadExample);
  $("run").addEventListener("click", run);
  $("redact").addEventListener("click", redact);
  $("copy").addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText($("sample").textContent);
      $("copy").textContent = "已複製";
    } catch {
      $("copy").textContent = "請手動選取複製";
    }
    setTimeout(() => ($("copy").textContent = "複製"), 1500);
  });
}

init().catch((e) => {
  $("status").className = "status bad";
  $("status").textContent = `載入規則失敗：${e.message}`;
});
