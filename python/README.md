# raclette

把台灣銀行與支付 App 的推播、通知信解析成交易資料。專案首頁：<https://github.com/cheesege/raclette>

```python
import raclette

rules = raclette.bundled()  # 套件內附的規則
tx = raclette.parse(
    rules,
    raclette.Message(
        "push",
        "com.obank.tw.eb",
        "王道銀行 O-Bank",
        "您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
        received_ms,
    ),
)
```

通知信是 HTML 時先用 `raclette.html_to_text()` 轉成文字。`python -m raclette redact < message.json` 可把通知遮罩成可公開的樣本。

Apache-2.0
