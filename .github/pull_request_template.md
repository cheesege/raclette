## 這個 PR 做了什麼

<!-- 例如：新增國泰世華信用卡刷卡通知信的規則；修正台新推播新格式 -->

## 檢查清單

- [ ] 樣本都已經[去識別化](https://github.com/cheesege/raclette/blob/main/docs/SAMPLES.md)：卡號帳號只留假的末四碼、金額日期已改、沒有姓名電話 Email 地址、店家沒有透露住處
- [ ] 每條新增或修改的規則都有會命中的樣本，並寫了 `observed`
- [ ] 有至少一個不該命中的反例（OTP、對帳單、行銷通知等），或說明為什麼沒有
- [ ] 本機跑過 `tools/scan_pii.py`、`tools/validate.py`（或等 CI）
- [ ] 我同意以 Apache-2.0 授權這個貢獻（建議 `git commit -s`）

## 補充

<!-- 通知是從哪個管道收到的（推播／通知信）、App 版本、有沒有其他格式變化 -->
