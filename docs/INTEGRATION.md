# 整合到你的記帳軟體

Raclette 只負責「一則通知 → 一筆交易」。讀通知、存帳、對應帳戶都在你那邊，下面是幾種常見架構的接法。不管哪一種，都建議：

- **規則跟著你的版本走**：用套件附的規則，或 release 的 `raclette-rules.json`，不要在執行期抓 `main` 上的最新規則。
- **結果先進收件匣**，讓使用者確認再入帳。寄件者比對只代表「看起來像某家銀行」，不是驗證。
- **`parse()` 沒結果但 `recognize()` 有**：代表這家的通知格式可能變了，可以提示使用者用[線上測試頁](https://cheesege.github.io/raclette/)做成遮罩後的樣本回報。
- 推播和通知信常常會重複通知同一筆，用 `same_transaction()` 判斷要不要合併。

## iPhone 只能用通知信

iOS 不允許 App 讀取其他 App 的推播，所以 iPhone 上只能走通知信（Gmail、IMAP 等），推播規則只有 Android 用得到。

## Android：監聽推播（Kotlin）

```kotlin
// build.gradle.kts：repositories { maven("https://jitpack.io") }
// implementation("com.github.cheesege:raclette:v0.1.0")
// 規則：把 release 的 raclette-rules.json 放進 src/main/assets/

class TransactionListener : NotificationListenerService() {
    private val rules by lazy { Raclette.loads(assets.open("raclette-rules.json").reader().readText()) }
    private val packages by lazy { Raclette.pushPackages(rules).map { Regex(it, RegexOption.IGNORE_CASE) } }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (packages.none { it.containsMatchIn(sbn.packageName) }) return // 不相關的 App 直接略過
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val message = Message("push", sbn.packageName, title, text, sbn.postTime)
        // regex 在長輸入下可能比較慢，不要在主執行緒解析
        scope.launch(Dispatchers.Default) {
            val parsed = Raclette.parse(rules, message)
            when {
                parsed != null -> inbox.add(parsed) // 你的收件匣
                Raclette.recognize(rules, message) != null -> inbox.addUnparsed(message) // 認得寄件者但抓不到：提示回報
            }
        }
    }
}
```

需要 `java.time`（API 26 以上，或開啟 core library desugaring）。

## Gmail：Google Apps Script

Apps Script 不能用 npm，把 release 附的 `raclette.global.js` 整個貼成一個檔案（例如 `raclette.gs`），規則貼成另一個檔案：

```javascript
// rules.gs
const RACLETTE_RULES = /* 貼上 raclette-rules.json 的內容 */ {};

// main.gs
function collectTransactions() {
  const rules = Raclette.fromJson(RACLETTE_RULES);
  const query = `(${Raclette.gmailQuery(rules)}) newer_than:2d`;
  for (const thread of GmailApp.search(query, 0, 50)) {
    for (const mail of thread.getMessages()) {
      const message = {
        channel: "email",
        sender: mail.getFrom().replace(/^.*<|>.*$/g, ""),
        title: mail.getSubject(),
        body: Raclette.htmlToText(mail.getBody()),
        receivedMs: mail.getDate().getTime(),
      };
      const parsed = Raclette.parse(rules, message);
      if (parsed) {
        // 寫進試算表、呼叫你的 API……
        Logger.log(JSON.stringify(parsed));
      }
    }
  }
}
```

`gmailQuery()` 把所有通知信規則的搜尋條件合在一起，只抓相關的信。

## 伺服器：Python

```python
import email
from email import policy

import raclette

rules = raclette.bundled()  # 從 PyPI 安裝的套件附有同版本的規則


def parse_mail(raw: bytes, received_ms: int) -> raclette.Parsed | None:
    mail = email.message_from_bytes(raw, policy=policy.default)
    part = mail.get_body(preferencelist=("html", "plain"))
    content = part.get_content() if part else ""
    body = (
        raclette.html_to_text(content)
        if part and part.get_content_type() == "text/html"
        else content
    )
    message = raclette.Message(
        "email", mail["From"].addresses[0].addr_spec, mail["Subject"] or "", body, received_ms
    )
    return raclette.parse(rules, message)
```

## 瀏覽器、Node.js

```javascript
import { fromJson, parse, htmlToText } from "./raclette.browser.js"; // release 附的檔案
const rules = fromJson(await (await fetch("raclette-rules.json")).json());
const parsed = parse(rules, { channel: "push", sender, title, body, receivedMs: Date.now() });
```

Node.js 也可以直接載入目錄：`import { load } from "raclette/node"`。

## 其他語言

照 [SPEC.md](SPEC.md) 實作，然後跑 `conformance/` 和 `rules/` 底下的所有案例。實作完成後歡迎送 PR，加進 CI 的三方比對。

## 收集樣本

如果你的 App 有「收集沒抓到的通知」這種功能，可以直接用遮罩工具把它變成可以回報的樣本：

```python
draft = raclette.to_sample(rules, message)  # 卡號、金額、Email 等已經換掉
print(json.dumps(draft["sample"], ensure_ascii=False, indent=2))
```

Kotlin 是 `Redact.toSample(rules, message)`，JS 是 `toSample(rules, message)`。日期、時間、店家不會自動改，請讓使用者自己看過再送出。
