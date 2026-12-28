package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.add
import java.io.File
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.regex.Pattern

/** 規則檔格式不對 */
public class RuleException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

public data class Message(
    /** email | push */
    val channel: String,
    /** email：寄件者地址；push：App 套件名稱 */
    val sender: String,
    /** email：主旨；push：通知標題 */
    val title: String,
    val body: String,
    val receivedMs: Long,
)

public data class Provider(
    val id: String,
    val name: String,
    val nameEn: String? = null,
)

public class Rule internal constructor(
    public val id: String,
    public val name: String,
    public val channel: String,
    /** email：寄件者；push：App 套件名稱（給使用端先過濾不相關的通知） */
    public val sender: Pattern,
    public val title: Pattern?,
    internal val patterns: List<Pair<Pattern, List<String>>>,
    public val provider: Provider?,
    public val type: String,
    public val currency: String,
    /** 通知裡抓不到店家時用的文字（例如「帳戶轉出」） */
    public val merchant: String,
    public val instrument: String?,
    public val reversal: String?,
    /** 建議分類；使用端可以忽略 */
    public val category: String?,
    /** 只有 email 規則用：Gmail 搜尋條件 */
    public val gmailQuery: String?,
) {
    public fun senderMatches(m: Message): Boolean = m.channel == channel && sender.matcher(m.sender).find()

    public fun titleMatches(m: Message): Boolean = title == null || title.matcher(m.title).find()

    public fun matches(m: Message): Boolean = senderMatches(m) && titleMatches(m)

    override fun toString(): String = "Rule($id)"
}

public data class Parsed(
    val ruleId: String,
    val providerId: String?,
    val type: String,
    /** 十進位字串（canonicalNumber） */
    val amount: String,
    val currency: String,
    val merchant: String,
    val card4: String?,
    val timeMs: Long,
    /** message：時間是從通知裡解析出來的；received：通知裡沒有，用收到的時間 */
    val timeSource: String,
    /** second | minute | day：通知裡的時間精確到哪裡（received 算 second） */
    val timePrecision: String,
    val instrument: String? = null,
    val reversal: String? = null,
    val balance: String? = null,
    val originalAmount: String? = null,
    val originalCurrency: String? = null,
    val category: String? = null,
) {
    val amountDecimal: BigDecimal get() = BigDecimal(amount)

    /** 跨語言比對用的標準輸出（tools/cross_check.py） */
    public fun toJson(): JsonObject = buildJsonObject {
        put("rule", ruleId)
        put("provider", providerId)
        put("type", type)
        put("amount", amount)
        put("currency", currency)
        put("merchant", merchant)
        put("card4", card4)
        put("time", Raclette.formatTime(timeMs))
        put("time_ms", timeMs)
        put("time_source", timeSource)
        put("time_precision", timePrecision)
        put("instrument", instrument)
        put("reversal", reversal)
        put("balance", balance)
        put("original_amount", originalAmount)
        put("original_currency", originalCurrency)
        put("category", category)
    }
}

/**
 * 通知 → 交易資訊的解析引擎。行為定義在 docs/SPEC.md，和 python/、js/ 的實作逐字對應。
 *
 * regex 只用一般的 ( ) 群組，`fields` 列出每個群組對應的欄位；pattern 依序套用在「標題＋換行＋內文」上，
 * 同一個欄位以先找到的為準。regex 用 java.util.regex 預設的 ASCII 語意（\d \w \s \b），加上 UNIX_LINES
 * 讓 `.`、`$` 只把 \n 當換行，和 Python 的 re 一樣。
 */
public object Raclette {
    public const val SCHEMA_VERSION: Int = 1
    public const val DEFAULT_CURRENCY: String = "TWD"

    /** 台灣從 1980 年起都是 UTC+8、沒有夏令時間，所以直接用固定時差 */
    public val TAIPEI: ZoneOffset = ZoneOffset.ofHours(8)

    /** 標題＋換行＋內文最多幾個字元（code point），超過的部分不看 */
    public const val MAX_INPUT_CHARS: Int = 16384

    public val FIELDS: Set<String> = setOf(
        "amount", "currency", "merchant", "card4", "datetime", "month", "day", "hour", "minute",
        "balance", "original_amount", "original_currency",
    )
    public val TYPES: Set<String> = setOf("expense", "income", "transfer")
    public val INSTRUMENTS: Set<String> = setOf("credit_card", "debit_card", "account", "e_wallet")
    public val REVERSALS: Set<String> = setOf("refund", "cancellation")

    /** 通知裡常見的幣別寫法 → ISO 4217 */
    private val CURRENCY_ALIASES = mapOf(
        "NT$" to "TWD", "NTD" to "TWD", "TWD" to "TWD", "新臺幣" to "TWD", "新台幣" to "TWD", "台幣" to "TWD", "臺幣" to "TWD", "元" to "TWD",
        "US$" to "USD", "USD" to "USD", "美元" to "USD",
        "JPY" to "JPY", "日圓" to "JPY", "日幣" to "JPY", "円" to "JPY",
    )

    /** 擷取到的值去掉兩端的這些字元（Unicode White_Space）；兩種語言內建的 trim 範圍不一樣，所以明確列出 */
    private const val WHITESPACE =
        "\t\n\u000b\u000c\r \u0085         " +
            "        　"

    private const val FLAGS = Pattern.UNIX_LINES
    private val DATE = Pattern.compile(asciiRegex("""(\d{2,4})[/\-.年](\d{1,2})[/\-.月](\d{1,2})日?(?:\s*(\d{1,2}):(\d{2})(?::(\d{2}))?)?"""), FLAGS)
    private val ISO_CURRENCY = Pattern.compile("[A-Z]{3}")
    private val NUMBER = Pattern.compile("""([0-9]+)(\.[0-9]+)?""")
    private val ISO_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx")

    // ---------- 載入 ----------

    /** 載入一個規則檔、打包檔，或一個目錄底下所有的 rules.json（依路徑排序） */
    public fun load(path: File): List<Rule> {
        if (!path.isDirectory) return loads(path.readText(), path.path)
        val rules = ruleFiles(path).flatMap { loads(it.readText(), it.path) }
        checkUnique(rules)
        return rules
    }

    /** 函式庫附的規則在 jar 裡的位置（絕對路徑：類別被 R8／ProGuard 改名、搬 package 也讀得到） */
    public const val BUNDLED_RESOURCE: String = "/io/github/cheesege/raclette/raclette-rules.json"

    /** 函式庫附的規則（建置時打包進 jar，和函式庫同一個版本） */
    public fun bundled(): List<Rule> {
        val stream = Raclette::class.java.getResourceAsStream(BUNDLED_RESOURCE)
            ?: throw RuleException("這個建置沒有附規則，請用 loads() 載入 raclette-rules.json")
        return loads(stream.bufferedReader().use { it.readText() }, "raclette-rules.json")
    }

    public fun ruleFiles(root: File): List<File> =
        root.walk().filter { it.isFile && it.name == "rules.json" }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
            .toList()

    public fun loads(json: String, source: String = "<string>"): List<Rule> {
        val data = try {
            Json.parseToJsonElement(json)
        } catch (e: IllegalArgumentException) {
            throw RuleException("$source：JSON 格式錯誤（${e.message}）", e)
        }
        if (data !is JsonObject) throw RuleException("$source：最外層要是物件")
        val rules = when {
            "providers" in data -> {
                checkVersion(data, source)
                data.array("providers", source).flatMap { document(it.obj(source), source) }
            }
            "schema_version" in data -> document(data, source)
            (data["version"] as? JsonPrimitive)?.intOrNull == 1 -> data.array("rules", source).map { rule(it.obj(source), null, source) }
            else -> throw RuleException("$source：缺少 schema_version")
        }
        checkUnique(rules)
        return rules
    }

    private fun checkVersion(data: JsonObject, source: String) {
        val v = (data["schema_version"] as? JsonPrimitive)?.intOrNull
        if (v != SCHEMA_VERSION) throw RuleException("$source：不支援的 schema_version ${data["schema_version"]}")
    }

    private fun document(data: JsonObject, source: String): List<Rule> {
        checkVersion(data, source)
        val p = data["provider"]?.obj(source) ?: throw RuleException("$source：缺少 provider")
        val provider = Provider(id = p.str("id", source), name = p.str("name", source), nameEn = p.optStr("name_en"))
        return data.array("rules", source).map { rule(it.obj(source), provider, source) }
    }

    private fun checkUnique(rules: List<Rule>) {
        val seen = mutableSetOf<String>()
        for (r in rules) if (!seen.add(r.id)) throw RuleException("規則 id 重複：${r.id}")
    }

    internal fun rule(r: JsonObject, provider: Provider?, source: String = "<string>"): Rule {
        val id = r.str("id", source)
        val where = "$source 規則 $id"
        val channel = r.str("channel", where)
        if (channel != "email" && channel != "push") throw RuleException("$where：channel 要是 email 或 push")
        val type = r.optStr("type") ?: "expense"
        if (type !in TYPES) throw RuleException("$where：不認得的 type $type")
        for ((key, allowed) in listOf("instrument" to INSTRUMENTS, "reversal" to REVERSALS)) {
            val v = r.optStr(key)
            if (v != null && v !in allowed) throw RuleException("$where：不認得的 $key $v")
        }
        val patterns = r.array("patterns", where).map { p ->
            val o = p.obj(where)
            val regex = compile(o.str("regex", where), 0, where)
            val fields = o.array("fields", where).map { (it as? JsonPrimitive)?.contentOrNull ?: throw RuleException("$where：fields 要是字串") }
            val unknown = fields.filter { it !in FIELDS }
            if (unknown.isNotEmpty()) throw RuleException("$where：不認得的欄位 ${unknown.sorted()}")
            val groups = regex.matcher("").groupCount()
            if (groups != fields.size) throw RuleException("$where：群組數（$groups）和 fields（${fields.size}）對不上")
            regex to fields
        }
        if (patterns.none { "amount" in it.second }) throw RuleException("$where：沒有任何 pattern 抓 amount")
        val match = r["match"]?.obj(where) ?: throw RuleException("$where：缺少 match")
        val sender = match.optStr(if (channel == "email") "from" else "package")?.takeIf { it.isNotEmpty() }
            ?: throw RuleException("$where：match 缺少 ${if (channel == "email") "from" else "package"}")
        val title = match.optStr(if (channel == "email") "subject" else "title")?.takeIf { it.isNotEmpty() }
        return Rule(
            id = id,
            name = r.str("name", where),
            channel = channel,
            // 只做 ASCII 不分大小寫（不加 UNICODE_CASE），和 Python 的 re.IGNORECASE | re.ASCII 一樣
            sender = compile(sender, Pattern.CASE_INSENSITIVE, where),
            title = title?.let { compile(it, 0, where) },
            patterns = patterns,
            provider = provider,
            type = type,
            currency = r.optStr("currency") ?: DEFAULT_CURRENCY,
            merchant = r.optStr("merchant").orEmpty(),
            instrument = r.optStr("instrument"),
            reversal = r.optStr("reversal"),
            category = r.optStr("category"),
            gmailQuery = r.optStr("gmail_query"),
        )
    }

    private const val ASCII_SPACE = "\\t\\n\\x0B\\f\\r "
    private const val ASCII_WORD = "A-Za-z0-9_"

    /**
     * 把 `\d \w \s \b`（和大寫版本）換成明確的 ASCII 寫法。
     * Android 的 regex（ICU）把這些當成 Unicode：`\b` 會把中文字當成字元、`\s` 會吃全形空白；
     * JDK 18 以前的 `\b` 也一樣。
     */
    internal fun asciiRegex(source: String): String {
        val out = StringBuilder()
        var inClass = false
        var i = 0
        while (i < source.length) {
            val c = source[i]
            if (c == '\\' && i + 1 < source.length) {
                val next = source[i + 1]
                i += 2
                val set = when (next.lowercaseChar()) {
                    'd' -> "0-9"
                    'w' -> ASCII_WORD
                    's' -> ASCII_SPACE
                    else -> null
                }
                when {
                    set != null && next.isUpperCase() -> out.append("[^").append(set).append(']')
                    set != null -> out.append(if (inClass) set else "[$set]")
                    !inClass && next == 'b' -> out.append("(?:(?<=[$ASCII_WORD])(?![$ASCII_WORD])|(?<![$ASCII_WORD])(?=[$ASCII_WORD]))")
                    !inClass && next == 'B' -> out.append("(?:(?<=[$ASCII_WORD])(?=[$ASCII_WORD])|(?<![$ASCII_WORD])(?![$ASCII_WORD]))")
                    else -> out.append(c).append(next)
                }
                continue
            }
            if (inClass) {
                if (c == ']') inClass = false
            } else if (c == '[') {
                inClass = true
                out.append(c)
                i++
                if (i < source.length && source[i] == '^') out.append(source[i++])
                // 開頭的 ] 是字元，不是結尾（validate.py 不允許，這裡只是不要解析錯）
                if (i < source.length && source[i] == ']') out.append(source[i++])
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun compile(pattern: String, flags: Int, where: String): Pattern = try {
        Pattern.compile(asciiRegex(pattern), flags or FLAGS)
    } catch (e: IllegalArgumentException) {
        throw RuleException("$where：regex 有誤（${e.message}）：$pattern", e)
    }

    /** 所有 email 規則的 Gmail 搜尋條件合起來（OR） */
    public fun gmailQuery(rules: List<Rule>): String =
        rules.filter { it.channel == "email" && it.gmailQuery != null }.joinToString(" OR ") { "(${it.gmailQuery})" }

    /** 推播規則的套件名稱 regex（給 NotificationListener 先過濾不相關的通知） */
    public fun pushPackages(rules: List<Rule>): List<String> =
        rules.filter { it.channel == "push" }.map { it.sender.pattern() }.toSortedSet().toList()

    // ---------- 解析 ----------

    private fun input(m: Message, max: Int) = truncate("${m.title}\n${m.body}", max)

    /** 套用規則的每個 pattern；回傳抓到的欄位，以及每個 pattern 的比對紀錄（給 explain） */
    private fun capture(rule: Rule, text: String): Pair<Map<String, String>, JsonArray> {
        val found = mutableMapOf<String, String>()
        val trace = buildJsonArray {
            for ((regex, fields) in rule.patterns) {
                val hit = regex.matcher(text)
                val matched = hit.find()
                val groups = buildJsonObject {
                    if (matched) {
                        fields.forEachIndexed { i, name ->
                            val v = hit.group(i + 1)?.trim { it in WHITESPACE }
                            put(name, v)
                            if (v != null && name !in found) found[name] = v
                        }
                    }
                }
                add(buildJsonObject { put("matched", matched); put("groups", groups) })
            }
        }
        return found to trace
    }

    private fun result(rule: Rule, found: Map<String, String>, receivedMs: Long): Parsed? {
        val amount = parseAmount(found["amount"]) ?: return null
        val hit = parseDateTime(found["datetime"]) ?: dateTimeFromParts(found, receivedMs)
        return Parsed(
            ruleId = rule.id,
            providerId = rule.provider?.id,
            type = rule.type,
            amount = amount,
            currency = normalizeCurrency(found["currency"]) ?: rule.currency,
            merchant = found["merchant"]?.takeIf { it.isNotEmpty() } ?: rule.merchant,
            card4 = found["card4"],
            timeMs = hit?.first ?: receivedMs,
            timeSource = if (hit != null) "message" else "received",
            timePrecision = hit?.second ?: "second",
            instrument = rule.instrument,
            reversal = rule.reversal,
            balance = canonicalNumber(found["balance"]),
            originalAmount = parseAmount(found["original_amount"]),
            originalCurrency = normalizeCurrency(found["original_currency"]),
            category = rule.category,
        )
    }

    /** 第一條對得上而且抓得到金額的規則；都對不上回傳 null */
    @JvmOverloads
    public fun parse(rules: List<Rule>, m: Message, maxInputChars: Int = MAX_INPUT_CHARS): Parsed? {
        val text = input(m, maxInputChars)
        for (rule in rules) {
            if (!rule.matches(m)) continue
            return result(rule, capture(rule, text).first, m.receivedMs) ?: continue
        }
        return null
    }

    /**
     * 寄件者對得上哪個提供者（不看標題和內文）。parse() 沒結果但這裡有，
     * 表示「應該是某家的通知，但規則抓不到」：可以提示使用者貢獻樣本。
     */
    public fun recognize(rules: List<Rule>, m: Message): String? =
        rules.firstOrNull { it.senderMatches(m) }?.let { it.provider?.id ?: it.id }

    /** 除錯用：每條寄件者對得上的規則，標題、每個 pattern 有沒有命中、抓到什麼 */
    @JvmOverloads
    public fun explain(rules: List<Rule>, m: Message, maxInputChars: Int = MAX_INPUT_CHARS): JsonObject {
        val text = input(m, maxInputChars)
        var result: Parsed? = null
        val traces = buildJsonArray {
            for (rule in rules) {
                if (!rule.senderMatches(m)) continue
                val (found, patterns) = capture(rule, text)
                val titleOk = rule.titleMatches(m)
                val got = if (titleOk) result(rule, found, m.receivedMs) else null
                val selected = result == null && got != null
                if (selected) result = got
                add(
                    buildJsonObject {
                        put("rule", rule.id)
                        put("title_matched", titleOk)
                        put("patterns", patterns)
                        put("amount", got?.amount)
                        put("selected", selected)
                    },
                )
            }
        }
        return buildJsonObject {
            put("recognized", recognize(rules, m))
            put("rules", traces)
            put("result", result?.toJson() ?: JsonNull)
        }
    }

    /** 以 code point 計算長度（和 Python 的字串一樣），不切開代理對 */
    internal fun truncate(text: String, max: Int): String =
        if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))

    /** 去掉千分位後必須是「數字[.數字]」；整數部分去掉多餘的前導 0，小數部分照原樣 */
    public fun canonicalNumber(value: String?): String? {
        if (value.isNullOrEmpty()) return null
        val hit = NUMBER.matcher(value.replace(",", "").replace("，", ""))
        if (!hit.matches()) return null
        return hit.group(1).trimStart('0').ifEmpty { "0" } + (hit.group(2) ?: "")
    }

    /** canonicalNumber，而且大於 0 */
    public fun parseAmount(value: String?): String? = canonicalNumber(value)?.takeIf { BigDecimal(it).signum() > 0 }

    public fun normalizeCurrency(value: String?): String? {
        val v = value?.trim { it in WHITESPACE }?.takeIf { it.isNotEmpty() } ?: return null
        val up = v.uppercase()
        return CURRENCY_ALIASES[v] ?: CURRENCY_ALIASES[up] ?: up.takeIf { ISO_CURRENCY.matcher(it).matches() }
    }

    /**
     * YYYY/MM/DD[ HH:MM[:SS]]（也接受 - . 年月日）；2–3 位數的年份是民國年；沒有時間就算中午 12 點。
     * 回傳 (epoch ms, 精確度)
     */
    public fun parseDateTime(value: String?): Pair<Long, String>? {
        if (value.isNullOrEmpty()) return null
        val hit = DATE.matcher(value)
        if (!hit.find()) return null
        val y = hit.group(1)
        val year = y.toInt() + if (y.length <= 3) 1911 else 0
        val ms = epochMs(
            year,
            hit.group(2).toInt(),
            hit.group(3).toInt(),
            hit.group(4)?.toInt() ?: 12,
            hit.group(5)?.toInt() ?: 0,
            hit.group(6)?.toInt() ?: 0,
        ) ?: return null
        return ms to if (hit.group(6) != null) "second" else if (hit.group(4) != null) "minute" else "day"
    }

    /**
     * 沒有年份的日期：day 必有，month、hour、minute 選填（沒有時間算中午 12 點）。
     * 缺的年（或年、月）取「不晚於收到通知隔天」的最近一個：1 月收到 12 月 30 日的通知算去年。
     */
    public fun dateTimeFromParts(found: Map<String, String>, receivedMs: Long): Pair<Long, String>? {
        if ("day" !in found) return null
        // 只接受 ASCII 數字（toIntOrNull 也接受 +、其他語系的數字）；太大的數字當成不存在的日期
        if (listOf("day", "month", "hour", "minute").any { k -> found[k]?.let { v -> v.isEmpty() || v.any { it !in '0'..'9' } } == true }) return null
        fun int(key: String, default: Int): Int = found[key]?.let { it.toIntOrNull() ?: Int.MAX_VALUE } ?: default
        val day = int("day", 0)
        val month = if ("month" in found) int("month", 0) else null
        val hour = int("hour", 12)
        val minute = int("minute", 0)
        val received = Instant.ofEpochSecond(Math.floorDiv(receivedMs, 1000L)).atOffset(TAIPEI)
        val limit = receivedMs + 24 * 3600 * 1000L
        val candidates = if (month != null) {
            listOf(received.year to month, received.year - 1 to month)
        } else {
            val prev = if (received.monthValue > 1) received.year to received.monthValue - 1 else received.year - 1 to 12
            listOf(received.year to received.monthValue, prev)
        }
        for ((y, mo) in candidates) {
            val ms = epochMs(y, mo, day, hour, minute, 0) ?: continue
            if (ms <= limit) return ms to if ("hour" in found) "minute" else "day"
        }
        return null
    }

    /** 台灣時間 → epoch ms；不存在的日期時間回傳 null */
    public fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long? {
        if (year !in 1..9999) return null // Python 的 datetime 只接受 1–9999 年
        return try {
            LocalDateTime.of(year, month, day, hour, minute, second).toEpochSecond(TAIPEI) * 1000
        } catch (e: DateTimeException) {
            null
        }
    }

    public fun formatTime(ms: Long): String = Instant.ofEpochSecond(Math.floorDiv(ms, 1000L)).atOffset(TAIPEI).format(ISO_TIME)

    // ---------- 去重 ----------

    /** 可能是同一筆交易的候選分組用：提供者、類型、幣別、金額。同一組裡再用 sameTransaction() 確認 */
    public fun dedupKey(p: Parsed): String =
        "${p.providerId.orEmpty()}|${p.type}|${p.currency}|${BigDecimal(p.amount).stripTrailingZeros().toPlainString()}"

    /**
     * 推播和通知信、或同一則通知收到兩次，看起來是不是同一筆交易。
     * 同一提供者、類型、幣別、金額、退款／取消，末四碼相同或其中一邊沒有，
     * 時間相差不超過 windowMinutes（其中一邊只有日期時，比同一天）。
     */
    @JvmOverloads
    public fun sameTransaction(a: Parsed, b: Parsed, windowMinutes: Int = 30): Boolean {
        if (dedupKey(a) != dedupKey(b) || a.reversal != b.reversal) return false
        if (a.card4 != null && b.card4 != null && a.card4.isNotEmpty() && b.card4.isNotEmpty() && a.card4 != b.card4) return false
        if (a.timePrecision == "day" || b.timePrecision == "day") return localDate(a.timeMs) == localDate(b.timeMs)
        return Math.abs(a.timeMs - b.timeMs) <= windowMinutes * 60 * 1000L
    }

    private fun localDate(ms: Long) = Instant.ofEpochSecond(Math.floorDiv(ms, 1000L)).atOffset(TAIPEI).toLocalDate()

    // ---------- JSON 小工具 ----------

    private fun JsonElement.obj(where: String): JsonObject = this as? JsonObject ?: throw RuleException("$where：要是物件")

    private fun JsonObject.array(key: String, where: String): JsonArray =
        this[key] as? JsonArray ?: throw RuleException("$where：缺少 $key 或不是陣列")

    private fun JsonObject.optStr(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    private fun JsonObject.str(key: String, where: String): String = optStr(key) ?: throw RuleException("$where：缺少 $key")
}
