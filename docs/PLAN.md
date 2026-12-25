# Raclette 規劃

> Raclette — 從銀行與支付 App 的通知刮出交易資料的社群規則（台灣優先）
>
> 名字由來：raclette 來自法文 *racler*（刮），把融化的那層起司刮下來，就像從通知裡刮出有用的資訊；和 Parmesan Ledger 同一個起司系列。

這份文件是第一版的規劃，也記錄當初為什麼這樣決定。規則格式的正式規格見 [SPEC.md](SPEC.md)。

## 1. 範圍

**要做的：一則通知 → 一筆結構化交易資訊。**

輸入是一則訊息：

| 欄位 | 推播（push） | 通知信（email） |
| --- | --- | --- |
| `channel` | `push` | `email` |
| `sender` | App 套件名稱（`com.obank.tw.eb`） | 寄件者地址 |
| `title` | 通知標題 | 信件主旨 |
| `body` | 通知內文 | 信件轉成純文字後的內文 |
| `received` | 收到的時間 | 收到的時間 |

輸出（對不上任何規則就是「沒有結果」）：

- 金額（十進位字串，不用浮點數）、幣別（ISO 4217）
- 店家（抓不到時用規則指定的預設文字，例如「帳戶轉出」）
- 卡號／帳號末四碼
- 交易時間，以及時間是從通知裡解析出來（`message`）還是退回收到的時間（`received`）
- 類型：`expense`、`income`、`transfer`
- 命中的規則 id、提供者（銀行／App）id，選填的建議分類

**不做的（留在使用端）：**

- 末四碼 → 自己的帳戶對應、要記到哪個帳本
- 多來源合併／去重（同一筆刷卡同時有推播和通知信、刷卡和之後的扣款通知）
- 收件匣、確認流程、自動分類、匯率換算
- 讀取通知或信件本身（Android NotificationListener、Gmail API／Apps Script 等）
- 信件 HTML 轉文字：規則假設使用端已經轉成文字；HTML 表格轉成「`| 欄位 | 值 |`」的形式，所以 regex 一律允許 `|`、空白、冒號當分隔

## 2. 規則格式

### 2.1 和 Parmesan 現行格式的關係

Parmesan 的 `notify_rules.json`（`"version": 1`，12 條規則）已經在 Python 和 Kotlin 兩邊跑得很穩，所以 Raclette 的格式**沿用它的規則物件**，只在外面包一層「提供者」並把隱含的約定寫成規格：

| 項目 | Parmesan 現況 | Raclette schema_version 1 |
| --- | --- | --- |
| 版本欄位 | `"version": 1` | `"schema_version": 1`（舊的 `version` 仍可載入） |
| 檔案 | 一個大檔 | 每家銀行／App 一個目錄：`rules/<國家>/<提供者>/rules.json` |
| 提供者資訊 | 無 | `provider`：`id`、`name`、`name_en`、`country`、`timezone` |
| 時區 | 呼叫端傳入（預設 Asia/Taipei） | 檔案的 `provider.timezone`（預設 `Asia/Taipei`），呼叫端仍可覆寫 |
| regex 方言 | 隱含：兩邊剛好都能跑 | 明訂「可攜子集」，`\d \w \s \b` 一律是 ASCII 語意（Python 用 `re.ASCII`），驗證器擋掉不可攜的語法 |
| 寄件者比對 | Python 不分大小寫；Kotlin 不分大小寫且含 Unicode | 明訂只做 ASCII 不分大小寫，兩邊一致 |
| 欄位 | `amount currency merchant card4 datetime month day hour minute` | 相同 |
| `type` | 自由字串 | 列舉：`expense`、`income`、`transfer` |
| 規則 id | 自由字串 | `^[a-z0-9]+(_[a-z0-9]+)*$`，必須以提供者 id 加 `_` 開頭，全 repo 唯一 |
| `gmail_query`、`category`、`merchant`、`currency` | 有 | 保留，意義不變（`category` 只是建議，使用端可忽略） |
| 輸入長度 | 無上限 | 標題＋內文最多 16384 個字元（code point），超過截斷 |
| 輸出 | 無 `time_source`、`provider` | 新增 |
| 未知欄位 | 忽略 | JSON Schema 擋掉（防打錯字），`notes` 欄位給貢獻者寫備註 |

### 2.2 一個規則檔長這樣

```json
{
  "$schema": "../../../schema/rules.schema.json",
  "schema_version": 1,
  "provider": {"id": "obank", "name": "王道銀行", "name_en": "O-Bank", "country": "TW", "timezone": "Asia/Taipei"},
  "rules": [
    {
      "id": "obank_push_debit",
      "name": "王道銀行 簽帳卡刷卡（推播）",
      "channel": "push",
      "match": {"package": "^com\\.obank\\.tw\\.eb$"},
      "patterns": [
        {"regex": "簽帳金融卡(?:刷卡|國外)交易約?\\s*(新臺幣|新台幣|TWD|NT\\$)\\s*([\\d,]+(?:\\.\\d+)?)\\s*元", "fields": ["currency", "amount"]}
      ],
      "type": "expense"
    }
  ]
}
```

規格重點（詳見 SPEC.md）：

- regex 只用一般 `( )` 群組，`fields` 依序列出每個群組對應的欄位，群組數必須和 `fields` 一樣多。不用具名群組，因為 Python（`(?P<x>)`）和 Java（`(?<x>)`）寫法不同。
- 每個 pattern 依序套用在「標題＋換行＋內文」上，取第一個命中；同一個欄位以先抓到的為準。
- 規則依序比對：通道相同、寄件者 regex 找得到、（有的話）標題 regex 找得到，而且抓得到大於 0 的金額，才算命中；否則換下一條。
- 規則的順序：提供者目錄依路徑排序，目錄內依檔案順序。
- 日期沒有年份（甚至沒有月份）時，用 `month`、`day`、`hour`、`minute` 欄位，缺的年、月取「不晚於收到通知隔天」的最近一個。

### 2.3 JSON Schema 與驗證

- `schema/rules.schema.json`、`schema/samples.schema.json`（JSON Schema 2020-12）。規則檔開頭的 `$schema` 讓編輯器能自動補全、即時檢查。
- `tools/validate.py` 做 schema 檢查以外的語意檢查：regex 能編譯、群組數對得上、至少有一個 pattern 抓 `amount`、id 唯一且前綴正確、regex 只用可攜子集、沒有巢狀量詞等 ReDoS 風險寫法、每條規則都至少被一個樣本命中、每個提供者至少一個「不該命中」的反例（警告）。

### 2.4 向下相容

- `schema_version` 是整數。只加選填欄位、不改既有欄位意義時**不升版**；要改語意或移除欄位才升版，並且參考實作在至少一個版本內同時支援新舊版。
- 參考實作載入時看到不認得的 `schema_version` 就直接報錯，不猜。
- Parmesan 現行的 `{"version": 1, "rules": [...]}` 檔案兩邊都還能載入（視為沒有提供者、時區 Asia/Taipei），讓 Parmesan 可以分階段切換。
- 搬移時改寫了 7 個 regex。其中 5 個是 ReDoS 壓力測試抓到的：「`\s*(幣別)?\s*`」（兩個 `\s*` 夾一個可有可無的群組，長空白會退化成平方時間）改成「`\s*(?:(幣別)\s*)?`」，涵蓋王道現金回饋、提款、轉出推播和台新 Account Link 金額；台新 Account Link「合作機構」的「`[|\s：:]*([^|\n]+?)\s*(?:\||\n)`」會退化成三次方，改成「開頭不是空白、後面貪婪」的 `([^|\n\s：:][^|\n]*)`。另外 2 個是同樣寫法的預防性修改（王道刷卡扣款「在哪刷卡」、LINE Bank 店家）。擷取到的值兩端空白本來就會去掉，所以結果不變；差別只在這幾條不再要求值後面一定要接 `|`、換行或「。」，比原本寬鬆一點。現有樣本全部驗證過。
- 擷取值去空白的範圍明訂為 Unicode White_Space（Python 的 `strip()` 和 Kotlin 的 `trim()` 內建範圍不同）；金額明訂必須是 `[0-9]+(\.[0-9]+)?`（Python 的 `Decimal` 會接受 `1_000`、全形數字，Java 不一定）。

## 3. 目錄結構

```
raclette/
├── rules/                      # 社群維護的規則：每家銀行／App 一個目錄，規則和樣本放一起
│   └── tw/
│       ├── obank/              # 王道銀行
│       │   ├── rules.json
│       │   └── samples.json    # 去識別化的樣本，也是這家的測試
│       ├── taishin/            # 台新銀行
│       ├── linepay/            # LINE Pay
│       └── linebank/           # LINE Bank
├── conformance/                # 引擎行為的一致性測試（虛構的「範例銀行」，不是真實格式）
│   └── example_bank/{rules.json,samples.json}
├── schema/                     # JSON Schema
├── python/                     # Python 參考實作（套件 raclette，零執行期相依）
├── kotlin/                     # Kotlin 參考實作（純 JVM 函式庫，Android 可用）
├── tools/                      # validate.py、scan_pii.py、redos_check.py、bundle.py、cross_check.py
├── docs/                       # PLAN.md、SPEC.md、SAMPLES.md（樣本去識別化指南）
└── .github/                    # CI、PR 範本、Issue 範本
```

樣本放在規則旁邊的理由：審 PR 時一眼看得到「規則改了什麼、哪些樣本證明它對」；之後有人回報某家格式變了，也只要動同一個目錄。

所有樣本都會拿「全部規則」來跑，而不是只跑自己那家，這樣也能抓到兩家規則互相搶同一則通知的情況。

## 4. 參考實作

兩個實作行為完全一樣，由同一套樣本保證：

- **Kotlin**（`kotlin/`）：純 JVM 函式庫，只依賴 `kotlinx-serialization-json`，編譯成 JVM 11 bytecode，Android 可直接用；時間用 `java.time`（Android API 26 以上，或開 core library desugaring）。
- **Python**（`python/`）：套件 `raclette`，Python 3.11 以上，只用標準函式庫。

API 兩邊對應：

| | Python | Kotlin |
| --- | --- | --- |
| 載入目錄／單檔／打包檔 | `raclette.load(path)` | `Raclette.load(File)` |
| 從字串載入 | `raclette.loads(text)` | `Raclette.loads(String)` |
| 解析 | `raclette.parse(rules, Message(...))` | `Raclette.parse(rules, Message(...))` |

CI 的一致性檢查：

1. Python 和 Kotlin 各自把 `rules/` 和 `conformance/` 底下**所有樣本**跑一遍，和樣本裡的 `expected` 比對。
2. 兩邊各自把每個樣本的完整輸出（含 `time_source`、`provider` 這類樣本沒寫的欄位）輸出成同一個格式的 JSON，`tools/cross_check.py` 逐筆比對，有任何不同就失敗。
3. 兩邊各自跑同一套 ReDoS 壓力輸入，超過時間上限就失敗（見下一節）。

## 5. 安全與隱私

### 5.1 樣本去識別化

樣本來自真實通知，但**只保留格式**。貢獻者要做的（詳見 [SAMPLES.md](SAMPLES.md)）：

- 卡號、帳號只留遮罩和末四碼，末四碼改成 `1234`、`5678` 之類的假數字；訂單編號、交易序號改成全 0 或 `X`。
- 金額、日期、時間改掉（但保留格式：有沒有千分位、幾位數、有沒有秒）。
- 姓名、電話、Email、地址、身分證字號整個換掉或刪掉。
- 店家可以保留連鎖品牌名稱，但不要留能看出住哪、常去哪的分店名稱。
- 不要附截圖、原始信件、`.eml`。

### 5.2 CI 個資偵測（`tools/scan_pii.py`）

掃 repo 裡所有 `.json`、`.md`、`.yml`，**錯誤**（CI 失敗）：

- 13–19 位、通過 Luhn 檢查的數字（信用卡號），允許中間有空白或 `-`
- 連續 10 位以上的數字（帳號、電話、身分證等）
- 台灣身分證／居留證號格式（一個英文字母加九位數字）
- 台灣手機號碼（`09xx-xxx-xxx`）
- 內文裡的 Email（`example.com`、`.example`、`.test`、`.invalid` 和該樣本寄件者的網域除外）

全部同一個數字（例如 `0000000000000000`）視為明顯的假資料，不報錯。

**警告**（只提示，審 PR 時人工看）：看起來像「姓名＋先生／小姐」的稱呼、「戶名：」後面接人名、有路／街／號的地址。

### 5.3 ReDoS

- **靜態檢查**（`validate.py`）：擋掉巢狀量詞（`(a+)+` 這類）、反向參照。
- **執行時間上限**（`tools/redos_check.py` 和 Kotlin 的 `RedosTest`）：每個 regex 對一組固定產生的惡意輸入（從 regex 抽出字面字串，後面接 1 萬個 `1`、空白、`|` 等重複字元）各跑一次，每次超過 100 ms 就失敗。Python 和 JVM 的 regex 引擎回溯行為不同，所以兩邊都要跑。
- **執行期**：輸入截斷到 16384 個字元。Python 的 `re` 和 Android 的 regex（ICU，內部會先把輸入轉成字串）都沒有辦法中途中斷，所以參考實作不做執行期逾時；建議使用端在背景執行緒解析。之後如果需要，可以讓 Python 在有安裝 `regex` 套件時改用它的 `timeout`。

### 5.4 使用端建議

- **打包固定版本的規則**：用 release 附的 `raclette-rules.json`（或 git submodule 固定在某個 tag），不要在執行期從 `main` 抓最新規則。規則是會影響記帳結果的程式碼，應該跟著 App／伺服器的版本一起測試、一起發布。
- 規則的寄件者比對只是「這則通知像是某家銀行發的」，不是驗證；釣魚信也可能偽造寄件者。Email 使用端應該另外檢查 SPF／DKIM，推播使用端只信任系統提供的套件名稱。
- 解析結果應該進收件匣讓使用者確認，而不是直接入帳。

## 6. 貢獻流程

- `CONTRIBUTING.md`：送 PR 即同意以 Apache-2.0 授權你的貢獻（規則、樣本、程式碼都是）；建議 commit 加 DCO `Signed-off-by`（`git commit -s`），不需要簽 CLA。
- `.github/pull_request_template.md`：勾選清單（去識別化、樣本、測試）。
- `.github/ISSUE_TEMPLATE/new-provider.md`：沒空寫規則的人可以只貢獻去識別化樣本。

**新增一家銀行／App 要交：**

1. `rules/<國家>/<提供者 id>/rules.json`：至少一條規則。
2. 同目錄的 `samples.json`：每條規則至少一個命中的樣本；建議至少一個不該命中的反例（例如 OTP、對帳單、行銷通知）。
3. 本機跑 `tools/validate.py`、`tools/scan_pii.py`、兩邊的測試都通過（CI 也會跑）。

修改既有規則時，原本的樣本必須繼續通過；格式改版就新增樣本，不要刪舊的（舊格式的通知可能還會收到）。

## 7. Parmesan 之後怎麼改成引用（另外的工作，這次不動 Parmesan）

**引用方式：用 release 的固定版本打包檔，不用 submodule。**

- `parmesan-server`：把 `raclette` Python 套件當相依（`uv add "raclette @ git+https://github.com/cheesege/raclette@v0.1.0#subdirectory=python"`，之後上 PyPI 就改用版本號），規則用同版本 release 的 `raclette-rules.json`，放在 `src/parmesan_server/` 取代現在的 `notify_rules.json`。`notify_rules.py` 改成薄薄一層：把 Raclette 的結果轉成 Parmesan 的 `Parsed`（分類 key 對應、`gmail_query` 組合）。
- `parmesan-app`：Kotlin 函式庫先用 JitPack（`com.github.cheesege:raclette:v0.1.0`）或 includeBuild，之後上 Maven Central；`app/src/main/defaults/notify_rules.json` 換成同版本的 `raclette-rules.json`。`NotifyRules.kt` 同樣改成轉接層。
- 兩邊各自的 `test_notify_rules.py`、`NotifyRulesTest.kt` 改成只測轉接層；規則本身的測試交給 Raclette。
- 升級 Raclette 時兩邊一起升，CI 檢查兩邊打包的規則版本一樣。
- 如果之後 Parmesan 要讓使用者自訂規則，自訂規則用同一個格式，排在 Raclette 規則前面。

為什麼不用 submodule：submodule 會把整個 repo（樣本、工具）拉進來，而且 App 和伺服器還是得各自複製一份規則檔；固定版本的打包檔只有一個檔案、有版本號、容易比對。

**Parmesan「收集通知樣本」加「匯出成 PR 格式並遮罩」**：

1. App 收集到的通知旁邊加「匯出給 Raclette」按鈕。
2. 自動遮罩：連續 5 位以上的數字只留末四碼並改成 `1234`；金額換成隨機但同位數、同千分位格式的數字；日期時間平移；Email、電話換成假的；其他字面不動。
3. 輸出成 Raclette `samples.json` 的一筆樣本（`expected` 用目前規則的解析結果預填，沒命中就留空讓人補），讓使用者看過、手動再改，然後複製或分享出去貼到 PR／Issue。
4. 遮罩邏輯之後可以搬進 Raclette 當成工具（`tools/redact.py` 與 Kotlin 版本），讓其他 App 也能用。

## 8. 分階段工作清單

**第一階段（這次，v0.1.0）**

- [x] 規格（SPEC.md）、JSON Schema（規則、樣本）
- [x] 從 Parmesan 搬移 12 條規則、4 個提供者；樣本 21 個（19 個來自 Parmesan 已去識別化的那份，把能看出地點的店家名稱換掉；另加 2 個虛構的反例）
- [x] 一致性測試 22 個案例（虛構的範例銀行：跨年、跨月、金額為 0 換下一條規則、全形數字、時區等）
- [x] Python 參考實作與測試
- [x] Kotlin 參考實作與測試
- [x] 驗證器、個資偵測、ReDoS 檢查、打包工具、兩邊輸出比對
- [x] GitHub Actions CI；tag 時自動發 release 並附 `raclette-rules.json`
- [x] README（繁中為主附英文）、LICENSE、NOTICE、CONTRIBUTING、PR 範本、Issue 範本

**第二階段**

- [ ] 發 v0.1.0 release；Python 套件上 PyPI、Kotlin 函式庫上 Maven Central（或先用 JitPack）
- [ ] Parmesan 改成引用 Raclette（server、app 各一個 PR）
- [ ] Parmesan「匯出成 PR 格式並遮罩」；遮罩工具搬進 Raclette
- [ ] 補常見台灣銀行與支付：國泰世華、中國信託、玉山、台北富邦、永豐、街口、全支付、悠遊付等（需要社群提供樣本）
- [ ] Android 上（ICU regex）也跑一次全部樣本的 instrumented test

**第三階段**

- [ ] 通知信 HTML 轉文字的參考做法（讓規則不必遷就各家轉換器）
- [ ] 一則通知多筆交易、退款／取消的表示方式（可能需要 schema_version 2）
- [ ] 其他國家（目錄已經按國家分）
- [ ] 線上規則測試頁（貼一則通知，看哪條規則命中、抓到什麼）
