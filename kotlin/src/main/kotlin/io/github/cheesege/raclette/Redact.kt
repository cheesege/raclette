package io.github.cheesege.raclette

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.SecureRandom
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * 遮罩：把一則真實通知改成可以公開的樣本（docs/SPEC.md §5、docs/SAMPLES.md）。
 *
 * 依序套用替換，已經替換過的片段不會再被後面的規則改到。日期、時間、店家不會自動改，請自己看過。
 * 和 python/、js/ 的實作逐字對應，案例在 conformance/redact.json。
 */
public object Redact {
    public data class Result(val message: Message, val replaced: Map<String, Int>)

    private const val OPEN = ''
    private const val CLOSE = ''
    private val PROTECTED = Pattern.compile("([-]+)")

    private val EMAIL = Pattern.compile("""[A-Za-z0-9._%+-]+@((?:[A-Za-z0-9-]+\.)+[A-Za-z]{2,})""")
    private val MOBILE = Pattern.compile("""(?<![0-9])09[0-9]{2}([- ]?)[0-9]{3}([- ]?)[0-9]{3}(?![0-9])""")
    private val NATIONAL_ID = Pattern.compile("""(?<![A-Za-z0-9])[A-Z][1289][0-9]{8}(?![0-9])""")
    private val OTP = Pattern.compile("""(驗證碼|認證碼|OTP|動態密碼)([^0-9\n]{0,10})([0-9]{4,8})""")
    private val MASKED = Pattern.compile("""[0-9*＊●•]+(?:-[0-9*＊●•]+)*""")
    private val LAST_FOUR = Pattern.compile("""(末四碼|末4碼|後四碼|後4碼|末四位|尾號)([ \t:：(（]*)([0-9]{4})(?![0-9])""")
    private const val NUM = """[0-9][0-9,]*(?:\.[0-9]+)?"""
    private val AMOUNT_BEFORE = Pattern.compile("""(NT\$|US\$|TWD|USD|JPY|新臺幣|新台幣|台幣|日圓|\$)([ \t]*)($NUM)""")
    private val AMOUNT_AFTER = Pattern.compile("""(?<![0-9,.])($NUM)([ \t]*元)""")
    private val GROUPED = Pattern.compile("""(?<![0-9,.])[0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]+)?(?![0-9])""")
    private val LONG_DIGITS = Pattern.compile("[0-9]{5,}")
    private val NAME_TITLE = Pattern.compile("[一-鿿]{2,3}(?=[ \t]*(?:先生|小姐|女士))")
    private val NAME_FIELD = Pattern.compile("(戶名|姓名|收款人|付款人|持卡人)([ \t]*[:：][ \t]*)([一-鿿]{2,4})")
    private val DIGIT_RUNS = Pattern.compile("[0-9]+|[^0-9]+")

    private const val MASK_CHARS = "*＊●•"
    public val NOTES: List<String> = listOf("日期、時間、店家沒有自動更動，請自己確認是否會透露個人資訊")

    public fun randomDigits(): () -> Int {
        val random = SecureRandom()
        return { random.nextInt(10) }
    }

    /** 測試用：依序重複給 digits 裡的數字 */
    public fun cycleDigits(digits: String): () -> Int {
        var i = 0
        return { (digits[i++ % digits.length] - '0') }
    }

    /** 末段 n 位數字的假值：1234 靠右，前面補 0 */
    public fun fakeTail(n: Int): String = ("0".repeat(maxOf(0, n - 4)) + "1234").takeLast(n)

    private fun replace(p: Pattern, text: String, fn: (Matcher) -> String): String {
        val m = p.matcher(text)
        val out = StringBuilder()
        var last = 0
        while (m.find()) {
            out.append(text, last, m.start()).append(fn(m))
            last = m.end()
        }
        return out.append(text, last, text.length).toString()
    }

    private class Redactor(val digits: () -> Int) {
        val saved = mutableListOf<String>()
        val counts = sortedMapOf<String, Int>()

        /** 替換好的片段先換成看不見的佔位字元，後面的規則就不會再改到它 */
        fun keep(text: String, kind: String): String {
            counts[kind] = (counts[kind] ?: 0) + 1
            saved += text
            val idx = (saved.size - 1).toString().map { (0xE010 + (it - '0')).toChar() }.joinToString("")
            return "$OPEN$idx$CLOSE"
        }

        fun restore(text: String): String = replace(PROTECTED, text) { m ->
            saved[m.group(1).map { (it.code - 0xE010).toString() }.joinToString("").toInt()]
        }

        fun randomNumber(number: String): String {
            var first = true
            return number.map { c ->
                if (c in '0'..'9') {
                    val d = digits()
                    (if (first) d % 9 + 1 else d).also { first = false }.toString()
                } else {
                    c.toString()
                }
            }.joinToString("")
        }

        fun masked(token: String): String {
            if (token.none { it in MASK_CHARS } || token.none { it in '0'..'9' }) return token
            val groups = mutableListOf<String>()
            val m = DIGIT_RUNS.matcher(token)
            while (m.find()) groups += m.group()
            val lastDigits = groups.indices.last { groups[it][0] in '0'..'9' }
            val out = groups.mapIndexed { i, g ->
                when {
                    g[0] !in '0'..'9' -> g
                    i == lastDigits && i == groups.size - 1 -> fakeTail(g.length)
                    else -> "0".repeat(g.length)
                }
            }
            return keep(out.joinToString(""), "account")
        }

        fun text(input: String, senderDomain: String?): String {
            var t = input
            t = replace(EMAIL, t) { m ->
                if (senderDomain != null && m.group(1).lowercase() == senderDomain) m.group() else keep("someone@example.com", "email")
            }
            t = replace(MOBILE, t) { m -> keep("0900${m.group(1)}000${m.group(2)}000", "phone") }
            t = replace(NATIONAL_ID, t) { keep("A000000000", "national_id") }
            t = replace(OTP, t) { m -> m.group(1) + m.group(2) + keep("0".repeat(m.group(3).length), "otp") }
            t = replace(MASKED, t) { m -> masked(m.group()) }
            t = replace(LAST_FOUR, t) { m -> m.group(1) + m.group(2) + keep("1234", "card4") }
            t = replace(AMOUNT_BEFORE, t) { m -> m.group(1) + m.group(2) + keep(randomNumber(m.group(3)), "amount") }
            t = replace(AMOUNT_AFTER, t) { m -> keep(randomNumber(m.group(1)), "amount") + m.group(2) }
            t = replace(GROUPED, t) { m -> keep(randomNumber(m.group()), "amount") }
            t = replace(LONG_DIGITS, t) { m -> keep(fakeTail(m.group().length), "account") }
            t = replace(NAME_TITLE, t) { keep("○○○", "name") }
            t = replace(NAME_FIELD, t) { m -> m.group(1) + m.group(2) + keep("○○○", "name") }
            return t
        }
    }

    /** 回傳遮罩後的通知，以及每一類替換了幾處 */
    @JvmOverloads
    public fun redact(m: Message, digits: () -> Int = randomDigits()): Result {
        val r = Redactor(digits)
        val domain = if (m.channel == "email" && '@' in m.sender) m.sender.substringAfterLast('@').lowercase() else null
        val title = r.text(m.title, domain)
        val body = r.text(m.body, domain)
        return Result(m.copy(title = r.restore(title), body = r.restore(body)), r.counts.toMap())
    }

    private val EXPECTED_KEYS = listOf("rule", "type", "amount", "currency", "merchant", "card4", "time")
    private val OPTIONAL_KEYS = listOf("instrument", "reversal", "balance", "original_amount", "original_currency", "category")

    /** 遮罩後做成一筆 samples.json 的樣本；expected 用目前的規則預填，沒命中就是 null */
    @JvmOverloads
    public fun toSample(rules: List<Rule>, m: Message, digits: () -> Int = randomDigits()): JsonObject {
        val (red, counts) = redact(m, digits)
        val got = Raclette.parse(rules, red)?.toJson()
        return buildJsonObject {
            put(
                "sample",
                buildJsonObject {
                    put("name", "（請填寫：哪一家、什麼通知、有什麼特別的地方）")
                    put("observed", Raclette.formatTime(m.receivedMs).substring(0, 7))
                    put(
                        "message",
                        buildJsonObject {
                            put("channel", red.channel)
                            put("sender", red.sender)
                            put("title", red.title)
                            put("body", red.body)
                            put("received", Raclette.formatTime(red.receivedMs))
                        },
                    )
                    if (got == null) {
                        put("expected", JsonNull)
                    } else {
                        put(
                            "expected",
                            JsonObject(
                                EXPECTED_KEYS.associateWith { got[it]!! } +
                                    OPTIONAL_KEYS.filter { got[it] != JsonNull }.associateWith { got[it]!! },
                            ),
                        )
                    }
                },
            )
            put("replaced", JsonObject(counts.mapValues { JsonPrimitive(it.value) }))
            put("notes", buildJsonArray { NOTES.forEach { add(JsonPrimitive(it)) } })
        }
    }
}
