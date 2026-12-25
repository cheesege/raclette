# 貢獻

只收台灣的銀行與支付 App。

## 回報通知

1. 在[線上測試頁](https://cheesege.github.io/raclette/)貼上通知，按「做成樣本」。
2. 檢查日期、時間、店家（這些不會自動遮罩，見 [docs/SAMPLES.md](docs/SAMPLES.md)）。
3. 貼到「新增銀行／App」Issue。

指令版：`python -m raclette redact --rules rules < message.json`（HTML 信件加 `--html`）。

## 新增或修改規則

1. 規則放 `rules/<id>/rules.json`，樣本放同目錄的 `samples.json`。可以從 `rules/obank/` 複製。格式見 [docs/SPEC.md](docs/SPEC.md)。
2. 每條規則至少一個命中的樣本（寫 `observed`），最好再加一個不該命中的反例（`"expected": null`）。
3. 通知信先用 `html_to_text()` 轉成文字再放進樣本。
4. 格式改版時新增樣本，不要刪舊的。
5. 樣本必須[去識別化](docs/SAMPLES.md)。

regex 只能用 Python、Java、JavaScript 共通的語法（[SPEC §2](docs/SPEC.md#2-regex-方言)），`tools/validate.py` 會檢查。避免 `\s*(X)?\s*`、`(.+?)\s*` 這類寫法，長輸入下很慢，CI 的 ReDoS 測試會擋。

## 開發

需要 [uv](https://docs.astral.sh/uv/)；Kotlin 需要 JDK 17+，JavaScript 需要 Node.js 18+。

```bash
uv run --project python python tools/scan_pii.py
uv run --project python python tools/validate.py
uv run --project python python tools/redos_check.py
uv run --project python pytest python/tests tools/tests
(cd kotlin && ./gradlew test)
(cd js && npm ci && npm test)
```

改引擎時三種實作要一起改，並更新 SPEC、在 `conformance/` 加案例。CI 會比對三者的輸出，並在 Android 模擬器上跑全部樣本。

## 授權

送出 PR 即同意以 [Apache-2.0](LICENSE) 授權你的貢獻。不需要 CLA，建議用 `git commit -s` 加上 [DCO](https://developercertificate.org/)。
