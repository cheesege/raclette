# Raclette 規則格式規格（schema_version 1）

這份文件定義規則檔、樣本檔的格式，以及解析引擎的行為。Python（`python/`）和 Kotlin（`kotlin/`）兩個參考實作都照這份規格寫；其他語言的實作只要通過 `rules/` 和 `conformance/` 底下所有樣本，就算符合規格。

文中「必須」「不可」是規範性的要求，「建議」不是。

## 1. 檔案

| 檔案 | 位置 | Schema |
| --- | --- | --- |
| 規則檔 | `rules/<國家>/<提供者 id>/rules.json` | [`schema/rules.schema.json`](../schema/rules.schema.json) |
| 樣本檔 | 同目錄的 `samples.json` | [`schema/samples.schema.json`](../schema/samples.schema.json) |
| 打包檔 | release 附的 `raclette-rules.json` | 見 §1.3 |

所有檔案都是 UTF-8 JSON。`<國家>` 是 ISO 3166-1 alpha-2 小寫（`tw`），`<提供者 id>` 必須和檔案裡的 `provider.id` 一樣。

### 1.1 規則檔

```json
{
  "$schema": "../../../schema/rules.schema.json",
  "schema_version": 1,
  "provider": {
    "id": "obank",
    "name": "王道銀行",
    "name_en": "O-Bank",
    "country": "TW",
    "timezone": "Asia/Taipei"
  },
  "rules": [ … ]
}
```

| 欄位 | 必填 | 說明 |
| --- | --- | --- |
| `schema_version` | ✓ | 整數 `1` |
| `provider.id` | ✓ | `^[a-z0-9]+(_[a-z0-9]+)*$`，全 repo 唯一 |
| `provider.name` | ✓ | 當地語言的名稱 |
| `provider.name_en` | | 英文名稱 |
| `provider.country` | | ISO 3166-1 alpha-2 大寫 |
| `provider.timezone` | | IANA 時區，預設 `Asia/Taipei`；通知裡的日期時間用這個時區解讀 |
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
  "type": "expense"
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
| `currency` | | 通知裡抓不到幣別時用的 ISO 4217 代碼，預設 `TWD` |
| `merchant` | | 通知裡抓不到店家時用的文字，預設空字串 |
| `category` | | 建議分類（例如 `income/rebate`），使用端可以忽略 |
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

擷取群組的數量**必須**和 `fields` 的長度一樣。不需要的群組請用 `(?:…)`。

### 1.3 打包檔

```json
{"schema_version": 1, "version": "0.1.0", "license": "Apache-2.0", "source": "…", "providers": [<規則檔>, …]}
```

`providers` 依規則檔路徑排序。打包檔不含樣本。

### 1.4 舊格式（Parmesan）

`{"version": 1, "rules": [<規則>, …]}`：參考實作仍可載入，視為沒有提供者、時區 `Asia/Taipei`。新檔案不要用這個格式。

### 1.5 樣本檔

```json
{
  "$schema": "../../../schema/samples.schema.json",
  "schema_version": 1,
  "samples": [
    {
      "name": "王道推播：簽帳卡刷卡",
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
        "time": "2026-11-12T13:14:05+08:00"
      }
    }
  ]
}
```

- 時間一律是 ISO 8601 **而且帶時區**。
- `expected` 是 `null` 表示「不應該被任何規則命中」。
- `expected` 必填 `rule type amount currency merchant card4 time`；`category`、`time_source` 選填，沒寫就不比對。
- `amount` 是十進位字串，不用千分位、不用科學記號。
- 每個樣本都是拿**整個根目錄的所有規則**來跑（`rules/` 或 `conformance/`），不只自己那家。

## 2. Regex 方言

規則裡的 regex 必須落在 Python `re` 和 Java `java.util.regex` 意義相同的子集，並用下列語意解讀：

- `\d \w \s \b` 是 **ASCII** 語意（`\d` = `[0-9]`，全形數字不算）。Python 用 `re.ASCII`；Java 預設就是。
- `.` 不比對 `\n`，其他字元都比對；`$` 比對字串結尾或結尾的 `\n` 前面；不支援多行模式。Java 用 `Pattern.UNIX_LINES`。
- `match.from`、`match.package` 不分大小寫，只限 ASCII 字母（Java 不加 `UNICODE_CASE`）；其他 regex 分大小寫。
- 一律用「搜尋」（`re.search` / `Matcher.find`），不是整串比對；要錨定請自己寫 `^`、`$`。

**可以用**：字面字元、`.`、字元類別 `[…]`、`[^…]`、`\d \D \w \W \s \S \b \B \n \r \t \f`、`\uXXXX`、`\xXX`、跳脫的符號（`\$`、`\.`…）、群組 `( )`、`(?: )`、前後查看 `(?= ) (?! ) (?<= ) (?<! )`、量詞 `* + ? {n} {n,} {n,m}` 和它們的懶惰版本、`|`、`^`、`$`。

**不可以用**：具名群組、反向參照、inline flag（`(?i)`）、atomic group、佔有量詞、`\A \Z \z \G \h \R \X \p{…} \v`、字元類別裡的 `[`、`&&`、`\b`、沒跳脫的 `{`。

另外，不定長度量詞不可以巢狀（`(a+)+`、`(?:\s*x)*`），而且每個 regex 都要通過 ReDoS 壓力測試（§5）。`tools/validate.py` 會檢查以上所有規則。

## 3. 解析

### 3.1 輸入

`Message(channel, sender, title, body, received_ms)`。`received_ms` 是 Unix epoch 毫秒。

要比對的文字 `text` = `title + "\n" + body`，超過 16384 個 Unicode code point 時只取前 16384 個（使用端可以調整上限）。

### 3.2 選規則

依序看每條規則（目錄依路徑排序，目錄內依檔案順序）：

1. `channel` 相同；
2. `sender` regex 在 `message.sender` 裡找得到；
3. 有 `title` regex 的話，在 `message.title` 裡找得到；
4. 依序對 `text` 搜尋每個 pattern，取第一個命中。每個擷取群組有值（不是沒參與比對）時，去掉兩端的空白（Unicode White_Space），存到對應欄位；**同一個欄位以先存的為準**（看 pattern 的順序，不是文字裡的順序）；
5. `amount` 能解析（§3.3）就命中，產生結果；否則換下一條規則。

都沒有命中就沒有結果。

### 3.3 金額

去掉 `,` 和 `，` 之後必須完全符合 `[0-9]+(\.[0-9]+)?`，而且大於 0，否則視為沒抓到。輸出保留原本的小數位數（`20.50` 還是 `20.50`）。

### 3.4 幣別

擷取到的值先查別名表（完全相符，再試轉大寫）：

| 寫法 | 代碼 |
| --- | --- |
| `NT$` `NTD` `TWD` `新臺幣` `新台幣` `台幣` `臺幣` `元` | TWD |
| `US$` `USD` `美元` | USD |
| `JPY` `日圓` `日幣` `円` | JPY |

查不到時，轉大寫後是三個 ASCII 字母就直接用；否則（或沒抓到）用規則的 `currency`。

### 3.5 `datetime`

在擷取到的值裡搜尋 `年[/-.年]月[/-.月]日[日]`，後面可接 `時:分[:秒]`。年份 2–3 位數視為民國年（加 1911）。沒有時間就算 12:00:00。日期不存在（2 月 30 日、25 時）視為沒抓到。

### 3.6 `month`、`day`、`hour`、`minute`

沒有 `datetime`（或解析失敗）時使用。`day` 必填；`hour` 預設 12、`minute` 預設 0。缺的年份（或年和月）從收到的時間推回去：

- 有 `month`：依序試「收到那年」「前一年」；
- 沒有 `month`：依序試「收到那個月」「前一個月」；

取第一個存在、而且不晚於「收到時間 + 24 小時」的日期。都不行就視為沒抓到。

### 3.7 時間與時區

本地時間用 `provider.timezone`（使用端可以覆寫）轉成 epoch。夏令時間空缺的時間往後推一個空缺長度，重疊的時間取較早的那個（Python `fold=0`、Java `atZone` 的預設行為）。

§3.5、§3.6 都沒抓到時間時，用 `received_ms`，`time_source` 是 `received`；否則是 `message`。

### 3.8 輸出

| 欄位 | 說明 |
| --- | --- |
| `rule` | 命中的規則 id |
| `provider` | 提供者 id（舊格式是 `null`） |
| `type` | 規則的 `type` |
| `amount` | 十進位字串 |
| `currency` | ISO 4217 |
| `merchant` | 擷取到的店家；空的就用規則的 `merchant` |
| `card4` | 擷取到的值，沒有就是 `null` |
| `time` | ISO 8601，到秒，帶時區（`2026-11-12T13:14:05+08:00`） |
| `time_ms` | epoch 毫秒 |
| `time_source` | `message` 或 `received` |
| `category` | 規則的 `category`，沒有就是 `null` |

這也是 `python -m raclette dump` 和 Kotlin `./gradlew dumpSamples` 的輸出格式，CI 用它比對兩邊的結果。

## 4. 版本

- `schema_version` 只在改變既有欄位意義、移除欄位、或改變引擎行為時才加一。新增選填欄位不升版。
- 實作看到不認得的 `schema_version` 必須報錯，不可以猜。
- 升版時參考實作至少在一個版本內同時支援新舊版。
- repo 的版本（`VERSION`）用 semver：新增或修改規則是 minor，修正錯誤是 patch，`schema_version` 升版是 major。

## 5. ReDoS 壓力測試

對每個 regex：前綴 = 空字串，加上從 regex 原始碼抽出的每一段字面字串（跳脫的符號算字面，其他跳脫和特殊符號當作分隔）；重複單位 = `1`、空白、`|`、`a`、`1,`、`\n`、`*`、`：`、`$`、`新臺幣`、`日`、`。`、`/`、`1 `、`| `。輸入 = 前綴 + 重複單位 × 10000 + `\u0000`。每個輸入搜尋一次，最慢的一次不可超過 100 ms。Python 和 JVM 都要跑（`tools/redos_check.py`、`RedosTest`）。
