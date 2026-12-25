# Raclette 🧀

**從台灣的銀行與支付 App 的通知，刮出交易資料。**

[English](#english) · [線上測試頁](https://cheesege.github.io/raclette/) · [規格](docs/SPEC.md) · [整合方式](docs/INTEGRATION.md)

> ⚠️ 早期版本（0.x），目前只支援 4 家。格式可能還會調整，歡迎回報與貢獻。

把推播通知和刷卡通知信變成一筆交易：

```text
「您有O-Bank簽帳金融卡刷卡交易新臺幣210元」
  → 王道銀行・支出・NT$210・簽帳金融卡・2026-11-12 13:14
```

規則用 JSON 寫，每家銀行一個目錄，規則旁邊放去識別化的樣本當測試。附 Python、Kotlin（Android 可用）、JavaScript 三個實作，CI 會確認三邊對每個樣本的結果完全一樣。

## 支援

| | 推播 | 通知信 |
| --- | --- | --- |
| [王道銀行](rules/obank/) | 簽帳卡刷卡、提款、轉出 | 簽帳卡刷卡、刷卡扣款（有店家）、轉出、現金回饋 |
| [台新銀行](rules/taishin/) | 簽帳卡刷卡、轉出 | Account Link 扣款 |
| [LINE Pay](rules/linepay/) | 付款 | |
| [LINE Bank](rules/linebank/) | 存入 | |

你的銀行不在上面？到[線上測試頁](https://cheesege.github.io/raclette/)貼上通知，按「做成樣本」，把遮罩後的結果貼到 [Issue](https://github.com/cheesege/raclette/issues/new?template=new-provider.md) 就好。

## 使用

```python
import raclette

rules = raclette.load("raclette-rules.json")  # release 附的規則檔
got = raclette.parse(
    rules,
    raclette.Message(
        channel="push",
        sender="com.obank.tw.eb",
        title="王道銀行 O-Bank",
        body="您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
        received_ms=received_ms,
    ),
)
# got.amount == "210", got.type == "expense", got.instrument == "debit_card"
```

| 語言 | 安裝 |
| --- | --- |
| Python 3.11+ | `pip install raclette`（PyPI 版附同版本的規則：`raclette.bundled()`） |
| Kotlin／Android | JitPack：`com.github.cheesege:raclette:v0.1.0`（附規則：`Raclette.bundled()`） |
| JavaScript | release 附的 `raclette.browser.js`（ES module）、`raclette.global.js`（Apps Script） |

Android 推播、Gmail Apps Script、Python 伺服器的範例見 [docs/INTEGRATION.md](docs/INTEGRATION.md)。iPhone 不能讀其他 App 的推播，只能用通知信。

除了 `parse()`，還有：

- `html_to_text()`：通知信 HTML 轉文字（規則假設用這個方式轉）
- `recognize()`：認得寄件者但抓不到金額時，提示使用者回報新格式
- `explain()`：每條規則、每個 pattern 有沒有命中
- `same_transaction()`：判斷推播和通知信是不是同一筆
- `to_sample()`：把真實通知遮罩成可以公開的樣本

Raclette 只做「一則通知 → 一筆交易」。帳戶對應、記到哪個帳本、分類，都在你的程式裡處理。

## 安全與隱私

- 樣本都是[去識別化](docs/SAMPLES.md)過的；CI 會擋卡號、帳號、身分證、手機、Email。
- 每個 regex 都在三種引擎上做 ReDoS 壓力測試。
- 寄件者比對不是驗證：請把解析結果放進收件匣讓人確認，通知信也請另外檢查 SPF／DKIM。
- 請打包固定版本的規則，不要在執行期抓最新的規則。

## 貢獻

見 [CONTRIBUTING.md](CONTRIBUTING.md)。授權是 [Apache-2.0](LICENSE)（規則和樣本也是），送 PR 即同意以 Apache-2.0 授權，不需要 CLA。

這個專案是作者從自己的記帳系統抽出來的，開發過程有使用 AI（Claude）協助撰寫程式與文件。

---

## English

**Raclette scrapes transaction data from Taiwanese bank and payment app notifications.**

It turns push notifications and card-alert emails into structured transactions (amount, currency, merchant, last four digits, time, type, payment instrument). Rules are JSON files, one directory per bank, with de-identified samples next to them that double as tests. Reference implementations in Python, Kotlin (Android-ready) and JavaScript are checked in CI to produce identical output for every sample.

Early stage (0.x), four providers so far. Try it in the [playground](https://cheesege.github.io/raclette/) (runs entirely in your browser), read the [spec](docs/SPEC.md) and [integration guide](docs/INTEGRATION.md) (in Traditional Chinese). Apache-2.0; contributions welcome — no CLA. Parts of the code and docs were written with AI assistance (Claude).
