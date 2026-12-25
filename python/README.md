# raclette（Python 參考實作）

從銀行與支付 App 的推播通知、通知信解析出交易資訊。規則與說明見 <https://github.com/cheesege/raclette>。

```python
import raclette
from raclette import Message

rules = raclette.load("raclette-rules.json")  # release 附的打包檔，或 repo 裡的 rules/ 目錄
got = raclette.parse(
    rules,
    Message(
        "push",
        "com.obank.tw.eb",
        "王道銀行 O-Bank",
        "您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
        received_ms,
    ),
)
```

授權：Apache-2.0。
