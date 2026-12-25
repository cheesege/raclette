# Raclette 規格（schema_version 1）

這份文件定義規則檔、樣本檔的格式，以及解析引擎、HTML 轉文字、遮罩的行為。Python（`python/`）、Kotlin（`kotlin/`）、JavaScript（`js/`）三個參考實作都照這份規格寫；其他語言的實作只要通過 `conformance/` 和 `rules/` 底下的所有案例，就算符合規格。

Raclette 只處理**台灣**的銀行與支付 App：時間一律是台灣時間（UTC+8），預設幣別是新臺幣。

## 1. 檔案

| 檔案 | 位置 | Schema |
| --- | --- | --- |
| 規則檔 | `rules/<提供者 id>/rules.json` | [`schema/rules.schema.json`](../schema/rules.schema.json) |
| 樣本檔 | 同目錄的 `samples.json` | [`schema/samples.schema.json`](../schema/samples.schema.json) |
| 打包檔 | release 附的 `raclette-rules.json` | 見 §1.3 |
| 一致性案例 | `conformance/` | 引擎（`example_bank/`）、HTML 轉文字（`html_to_text.json`）、遮罩（`redact.json`） |

所有檔案都是 UTF-8 JSON。目錄名稱必須和檔案裡的 `provider.id` 一樣。

### 1.1 規則檔

```json
{
  "$schema": "../../schema/rules.schema.json",
  "schema_version": 1,
  "provider": {"id": "obank", "name": "王道銀行", "name_en": "O-Bank"},
  "rules": [ … ]
}
```

| 欄位 | 必填 | 說明 |
| --- | --- | --- |
| `schema_version` | ✓ | 整數 `1` |
| `provider.id` | ✓ | `^[a-z0-9]+(_[a-z0-9]+)*$`，全 repo 唯一 |
| `provider.name` | ✓ | 中文名稱 |
| `provider.name_en` | | 英文名稱 |
| `rules` | ✓ | 至少一條規則，**順序有意義**（§3.2） |

### 1.2 規則

```json
{
  "id": "obank_debit_card",
  "name": "王道銀行 簽帳卡刷卡（國內、國外）",
  "channel": "email",
  "match": {"from": "o-bank\\.com", "subject": "O-Bank簽帳金融卡(刷卡|國外)交易"},
  "gmail_query": "from:o-bank.com subject:簽帳金融卡 subject:交易",
  "patterns": [
    {"regex": "卡號末四碼\\s*(\\d{4})", "fields": ["card4"]},
    {"regex": "交易約?\\s*(新臺幣|新台幣|TWD|NT\\$)\\s*([\\d,]+(?:\\.\\d+)?)\\s*元", "fields": ["currency", "amount"]}
  ],
  "type": "expense",
  "instrument": "debit_card"
}
```

| 欄位 | 必填 | 說明 |
| --- | --- | --- |
| `id` | ✓ | 同 `provider.id` 的格式，必須以 `<provider.id>_` 開頭，全 repo 唯一 |
| `name` | ✓ | 給人看的說明 |
| `notes` | | 給維護者看的備註，引擎不使用 |
| `channel` | ✓ | `email` 或 `push` |
| `match` | ✓ | email：`from`（必填）、`subject`；push：`package`（必填）、`title`。值都是 regex |
| `patterns` | ✓ | 至少一個；`{"regex": "…", "fields": […]}` |
| `type` | | `expense`（預設）、`income`、`transfer` |
| `instrument` | | 付款工具：`credit_card`、`debit_card`、`account`、`e_wallet` |
| `reversal` | | `refund`（退款）或 `cancellation`（取消交易）；一般交易不寫 |
| `currency` | | 通知裡抓不到幣別時用的 ISO 4217 代碼，預設 `TWD` |
| `merchant` | | 通知裡抓不到店家時用的文字，預設空字串 |
| `category` | | 建議分類：`rebate`（回饋）、`interest`（利息）、`dividend`（股利）、`fee`（手續費）、`salary`（薪資）。使用端可以忽略 |
| `gmail_query` | | 只有 email 規則可以有：Gmail 搜尋語法，讓使用端知道要抓哪些信 |

`fields` 依序對應 regex 的每個擷取群組，可用的欄位：

| 欄位 | 意義 |
| --- | --- |
| `amount` | 金額。每條規則至少要有一個 pattern 抓它 |
| `currency` | 幣別寫法（`NT$`、`新臺幣`、`USD`…），見 §3.4 |
| `merchant` | 店家 |
| `card4` | 卡號或帳號末四碼 |
| `datetime` | 完整日期（含年），見 §3.5 |
| `month`、`day`、`hour`、`minute` | 沒有年份的日期，見 §3.6 |
| `balance` | 交易後餘額（可以是 0） |
| `original_amount`、`original_currency` | 國外交易的原始金額與幣別 |

擷取群組的數量**必須**和 `fields` 的長度一樣。不需要的群組請用 `(?:…)`。

### 1.3 打包檔

```json
{"schema_version": 1, "version": "0.1.0", "license": "Apache-2.0", "source": "…", "providers": [<規則檔>, …]}
```

`providers` 依規則檔路徑排序，不含樣本。

### 1.4 舊格式（Parmesan）

`{"version": 1, "rules": [<規則>, …]}`：參考實作仍可載入，視為沒有提供者。新檔案不要用這個格式。

### 1.5 樣本檔

```json
{
  "$schema": "../../schema/samples.schema.json",
  "schema_version": 1,
  "samples": [
    {
      "name": "王道推播：簽帳卡刷卡",
      "observed": "2026-11",
      "message": {
        "channel": "push",
        "sender": "com.obank.tw.eb",
        "title": "王道銀行 O-Bank",
        "body": "您有O-Bank簽帳金融卡刷卡交易新臺幣210元",
        "received": "2026-11-12T13:14:05+08:00"
      },
      "expected": {
        "rule": "obank_push_debit",
        "type": "expense",
        "amount": "210",
        "currency": "TWD",
        "merchant": "",
        "card4": null,
        "time": "2026-11-12T13:14:05+08:00",
        "instrument": "debit_card"
      }
    }
  ]
}
```

- 時間一律是 ISO 8601 **而且帶時區**。
- `observed`：真實通知是什麼時候（年-月）看到這個格式的。`rules/` 底下命中的樣本必填；一條規則最新的樣本超過 18 個月，驗證器會提醒重新確認。虛構的反例不寫。
- `expected` 是 `null` 表示「不應該被任何規則命中」。
- `expected` 必填 `rule type amount currency merchant card4 time`；§3.8 的其他欄位選填，沒寫就不比對。
- 每個樣本都是拿**整個根目錄的所有規則**來跑（`rules/` 或 `conformance/`），不只自己那家。

## 2. Regex 方言

規則裡的 regex 必須落在 Python `re`、Java `java.util.regex`、JavaScript `RegExp` 都能表達的子集，並用下列語意解讀：

- `\d \w \s \b` 是 **ASCII** 語意（`\d` = `[0-9]`，`\s` = `[ \t\n\r\f\v]`；全形數字、全形空白都不算）。
- `.` 比對 `\n` 以外的任何字元；`$` 比對字串結尾或結尾的 `\n` 前面；沒有多行模式。
- `match.from`、`match.package` 不分大小寫（只保證 ASCII 字母）；其他 regex 分大小寫。
- 一律用「搜尋」（第一個命中），不是整串比對；要錨定請自己寫 `^`、`$`。

各語言的做法：Python 用 `re.ASCII`；Java 用 `Pattern.UNIX_LINES`，寄件者只加 `CASE_INSENSITIVE`（不加 `UNICODE_CASE`）；JavaScript 載入時把 `\s` 換成 `[\t\n\v\f\r ]`、`.` 換成 `[^\n]`、`$` 換成 `(?=\n?(?![\s\S]))`，不用 `u` 旗標。

**可以用**：字面字元、`.`、字元類別 `[…]`、`[^…]`、`\d \D \w \W \s \S \b \B \n \r \t \f`、`\uXXXX`、`\xXX`、跳脫的符號（`\$`、`\.`…）、群組 `( )`、`(?: )`、前後查看 `(?= ) (?! ) (?<= ) (?<! )`、量詞 `* + ? {n} {n,} {n,m}` 和它們的懶惰版本、`|`、`^`、`$`。

**不可以用**：具名群組、反向參照、inline flag（`(?i)`）、atomic group、佔有量詞、`\A \Z \z \G \h \R \X \p{…} \v`、字元類別裡的 `[`、`&&`、`\b`、`\S`、開頭沒跳脫的 `]`、沒跳脫的 `{`。

另外，不定長度量詞不可以巢狀（`(a+)+`），而且每個 regex 都要通過 ReDoS 壓力測試（§6）。`tools/validate.py` 會檢查以上所有規則。

## 3. 解析

### 3.1 輸入

`Message(channel, sender, title, body, received_ms)`。`received_ms` 是 Unix epoch 毫秒。通知信的內文如果是 HTML，先用 §4 轉成文字。

要比對的文字 `text` = `title + "\n" + body`，超過 16384 個 Unicode code point 時只取前 16384 個（使用端可以調整上限）。

### 3.2 選規則

依序看每條規則（目錄依路徑排序，目錄內依檔案順序）：

1. `channel` 相同，而且 `sender` regex 在 `message.sender` 裡找得到；
2. 有 `title` regex 的話，在 `message.title` 裡找得到；
3. 依序對 `text` 搜尋每個 pattern，取第一個命中。每個擷取群組有值（不是沒參與比對）時，去掉兩端的空白（Unicode White_Space），存到對應欄位；**同一個欄位以先存的為準**（看 pattern 的順序，不是文字裡的順序）；
4. `amount` 能解析（§3.3）就命中，產生結果；否則換下一條規則。

都沒有命中就沒有結果。

### 3.3 數字

去掉 `,` 和 `，` 之後必須完全符合 `[0-9]+(\.[0-9]+)?`，否則視為沒抓到。整數部分去掉多餘的前導 0（`0050` → `50`、`00.50` → `0.50`），小數部分照原樣（`20.50` 還是 `20.50`）。`amount`、`original_amount` 還必須大於 0；`balance` 可以是 0。

### 3.4 幣別

擷取到的值先查別名表（完全相符，再試轉大寫）：

| 寫法 | 代碼 |
| --- | --- |
| `NT$` `NTD` `TWD` `新臺幣` `新台幣` `台幣` `臺幣` `元` | TWD |
| `US$` `USD` `美元` | USD |
| `JPY` `日圓` `日幣` `円` | JPY |

查不到時，轉大寫後是三個 ASCII 字母就直接用；否則視為沒抓到。`currency` 沒抓到時用規則的 `currency`；`original_currency` 沒抓到就是 `null`。

### 3.5 `datetime`

在擷取到的值裡搜尋 `年[/-.年]月[/-.月]日[日]`，後面可接 `時:分[:秒]`。年份 2–3 位數視為民國年（加 1911）。沒有時間就算 12:00:00。日期不存在（2 月 30 日、25 時、0 年）視為沒抓到。精確度：有秒是 `second`、有時分是 `minute`、只有日期是 `day`。

### 3.6 `month`、`day`、`hour`、`minute`

沒有 `datetime`（或解析失敗）時使用。這幾個欄位只接受 ASCII 數字，否則視為沒抓到。`day` 必填；`hour` 預設 12、`minute` 預設 0。缺的年份（或年和月）從收到的時間推回去：

- 有 `month`：依序試「收到那年」「前一年」；
- 沒有 `month`：依序試「收到那個月」「前一個月」；

取第一個存在、而且不晚於「收到時間 + 24 小時」的日期。都不行就視為沒抓到。精確度：有 `hour` 是 `minute`，否則是 `day`。

### 3.7 時間

本地時間一律以 UTC+8 轉成 epoch（台灣從 1980 年起沒有夏令時間）。§3.5、§3.6 都沒抓到時間時，用 `received_ms`，`time_source` 是 `received`、`time_precision` 是 `second`；否則 `time_source` 是 `message`。

### 3.8 輸出

| 欄位 | 說明 |
| --- | --- |
| `rule` | 命中的規則 id |
| `provider` | 提供者 id（舊格式是 `null`） |
| `type` | 規則的 `type` |
| `amount` | 十進位字串（§3.3） |
| `currency` | ISO 4217 |
| `merchant` | 擷取到的店家；空的就用規則的 `merchant` |
| `card4` | 擷取到的值，沒有就是 `null` |
| `time` | ISO 8601，到秒，`+08:00`（`2026-11-12T13:14:05+08:00`） |
| `time_ms` | epoch 毫秒 |
| `time_source` | `message` 或 `received` |
| `time_precision` | `second`、`minute`、`day` |
| `instrument`、`reversal`、`category` | 規則的值，沒有就是 `null` |
| `balance`、`original_amount`、`original_currency` | 擷取到的值（§3.3、§3.4），沒有就是 `null` |

### 3.9 其他函式

- **recognize**：第一條 `channel`、`sender` 對得上的規則的提供者 id（不看標題和內文），都沒有就是 `null`。解析沒結果但這裡有值，表示「應該是某家的通知，但規則抓不到」，使用端可以提示使用者貢獻樣本。
- **explain**：除錯用。對每條 `channel`、`sender` 對得上的規則，列出 `title_matched`、每個 pattern 的 `matched` 和擷取到的 `groups`（去過空白，沒參與比對的群組是 `null`；pattern 沒命中時是空物件）、這條規則能不能產生結果（`amount`）、是不是被採用（`selected`），以及 `recognized` 和最後的 `result`。`python -m raclette dump`、Kotlin `./gradlew dumpSamples`、`node js/dist/cli.js dump` 輸出的就是每個樣本的 explain，CI 用它比對三種實作。
- **dedup_key**：`<provider>|<type>|<currency>|<金額去掉小數尾端的 0>`，用來把可能是同一筆的交易分組。
- **same_transaction(a, b, window_minutes = 30)**：`dedup_key` 相同、`reversal` 相同、`card4` 相同或其中一邊是 `null`，而且時間相差不超過 `window_minutes`；其中一邊的 `time_precision` 是 `day` 時改成比較是不是同一天（台灣時間）。
- **gmail_query**：所有 email 規則的 `gmail_query` 用括號包起來、以 ` OR ` 連接。
- **push_packages**：所有推播規則的 `match.package`（規則檔裡的原始 regex），去重後排序。

## 4. HTML 轉文字

通知信要先轉成文字再解析。規則假設信件是用這個方式轉出來的，所以使用端應該用參考實作的 `html_to_text`，而不是自己的轉換器。案例在 `conformance/html_to_text.json`。

1. 依序掃描。`<!--` 到 `-->` 是註解，去掉（沒有結尾就去掉到最後）。`<!…>`、`<?…>`（以及 `</!…>`）去掉到 `>`。
2. `<` 或 `</` 後面接 ASCII 字母才是標籤，否則 `<` 是一般文字。標籤名稱是後面連續的 ASCII 英數字（不分大小寫）；標籤結束在下一個不在引號（`"` 或 `'`）裡的 `>`，沒有就到最後。
3. `script`、`style`、`head`、`template` 的開始標籤：連同內容去掉到對應的結束標籤（`</名稱` 後面不是英數字），沒有就去掉到最後。
4. 標籤輸出：`br` → 換行；`tr` 開始 → 換行、`tr` 結束 → ` |`；`td`、`th` 開始 → ` | `；下列區塊元素的開始和結束標籤 → 換行：`address article aside blockquote caption center dd div dl dt fieldset figcaption figure footer form h1–h6 header hr li main nav ol p pre section table tbody tfoot thead ul`。其他標籤不輸出。
5. 標籤之間的文字：先解碼實體，再刪掉 U+200B U+200C U+200D U+2060 U+FEFF U+034F U+00AD，然後把連續的 HTML 空白（空白、`\t`、`\n`、`\r`、`\f`）合併成一個空白。
6. 實體：`&名稱;`（名稱最長 32 字元）只認這些：`amp lt gt quot apos nbsp ensp emsp thinsp zwnj zwj shy copy reg trade yen middot bull hellip ndash mdash lsquo rsquo ldquo rdquo laquo raquo times divide`；`&#十進位;`、`&#x十六進位;`（最多 8 位數），0、超過 U+10FFFF、代理字元變成 U+FFFD。其他的照原樣保留。
7. 整理：U+00A0 換成空白；每一行把連續的空白和 `\t` 合併成一個空白、去掉頭尾空白；連續三個以上的換行換成兩個；去掉頭尾的換行。

## 5. 遮罩

把一則真實通知改成可以公開的樣本（`redact`、`to_sample`）。案例在 `conformance/redact.json`，用固定的數字序列取代亂數。

標題和內文分別依序套用下列替換。替換好的片段會先換成佔位字元，後面的步驟不會再改到它：

| 順序 | 比對（regex 都是 ASCII 語意） | 換成 | 類別 |
| --- | --- | --- | --- |
| 1 | Email | `someone@example.com`；通知信寄件者自己的網域照原樣 | `email` |
| 2 | 手機 `09xx[- ]xxx[- ]xxx` | `0900-000-000`（分隔符號照原樣） | `phone` |
| 3 | 身分證 `[A-Z][1289]` + 8 位數字 | `A000000000` | `national_id` |
| 4 | `驗證碼／認證碼／OTP／動態密碼` 後 10 字內的 4–8 位數字 | 同樣長度的 0 | `otp` |
| 5 | 數字和遮罩字元 `* ＊ ● •`（可用 `-` 連接）組成、兩者都有的片段 | 最後一段數字換成 `1234` 靠右補 0，其他數字段換成 0 | `account` |
| 6 | `末四碼／末4碼／後四碼／後4碼／末四位／尾號` 後的 4 位數字 | `1234` | `card4` |
| 7 | 前面是 `NT$ US$ TWD USD JPY 新臺幣 新台幣 台幣 日圓 $` 的數字 | 同樣格式的隨機數字 | `amount` |
| 8 | 後面接 `元` 的數字 | 同上 | `amount` |
| 9 | 有千分位的數字（`1,350`） | 同上 | `amount` |
| 10 | 5 位以上的連續數字 | `1234` 靠右補 0 | `account` |
| 11 | 2–3 個漢字後面接 `先生／小姐／女士` | `○○○` | `name` |
| 12 | `戶名／姓名／收款人／付款人／持卡人：` 後的 2–4 個漢字 | `○○○` | `name` |

隨機數字：每個數字位數換成亂數，第一位是 `d % 9 + 1`（不會是 0），千分位和小數點照原樣。

`to_sample` 輸出 `{"sample": {name, observed, message, expected}, "replaced": {類別: 次數}, "notes": [...]}`：`observed` 是收到時間的年-月；`expected` 是用目前的規則解析遮罩後的通知，必填欄位加上非 `null` 的 `instrument reversal balance original_amount original_currency category`，沒命中就是 `null`。

**日期、時間、店家不會自動更動**，請自己看過（見 [SAMPLES.md](SAMPLES.md)）。

## 6. ReDoS 壓力測試

對每個 regex：前綴 = 空字串，加上從規則檔原始 regex 抽出的每一段字面字串（跳脫的符號算字面，其他跳脫和特殊符號當作分隔）；重複單位 = `1`、空白、`|`、`a`、`1,`、`\n`、`*`、`：`、`$`、`新臺幣`、`日`、`。`、`/`、`1 `、`| `。輸入 = 前綴 + 重複單位 × 10000 + `\u0000`。每個輸入搜尋一次，最慢的一次不可超過 100 ms。三種引擎都要跑（`tools/redos_check.py`、Kotlin `RedosTest`、JS `redos.test.mjs`）。

## 7. 版本

- `schema_version` 只在改變既有欄位意義、移除欄位、或改變引擎行為時才加一。新增選填欄位不升版。
- 實作看到不認得的 `schema_version` 必須報錯，不可以猜。
- 升版時參考實作至少在一個版本內同時支援新舊版。
- repo 的版本（`VERSION`）用 semver；1.0 之前，新增規則或欄位是 minor，修正是 patch。
