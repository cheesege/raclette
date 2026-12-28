# Raclette

[![CI](https://github.com/cheesege/raclette/actions/workflows/ci.yml/badge.svg)](https://github.com/cheesege/raclette/actions/workflows/ci.yml)
[![PyPI](https://img.shields.io/pypi/v/raclette)](https://pypi.org/project/raclette/)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)

把台灣銀行與支付 App 的推播、通知信解析成交易資料。

```text
您有O-Bank簽帳金融卡刷卡交易新臺幣210元
→ {"provider": "obank", "type": "expense", "amount": "210", "currency": "TWD", "instrument": "debit_card", ...}
```

規則是 JSON，每家一個目錄，附去識別化的樣本當測試。提供 Python、Kotlin（含 Android）、JavaScript 實作，CI 確保三者輸出一致。

[線上測試](https://cheesege.github.io/raclette/) · [規格](docs/SPEC.md) · [整合範例](docs/INTEGRATION.md) · [English](#english)

> 早期版本（0.x），目前支援 5 家，格式可能調整。

## 支援

| 提供者 | 推播 | 通知信 |
| --- | --- | --- |
| [王道銀行](rules/obank/) | 刷卡、提款、轉出 | 刷卡、扣款、轉出、現金回饋 |
| [台新銀行](rules/taishin/) | 刷卡、轉出 | Account Link 扣款 |
| [LINE Pay](rules/linepay/) | 付款 | |
| [LINE Bank](rules/linebank/) | 存入 | |
| [中華郵政](rules/chunghwapost/) | 入帳 | |

## 安裝

| 語言 | |
| --- | --- |
| Python 3.11+ | `pip install raclette` |
| Kotlin／Android | JitPack：`com.github.cheesege:raclette:v0.1.2` |
| JavaScript | [Releases](https://github.com/cheesege/raclette/releases) 的 `raclette.browser.js`（ESM）、`raclette.global.js`（Apps Script） |

Python 和 Kotlin 套件內附同版本的規則；JavaScript 另外下載 `raclette-rules.json`。

## 使用

```python
import time

import raclette

rules = raclette.bundled()
msg = raclette.Message(
    channel="push",
    sender="com.obank.tw.eb",
    title="王道銀行 O-Bank",
    body="您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
    received_ms=int(time.time() * 1000),
)
tx = raclette.parse(rules, msg)
tx.amount, tx.type, tx.instrument  # ('210', 'expense', 'debit_card')
```

其他函式：`html_to_text`（通知信轉文字）、`recognize`（認得寄件者但解析不到，可能是新格式）、`explain`（除錯）、`same_transaction`（判斷重複）、`to_sample`（遮罩成可公開的樣本）。Android、Gmail Apps Script、伺服器的寫法見 [整合範例](docs/INTEGRATION.md)。

Raclette 只負責「一則通知 → 一筆交易」，帳戶對應、分類、入帳留給你的程式。

## 注意

- 寄件者比對不是驗證，解析結果應該讓使用者確認後再入帳。
- 請打包固定版本的規則，不要在執行期抓 `main`。

## 貢獻

缺你的銀行？在[線上測試頁](https://cheesege.github.io/raclette/)貼上通知、按「做成樣本」，貼到 [Issue](https://github.com/cheesege/raclette/issues/new?template=new-provider.md)。寫規則見 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 授權

[Apache-2.0](LICENSE)。開發過程使用了 AI（Claude）輔助。

---

## English

Raclette parses push notifications and card-alert emails from Taiwanese banks and payment apps into structured transactions. Rules are JSON with de-identified samples as tests; reference implementations in Python, Kotlin and JavaScript produce identical output, checked in CI. Early stage (0.x), five providers. Try the [playground](https://cheesege.github.io/raclette/). Apache-2.0; contributions welcome, no CLA.
