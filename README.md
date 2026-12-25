# Raclette 🧀

**從銀行與支付 App 的通知刮出交易資料的社群規則（台灣優先）**

[English](#english)

Raclette 把「銀行／支付 App 的推播通知、刷卡通知信」解析成結構化的交易資訊：金額、幣別、店家、卡號末四碼、時間、類型。規則用 JSON 維護，每家銀行一個目錄、規則和去識別化的樣本放在一起，任何人都可以發 PR 新增一家；附 Python 和 Kotlin（Android 可用）兩個參考實作，CI 保證兩邊對所有樣本的結果完全一致。

> 名字由來：raclette 來自法文 *racler*（刮）——把融化的那層起司刮下來，就像從通知裡刮出有用的資訊。

```text
「您有O-Bank簽帳金融卡刷卡交易新臺幣210元」
        ↓
{"rule": "obank_push_debit", "type": "expense", "amount": "210", "currency": "TWD", "time": "2026-11-12T13:14:05+08:00", …}
```

## 支援的銀行與 App

| 提供者 | 推播 | 通知信 |
| --- | --- | --- |
| [王道銀行](rules/tw/obank/) | 簽帳卡刷卡、提款、轉出 | 簽帳卡刷卡（國內、國外）、刷卡扣款（有店家）、轉出、現金回饋 |
| [台新銀行](rules/tw/taishin/) | 簽帳卡刷卡、轉出 | Account Link 扣款（全支付等） |
| [LINE Pay](rules/tw/linepay/) | 付款 | |
| [LINE Bank](rules/tw/linebank/) | 存入 | |

你用的銀行不在上面？歡迎[貢獻](CONTRIBUTING.md)，或開 Issue 提供去識別化的樣本。

## 範圍

Raclette 只做「**一則通知 → 一筆交易資訊**」。帳戶對應（末四碼是哪張卡）、多來源合併去重、收件匣、分類、讀取通知本身，都留給使用端。詳見 [規劃](docs/PLAN.md#1-範圍)。

## 使用

**建議打包固定版本的規則**：從 [Releases](https://github.com/cheesege/raclette/releases) 下載 `raclette-rules.json` 放進你的 App 或伺服器，跟著你的版本一起測試、一起發布，不要在執行期抓 `main` 上最新的規則。

### Python（3.11+，零相依）

```bash
uv add "raclette @ git+https://github.com/cheesege/raclette#subdirectory=python"
```

```python
import time

import raclette
from raclette import Message

rules = raclette.load("raclette-rules.json")  # 也可以傳 repo 裡的 rules/ 目錄
got = raclette.parse(
    rules,
    Message(
        channel="push",
        sender="com.obank.tw.eb",
        title="王道銀行 O-Bank",
        body="您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
        received_ms=int(time.time() * 1000),
    ),
)
if got:
    print(got.rule_id, got.amount, got.currency, got.merchant, got.card4, got.time_ms)
```

### Kotlin／Android（JVM 11+）

```kotlin
// 透過 JitPack（v0.1.0 發布後可用）：settings.gradle.kts 加 repositories { maven("https://jitpack.io") }
implementation("com.github.cheesege:raclette:v0.1.0")
```

```kotlin
val rules = Raclette.loads(context.assets.open("raclette-rules.json").reader().readText())
val got = Raclette.parse(rules, Message("push", sbn.packageName, title, text, sbn.postTime))
```

Android 需要 `java.time`（API 26 以上，或開啟 core library desugaring）。

## 規則長什麼樣

```json
{
  "id": "obank_push_debit",
  "name": "王道銀行 簽帳卡刷卡（推播）",
  "channel": "push",
  "match": {"package": "^com\\.obank\\.tw\\.eb$"},
  "patterns": [
    {"regex": "簽帳金融卡(?:刷卡|國外)交易約?\\s*(新臺幣|新台幣|TWD|NT\\$)\\s*([\\d,]+(?:\\.\\d+)?)\\s*元",
     "fields": ["currency", "amount"]}
  ],
  "type": "expense"
}
```

regex 的每個 `( )` 群組依序對應 `fields` 的欄位。完整格式見 [docs/SPEC.md](docs/SPEC.md)，JSON Schema 在 [schema/](schema/)。

## 安全與隱私

- 所有樣本都經過[去識別化](docs/SAMPLES.md)，卡號帳號都是假的；CI 用 [`tools/scan_pii.py`](tools/scan_pii.py) 擋卡號、帳號、身分證、電話、Email。
- regex 只能用 Python 和 Java 意義相同的子集，CI 會用惡意輸入對每個 regex 做 ReDoS 壓力測試（Python、JVM 兩邊都跑）；執行期輸入上限 16384 字元。
- 規則比對寄件者只代表「看起來像某家銀行發的」，不是驗證。請在使用端檢查信件的 SPF／DKIM，並讓解析結果進收件匣給人確認。

## 目錄

```
rules/<國家>/<提供者>/   規則（rules.json）和樣本（samples.json）
conformance/             引擎行為的一致性測試（虛構的範例銀行）
schema/                  JSON Schema
python/  kotlin/         參考實作
tools/                   驗證、個資偵測、ReDoS 檢查、打包、跨語言比對
docs/                    規劃、規格、去識別化指南
```

## 授權

[Apache License 2.0](LICENSE)，規則和樣本也是。送 PR 即同意以 Apache-2.0 授權你的貢獻，不需要 CLA，建議 `git commit -s`。見 [CONTRIBUTING.md](CONTRIBUTING.md)。

Raclette 最初的規則與解析器是從作者自用的記帳系統 Parmesan Ledger 抽出來的，同一個起司系列。

---

## English

**Raclette — community rules that scrape transaction data from bank and payment app notifications (Taiwan first).**

Raclette turns push notifications and card-alert emails from banks and payment apps into structured transactions: amount, currency, merchant, last four digits of the card or account, time, and type (expense / income / transfer). Rules are plain JSON, one directory per bank or app, with de-identified sample notifications next to them that double as tests. Reference implementations are provided in **Python** (3.11+, no dependencies) and **Kotlin** (pure JVM, works on Android); CI runs every sample through both and fails if their outputs differ in any field.

- Scope: one notification → one transaction. Account mapping, de-duplication, inboxes and categorisation stay in your app.
- Format: [docs/SPEC.md](docs/SPEC.md) (in Traditional Chinese) and [JSON Schema](schema/). Regexes are restricted to a subset that behaves identically in Python `re` and `java.util.regex` (ASCII `\d \w \s \b`).
- Safety: samples are de-identified; CI scans for card numbers, account numbers, Taiwanese ID numbers, phone numbers and email addresses, and stress-tests every regex against ReDoS on both engines.
- Use a pinned release bundle (`raclette-rules.json`) rather than fetching rules from `main` at runtime.
- Contributions of new banks are very welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). Licensed under Apache-2.0; submitting a PR means you license your contribution under Apache-2.0. No CLA; DCO sign-off (`git commit -s`) is encouraged.
