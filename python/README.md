# raclette（Python）

從台灣的銀行與支付 App 的推播通知、通知信解析出交易資訊。規則、規格與其他語言的實作見 <https://github.com/cheesege/raclette>。

```python
import time

import raclette

rules = raclette.bundled()  # 套件附的同版本規則
got = raclette.parse(
    rules,
    raclette.Message(
        channel="push",
        sender="com.obank.tw.eb",
        title="王道銀行 O-Bank",
        body="您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
        received_ms=int(time.time() * 1000),
    ),
)
print(got.amount, got.type, got.instrument)  # 210 expense debit_card
```

- 通知信是 HTML 的話先用 `raclette.html_to_text()` 轉成文字。
- `raclette.explain()`、`raclette.recognize()`、`raclette.same_transaction()`、`raclette.to_sample()`：見 [整合文件](https://github.com/cheesege/raclette/blob/main/docs/INTEGRATION.md)。
- 指令：`python -m raclette redact < 通知.json` 把真實通知遮罩成可以回報的樣本。

授權：Apache-2.0。
