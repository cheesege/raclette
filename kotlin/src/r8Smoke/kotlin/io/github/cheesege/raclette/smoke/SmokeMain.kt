package io.github.cheesege.raclette.smoke

import io.github.cheesege.raclette.Message
import io.github.cheesege.raclette.Raclette

/** R8 混淆後執行：Raclette 類別被改名後，bundled() 還是要讀得到規則、解析得出結果 */
fun main() {
    // 不能用 Class.forName("…")：R8 看到常數字串會當成反射而保留原本的名稱
    val name = Raclette::class.java.name
    check(name != "io.github.cheesege.raclette" + ".Raclette") { "Raclette 沒有被改名，這個測試沒有意義（檢查 r8Smoke 的規則）" }
    val rules = Raclette.bundled()
    check(rules.isNotEmpty()) { "bundled() 是空的" }
    val got = Raclette.parse(rules, Message("push", "com.obank.tw.eb", "王道銀行 O-Bank", "您有O-Bank簽帳金融卡刷卡交易新臺幣210元", 0L))
    check(got?.amount == "210") { "解析結果不對：$got" }
    println("R8 混淆後（Raclette → $name）：${rules.size} 條規則，解析出 ${got!!.amount} 元")
}
