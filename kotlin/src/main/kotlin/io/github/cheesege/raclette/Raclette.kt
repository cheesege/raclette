package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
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
    val country: String? = null,
    val timezone: String = Raclette.DEFAULT_TIMEZONE,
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
    /** 規則建議的分類；使用端可以忽略 */
    public val category: String?,
    /** 通知裡抓不到店家時用的文字（例如「帳戶轉出」） */
    public val merchant: String,
    /** 只有 email 規則用：Gmail 搜尋條件 */
    public val gmailQuery: String?,
) {
    public val timezone: String get() = provider?.timezone ?: Raclette.DEFAULT_TIMEZONE

    public fun matches(m: Message): Boolean =
        m.channel == channel && sender.matcher(m.sender).find() && (title == null || title.matcher(m.title).find())

    override fun toString(): String = "Rule($id)"
}

public data class Parsed(
    val ruleId: String,
    val providerId: String?,
    val type: String,
    val amount: BigDecimal,
    val currency: String,
    val merchant: String,
    val card4: String?,
    val timeMs: Long,
    /** message：時間是從通知裡解析出來的；received：通知裡沒有，用收到的時間 */
    val timeSource: String,
    val timezone: String,
    val category: String?,
) {
    /** 跨語言比對用的標準輸出（tools/cross_check.py） */
    public fun toJson(): JsonObject = buildJsonObject {
        put("rule", ruleId)
        put("provider", providerId)
        put("type", type)
        put("amount", amount.toPlainString())
        put("currency", currency)
        put("merchant", merchant)
        put("card4", card4)
        put("time", Raclette.formatTime(timeMs, timezone))
        put("time_ms", timeMs)
        put("time_source", timeSource)
        put("category", category)
    }
}

/**
 * 通知 → 交易資訊的解析引擎。行為定義在 docs/SPEC.md，和 python/ 的實作逐字對應。
 *
 * regex 只用一般的 ( ) 群組，`fields` 列出每個群組對應的欄位；pattern 依序套用在「標題＋換行＋內文」上，
 * 同一個欄位以先找到的為準。regex 用 java.util.regex 預設的 ASCII 語意（\d \w \s \b），加上 UNIX_LINES
 * 讓 `.`、`$` 只把 \n 當換行，和 Python 的 re 一樣。
 */
public object Raclette {
    public const val SCHEMA_VERSION: Int = 1
    public const val DEFAULT_TIMEZONE: String = "Asia/Taipei"
    public const val DEFAULT_CURRENCY: String = "TWD"

    /** 標題＋換行＋內文最多幾個字元（code point），超過的部分不看 */
    public const val MAX_INPUT_CHARS: Int = 16384

    public val FIELDS: Set<String> = setOf("amount", "currency", "merchant", "card4", "datetime", "month", "day", "hour", "minute")
    public val TYPES: Set<String> = setOf("expense", "income", "transfer")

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
    private val DATE = Pattern.compile("""(\d{2,4})[/\-.年](\d{1,2})[/\-.月](\d{1,2})日?(?:\s*(\d{1,2}):(\d{2})(?::(\d{2}))?)?""", FLAGS)
    private val ISO_CURRENCY = Pattern.compile("[A-Z]{3}")
    private val AMOUNT = Pattern.compile("""[0-9]+(?:\.[0-9]+)?""")
    private val ISO_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx")

    // ---------- 載入 ----------

    /** 載入一個規則檔、打包檔，或一個目錄底下所有的 rules.json（依路徑排序） */
    public fun load(path: File): List<Rule> {
        if (!path.isDirectory) return loads(path.readText(), path.path)
        val rules = ruleFiles(path).flatMap { loads(it.readText(), it.path) }
        checkUnique(rules)
        return rules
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
        val provider = Provider(
            id = p.str("id", source),
            name = p.str("name", source),
            nameEn = p.optStr("name_en"),
            country = p.optStr("country"),
            timezone = p.optStr("timezone") ?: DEFAULT_TIMEZONE,
        )
        try {
            ZoneId.of(provider.timezone) // 時區打錯直接報錯
        } catch (e: DateTimeException) {
            throw RuleException("$source：不認得的時區 ${provider.timezone}", e)
        }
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
            category = r.optStr("category"),
            merchant = r.optStr("merchant").orEmpty(),
            gmailQuery = r.optStr("gmail_query"),
        )
    }

    private fun compile(pattern: String, flags: Int, where: String): Pattern = try {
        Pattern.compile(pattern, flags or FLAGS)
    } catch (e: IllegalArgumentException) {
        throw RuleException("$where：regex 有誤（${e.message}）：$pattern", e)
    }

    /** 所有 email 規則的 Gmail 搜尋條件合起來（OR） */
    public fun gmailQuery(rules: List<Rule>): String =
        rules.filter { it.channel == "email" && it.gmailQuery != null }.joinToString(" OR ") { "(${it.gmailQuery})" }

    // ---------- 解析 ----------

    /** 第一條對得上而且抓得到金額的規則；都對不上回傳 null。zone 給了就蓋過規則檔的時區 */
    @JvmOverloads
    public fun parse(rules: List<Rule>, m: Message, zone: String? = null, maxInputChars: Int = MAX_INPUT_CHARS): Parsed? {
        val text = truncate("${m.title}\n${m.body}", maxInputChars)
        for (rule in rules) {
            if (!rule.matches(m)) continue
            val found = mutableMapOf<String, String>()
            for ((regex, fields) in rule.patterns) {
                val hit = regex.matcher(text)
                if (!hit.find()) continue
                fields.forEachIndexed { i, name ->
                    val value = hit.group(i + 1)
                    if (value != null && name !in found) found[name] = value.trim { it in WHITESPACE }
                }
            }
            val amount = parseAmount(found["amount"]) ?: continue
            val tz = zone ?: rule.timezone
            val timeMs = parseDateTime(found["datetime"], tz) ?: dateTimeFromParts(found, m.receivedMs, tz)
            return Parsed(
                ruleId = rule.id,
                providerId = rule.provider?.id,
                type = rule.type,
                amount = amount,
                currency = normalizeCurrency(found["currency"]) ?: rule.currency,
                merchant = found["merchant"]?.takeIf { it.isNotEmpty() } ?: rule.merchant,
                card4 = found["card4"],
                timeMs = timeMs ?: m.receivedMs,
                timeSource = if (timeMs != null) "message" else "received",
                timezone = tz,
                category = rule.category,
            )
        }
        return null
    }

    /** 以 code point 計算長度（和 Python 的字串一樣），不切開代理對 */
    internal fun truncate(text: String, max: Int): String =
        if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))

    /** 去掉千分位後必須是「數字[.數字]」，而且大於 0 */
    public fun parseAmount(value: String?): BigDecimal? {
        if (value.isNullOrEmpty()) return null
        val plain = value.replace(",", "").replace("，", "")
        if (!AMOUNT.matcher(plain).matches()) return null
        return BigDecimal(plain).takeIf { it.signum() > 0 }
    }

    public fun normalizeCurrency(value: String?): String? {
        val v = value?.trim { it in WHITESPACE }?.takeIf { it.isNotEmpty() } ?: return null
        val up = v.uppercase()
        return CURRENCY_ALIASES[v] ?: CURRENCY_ALIASES[up] ?: up.takeIf { ISO_CURRENCY.matcher(it).matches() }
    }

    /** YYYY/MM/DD[ HH:MM[:SS]]（也接受 - . 年月日）；2–3 位數的年份是民國年；沒有時間就算中午 12 點 */
    public fun parseDateTime(value: String?, zone: String): Long? {
        if (value.isNullOrEmpty()) return null
        val hit = DATE.matcher(value)
        if (!hit.find()) return null
        val y = hit.group(1)
        val year = y.toInt() + if (y.length <= 3) 1911 else 0
        return epochMs(
            year,
            hit.group(2).toInt(),
            hit.group(3).toInt(),
            hit.group(4)?.toInt() ?: 12,
            hit.group(5)?.toInt() ?: 0,
            hit.group(6)?.toInt() ?: 0,
            zone,
        )
    }

    /**
     * 沒有年份的日期：day 必有，month、hour、minute 選填（沒有時間算中午 12 點）。
     * 缺的年（或年、月）取「不晚於收到通知隔天」的最近一個：1 月收到 12 月 30 日的通知算去年。
     */
    public fun dateTimeFromParts(found: Map<String, String>, receivedMs: Long, zone: String): Long? {
        val day = found["day"]?.toIntOrNull() ?: return null
        val month = found["month"]?.let { it.toIntOrNull() ?: return null }
        val hour = found["hour"]?.let { it.toIntOrNull() ?: return null } ?: 12
        val minute = found["minute"]?.let { it.toIntOrNull() ?: return null } ?: 0
        val received = Instant.ofEpochMilli(receivedMs).atZone(ZoneId.of(zone))
        val limit = receivedMs + 24 * 3600 * 1000L
        val candidates = if (month != null) {
            listOf(received.year to month, received.year - 1 to month)
        } else {
            val prev = if (received.monthValue > 1) received.year to received.monthValue - 1 else received.year - 1 to 12
            listOf(received.year to received.monthValue, prev)
        }
        for ((y, mo) in candidates) {
            val ms = epochMs(y, mo, day, hour, minute, 0, zone) ?: continue
            if (ms <= limit) return ms
        }
        return null
    }

    /** 不存在的日期回傳 null；夏令時間的空缺往後推、重疊取較早的（和 Python 的 fold=0 一樣） */
    private fun epochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, zone: String): Long? {
        if (year !in 1..9999) return null // Python 的 datetime 只接受 1–9999 年
        return try {
            LocalDateTime.of(year, month, day, hour, minute, second).atZone(ZoneId.of(zone)).toEpochSecond() * 1000
        } catch (e: DateTimeException) {
            null
        }
    }

    public fun formatTime(ms: Long, zone: String): String =
        Instant.ofEpochSecond(Math.floorDiv(ms, 1000L)).atZone(ZoneId.of(zone)).format(ISO_TIME)

    // ---------- JSON 小工具 ----------

    private fun JsonElement.obj(where: String): JsonObject = this as? JsonObject ?: throw RuleException("$where：要是物件")

    private fun JsonObject.array(key: String, where: String): JsonArray =
        this[key] as? JsonArray ?: throw RuleException("$where：缺少 $key 或不是陣列")

    private fun JsonObject.optStr(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    private fun JsonObject.str(key: String, where: String): String = optStr(key) ?: throw RuleException("$where：缺少 $key")
}
