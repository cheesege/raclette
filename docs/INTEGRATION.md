# 整合範例

建議：

- 使用套件附的規則或固定版本的 `raclette-rules.json`。
- 解析結果先讓使用者確認再入帳。
- `parse()` 沒結果但 `recognize()` 有，代表格式可能變了，可以提示使用者回報。
- 同一筆交易常有推播和通知信各一則，用 `same_transaction()` 合併。
- iOS 不能讀其他 App 的推播，只能用通知信。

## Android（推播）

```kotlin
// settings.gradle.kts: maven("https://jitpack.io")
// implementation("com.github.cheesege:raclette:v0.1.2")

class TransactionListener : NotificationListenerService() {
    private val rules = Raclette.bundled()
    private val packages = Raclette.pushPackages(rules).map { Regex(it, RegexOption.IGNORE_CASE) }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (packages.none { it.containsMatchIn(sbn.packageName) }) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val message = Message("push", sbn.packageName, title, text, sbn.postTime)
        scope.launch(Dispatchers.Default) {  // 不要在主執行緒解析
            Raclette.parse(rules, message)?.let(inbox::add)
        }
    }
}
```

需要 API 26+（`java.time`），或開啟 core library desugaring。

## Gmail（Apps Script）

把 release 的 `raclette.global.js` 和 `raclette-rules.json` 貼進專案（規則存成 `const RACLETTE_RULES = {...}`）。

```javascript
function collect() {
  const rules = Raclette.fromJson(RACLETTE_RULES);
  for (const thread of GmailApp.search(`(${Raclette.gmailQuery(rules)}) newer_than:2d`)) {
    for (const mail of thread.getMessages()) {
      const tx = Raclette.parse(rules, {
        channel: "email",
        sender: mail.getFrom().replace(/^.*<|>.*$/g, ""),
        title: mail.getSubject(),
        body: Raclette.htmlToText(mail.getBody()),
        receivedMs: mail.getDate().getTime(),
      });
      if (tx) Logger.log(JSON.stringify(tx));
    }
  }
}
```

## Python（伺服器）

```python
import email
from email import policy

import raclette

rules = raclette.bundled()


def parse_mail(raw: bytes, received_ms: int) -> raclette.Parsed | None:
    mail = email.message_from_bytes(raw, policy=policy.default)
    part = mail.get_body(preferencelist=("html", "plain"))
    body = part.get_content() if part else ""
    if part and part.get_content_type() == "text/html":
        body = raclette.html_to_text(body)
    sender = mail["From"].addresses[0].addr_spec
    return raclette.parse(
        rules, raclette.Message("email", sender, mail["Subject"] or "", body, received_ms)
    )
```

## 瀏覽器

```javascript
import { fromJson, parse } from "./raclette.browser.js";
const rules = fromJson(await (await fetch("raclette-rules.json")).json());
const tx = parse(rules, { channel: "push", sender, title, body, receivedMs: Date.now() });
```

## 回報新格式

`to_sample()`（Kotlin：`Redact.toSample()`、JS：`toSample()`）把通知遮罩成樣本 JSON，讓使用者檢查日期、時間、店家後貼到 Issue。

## 其他語言

照 [SPEC.md](SPEC.md) 實作，並通過 `conformance/` 和 `rules/` 的所有案例。
