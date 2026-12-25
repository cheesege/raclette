# Raclette 規劃

> Raclette — 從台灣的銀行與支付 App 的通知刮出交易資料的社群規則
>
> 名字由來：raclette 來自法文 *racler*（刮），把融化的那層起司刮下來，就像從通知裡刮出有用的資訊；和 Parmesan Ledger 同一個起司系列。

這份文件記錄範圍、做法和為什麼這樣決定。格式與行為的正式規格見 [SPEC.md](SPEC.md)。

## 1. 範圍

**只做台灣，只做「一則通知 → 一筆交易」。**

輸入是一則訊息（`channel` 推播／通知信、`sender` 套件名稱或寄件者、`title`、`body`、收到的時間），輸出是：金額（十進位字串）、幣別、店家、末四碼、時間（和它的來源、精確度）、類型、付款工具、退款／取消、餘額、國外交易的原始金額幣別、建議分類、命中的規則 id 和提供者。

**留在使用端的**：末四碼對應到哪個帳戶、記到哪個帳本、分類、多來源合併、收件匣與確認流程、讀取通知或信件本身。Raclette 提供輔助（`same_transaction()` 判斷重複、`recognize()` 偵測新格式、`html_to_text()` 統一信件轉文字），但不替使用端做決定。

**為什麼只做台灣**：維護者在台灣，樣本也只能從台灣的銀行收集；只做一個地區可以把時區（固定 UTC+8）、預設幣別、民國年這些假設寫死，格式和程式都更簡單。

## 2. 規則格式

### 2.1 從 Parmesan 現行格式的調整

Parmesan 的 `notify_rules.json`（`"version": 1`，12 條規則）已經在 Python 和 Kotlin 兩邊跑得很穩，所以 Raclette **沿用它的規則物件**，外面包一層「提供者」，並把隱含的約定寫成規格：

| 項目 | Parmesan 現況 | Raclette |
| --- | --- | --- |
| 版本欄位 | `"version": 1` | `"schema_version": 1`（舊格式仍可載入） |
| 檔案 | 一個大檔 | 每家一個目錄：`rules/<提供者>/rules.json`、`samples.json` |
| 時區 | 呼叫端傳入 | 固定 UTC+8 |
| regex 方言 | 隱含：兩邊剛好都能跑 | 明訂三種語言共通的子集，`\d \w \s \b` 一律 ASCII 語意 |
| `type` | 自由字串 | `expense`、`income`、`transfer` |
| `category` | Parmesan 自己的分類 key | 固定詞彙：`rebate interest dividend fee salary` |
| 新增 | | `instrument`（付款工具）、`reversal`（退款／取消）、`balance`、`original_amount`、`original_currency` 欄位 |
| 輸出 | | 新增 `provider`、`time_source`、`time_precision` |
| 樣本 | 本地時間 | 帶時區的 ISO 時間、`observed`（看到這個格式的年月） |
| 輸入長度 | 無上限 | 最多 16384 個字元 |

搬移時改寫了 7 個 regex：5 個是 ReDoS 壓力測試抓到的（「`\s*(幣別)?\s*`」兩個 `\s*` 夾一個可有可無的群組，長空白會退化成平方時間；台新「合作機構」的懶惰量詞接 `\s*` 會退化成三次方），2 個是同樣寫法的預防性修改。結果不變，只是這幾條不再要求值後面一定要接 `|`、換行或「。」。

### 2.2 驗證

- `schema/` 的 JSON Schema（編輯器可以自動補全）。
- `tools/validate.py`：regex 能編譯、群組數對得上、只用可攜子集、沒有巢狀量詞、id 唯一且前綴正確、每條規則都有命中的樣本、`observed` 不能太舊（超過 18 個月提醒）。

### 2.3 向下相容

只加選填欄位不升 `schema_version`；改語意或移除欄位才升版，參考實作在至少一個版本內同時支援新舊版。看到不認得的版本直接報錯。

## 3. 目錄結構

```
raclette/
├── rules/<提供者>/          # 規則（rules.json）和去識別化的樣本（samples.json）放一起
├── conformance/             # 一致性案例：引擎（虛構的範例銀行）、HTML 轉文字、遮罩
├── schema/                  # JSON Schema
├── python/  kotlin/  js/    # 三個參考實作
├── android/                 # 在 Android 模擬器上跑全部案例（Android 的 regex 是 ICU）
├── site/                    # 線上測試頁（GitHub Pages）
├── tools/                   # validate、scan_pii、redos_check、bundle、cross_check、build_site
└── docs/                    # 規劃、規格、去識別化指南、整合方式
```

所有樣本都拿「全部規則」來跑，這樣也能抓到兩家規則搶同一則通知。

## 4. 參考實作

| | Python | Kotlin | JavaScript |
| --- | --- | --- | --- |
| 環境 | 3.11+，零相依 | JVM 11+、Android API 26+，只依賴 kotlinx-serialization-json | ES2020，零相依；ESM 與 IIFE（Apps Script） |
| 附規則 | PyPI 版 `bundled()` | jar 內 `bundled()` | release 的 `raclette-rules.json` |
| 發布 | PyPI | JitPack | GitHub release |

三個實作的 API 對應（`parse`、`explain`、`recognize`、`html_to_text`、`redact`／`to_sample`、`same_transaction`…），CI 檢查：

1. 每個實作都跑 `rules/`、`conformance/` 的所有案例；
2. 三邊輸出每個樣本的完整 explain（含每條規則、每個 pattern 的比對過程），`tools/cross_check.py` 逐筆比對；
3. 三種 regex 引擎都跑 ReDoS 壓力測試；
4. Android 模擬器上再跑一次全部案例。

## 5. 安全與隱私

- **樣本去識別化**：[SAMPLES.md](SAMPLES.md)；遮罩工具自動換掉卡號帳號、金額、Email、手機、身分證、驗證碼、姓名。日期、時間、店家刻意不自動改——平移日期會改變「沒有年份的日期」的推算結果，店家也無法判斷哪些會透露住處，所以交給人看。
- **CI 個資偵測**（`tools/scan_pii.py`）：Luhn 卡號、10 位以上數字、身分證、手機、Email 是錯誤；姓名、地址是警告。
- **ReDoS**：靜態檢查加三種引擎的壓力測試；執行期截斷輸入。Python、Android 的 regex 都不能中途中斷，所以不做執行期逾時，建議在背景執行緒解析。
- **使用端**：打包固定版本的規則；寄件者比對不是驗證；結果先進收件匣。
- **線上測試頁**全部在瀏覽器裡執行，不送出任何資料。

## 6. 貢獻流程

- 最簡單：線上測試頁貼通知 → 做成遮罩後的樣本 → 貼到 Issue。
- 新增一家：`rules/<id>/rules.json` + `samples.json`，跑過驗證、個資偵測、測試（CI 也會跑）。
- 授權：送 PR 即同意以 Apache-2.0 授權，建議 DCO `Signed-off-by`，不需要 CLA。

## 7. Parmesan 之後怎麼改成引用

**用固定版本的套件與規則，不用 submodule**（submodule 會把樣本、工具都拉進來，App 和伺服器還是得各自複製規則檔）。

- Parmesan 的 `server/`：相依 PyPI 的 `raclette`，規則用 `raclette.bundled()`；`notify_rules.py` 改成轉接層：把 Raclette 的結果轉成 Parmesan 的 `Parsed`（`category` 的 `rebate` → `income/rebate`、`gmail_query()` 照用）。
- Parmesan 的 `app/`：JitPack 的 Kotlin 函式庫，規則用 `Raclette.bundled()`；`NotifyRules.kt` 改成轉接層，NotificationListener 用 `pushPackages()` 先過濾。
- 兩邊原本的規則測試改成只測轉接層；兩邊固定同一個 Raclette 版本。
- 使用者自訂規則（如果之後要做）用同一個格式，排在 Raclette 規則前面。
- **「收集通知樣本」加「匯出給 Raclette」**：用 `to_sample()` 遮罩並預填 expected，讓使用者看過、改過再分享到 Issue／PR。

## 8. 分階段工作清單

**v0.1.0**

- [x] 規格、JSON Schema、驗證器
- [x] 從 Parmesan 搬移 12 條規則、4 個提供者；樣本 21 個（19 個來自 Parmesan 已去識別化的那份，換掉能看出地點的店家；另加 2 個虛構的反例）。`observed` 先填 2026-11（Parmesan 收集樣本的時間）
- [x] 一致性案例：引擎 27 個、HTML 轉文字 22 個、遮罩 6 個
- [x] Python、Kotlin、JavaScript 參考實作；三方比對
- [x] 新欄位、HTML 轉文字、explain、recognize、去重、遮罩工具
- [x] 線上測試頁、Android 模擬器測試、整合文件
- [x] CI、release（附打包檔與 JS）、PyPI（`pip install raclette`）、JitPack

**接下來**

- [x] Parmesan 改成引用 Raclette；「匯出給 Raclette」（cheesege/parmesan#1）
- [ ] 補常見的台灣銀行與支付：國泰世華、中信、玉山、台北富邦、永豐、街口、全支付、悠遊付、iPASS MONEY（需要樣本）
- [ ] 一則通知多筆交易的表示方式（可能需要 schema_version 2）
- [ ] npm、Maven Central（有需要再說）
