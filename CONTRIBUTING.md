# 貢獻指南

謝謝你願意幫忙！Raclette 最需要的是**更多銀行和支付 App 的規則與樣本**。

## 授權

Raclette 整個 repo（程式碼、規則、樣本、文件）都以 [Apache License 2.0](LICENSE) 授權。

- **送出 PR 即表示你同意以 Apache-2.0 授權你的貢獻**（Apache-2.0 第 5 條），而且你有權這樣做。
- 不需要簽 CLA。
- 建議在 commit 加上 [DCO](https://developercertificate.org/) 的 `Signed-off-by`，用 `git commit -s` 就會自動加：

  ```
  Signed-off-by: 你的名字 <you@example.com>
  ```

- 樣本是你自己收到的通知改寫而成的。銀行通知的固定文案本身屬於事實性的格式描述，但請只貢獻你自己收到、而且已經[去識別化](docs/SAMPLES.md)的內容。

Raclette 只收**台灣**的銀行與支付 App。

## 最簡單的貢獻：回報一則通知

1. 打開[線上測試頁](https://cheesege.github.io/raclette/)（全部在瀏覽器裡執行，不會送出資料），貼上通知內容。
2. 按「做成樣本（遮罩）」：卡號帳號、金額、Email、手機、身分證、驗證碼、姓名會自動換掉。
3. **自己再看一次**日期、時間、店家有沒有透露個人資訊（見[去識別化指南](docs/SAMPLES.md)）。
4. 貼到「新增銀行／App」的 Issue。

也可以用指令：`python -m raclette redact --rules rules < 通知.json`（通知信的 HTML 加 `--html`）。

## 新增一家銀行或 App

1. 建立目錄 `rules/<提供者 id>/`，例如 `rules/cathaybk/`。提供者 id 用小寫英數字和底線，盡量用大家熟悉的英文簡稱。
2. 寫 `rules.json`：可以從 `rules/obank/rules.json` 複製一份來改。規則 id 要以提供者 id 加 `_` 開頭；記得寫 `instrument`（信用卡、簽帳金融卡、帳戶、電子錢包）。格式見 [docs/SPEC.md](docs/SPEC.md)。
3. 寫 `samples.json`：
   - 每條規則**至少一個**會命中的樣本，並寫上 `observed`（你是哪一年哪一月看到這個格式的）；
   - 建議至少一個**不該命中**的反例（`"expected": null`），例如 OTP、對帳單、行銷推播；
   - 同一則通知如果有不同版本（純文字版、HTML 表格版、有店家沒店家），各放一個；
   - 通知信請用 `html_to_text()` 轉成文字再放進樣本（線上測試頁勾「內文是 HTML」）；
   - **一定要先[去識別化](docs/SAMPLES.md)**。
4. 本機檢查（需要 [uv](https://docs.astral.sh/uv/)）：

   ```bash
   uv run --project python python tools/scan_pii.py
   uv run --project python python tools/validate.py
   uv run --project python python tools/redos_check.py
   uv run --project python pytest python/tests tools/tests
   ```

   有 JDK 17 以上、Node.js 18 以上的話也跑一下 Kotlin 和 JavaScript：

   ```bash
   cd kotlin && ./gradlew test
   ```

   ```bash
   cd js && npm ci && npm test
   ```

   沒有也沒關係，CI 會跑（包含在 Android 模擬器上跑全部樣本）。

5. 送出 PR，照著 PR 範本勾選。

只有樣本、沒空寫規則？開一個「新增銀行／App」的 Issue，貼上去識別化的樣本就好，其他人可以幫忙寫規則。

## 修改既有規則

- 原本的樣本必須繼續通過。銀行改版通知格式時，**新增**新格式的樣本，不要刪舊的（舊格式的通知可能還會收到，也可能改回來）。
- 確認規則還有效時，可以新增一個新的樣本（`observed` 寫最近的年月）；一條規則最新的樣本超過 18 個月，驗證器會提醒。
- 規則是依序比對的，改動前後請確認沒有搶走別條規則的通知（所有樣本都是拿全部規則跑的，CI 會抓到）。

## 寫 regex 的建議

- 分隔符號寬鬆一點：信件轉成文字後，HTML 表格會變成 `| 欄位 | 值 |`，所以欄位名稱和值之間一律允許 `[|\s：:]*`。
- 選填的幣別不要寫成 `\s*(NT\$)?\s*`（兩個 `\s*` 之間夾一個可有可無的群組，長輸入時會退化成平方時間），改寫成 `\s*(?:(NT\$)\s*)?`。
- 擷取到行尾的值用 `([^|\n\s][^|\n]*)` 這類「開頭不是空白、後面貪婪」的寫法，不要用 `(.+?)\s*\|`；兩端的空白引擎會自動去掉。
- 只能用 Python 和 Java 都一樣的語法，見 [SPEC.md §2](docs/SPEC.md#2-regex-方言)。`tools/validate.py` 會告訴你哪裡不行。

## 修改引擎

Python、Kotlin、JavaScript 三個實作要一起改，行為必須完全一樣，並更新 [SPEC.md](docs/SPEC.md)。影響結果的修改請在 `conformance/` 加案例。CI 會比對三邊對每個樣本的完整 explain 輸出。

## 在容器裡跑 Gradle

如果在 distrobox／podman 之類的容器裡，JVM 可能會把 cgroup 警告印到 stdout，讓 Gradle 的工具解析失敗。設定 `JAVA_TOOL_OPTIONS=-Xlog:disable` 再跑就好。

## 行為準則

請友善、就事論事。針對內容，不針對人。
