package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class EngineTest {
    private fun doc(vararg rules: String) =
        """{"schema_version":1,"provider":{"id":"x","name":"X"},"rules":[${rules.joinToString(",")}]}"""

    private fun rule(
        id: String = "x_push",
        patterns: String = """[{"regex":"付款\\s*([\\d,]+)","fields":["amount"]}]""",
        match: String = """{"package":"^com\\.x$"}""",
        extra: String = "",
    ) = """{"id":"$id","name":"x","channel":"push","match":$match,"patterns":$patterns,"type":"expense"$extra}"""

    private fun push(body: String, title: String = "", ms: Long = 1_700_000_000_000) = Message("push", "com.x", title, body, ms)

    private fun rejects(json: String, message: String) {
        val e = assertThrows(RuleException::class.java) { Raclette.loads(json) }
        assert(message in e.message!!) { e.message!! }
    }

    /** Android 的 ICU regex 把 \d \w \s \b 當成 Unicode，所以載入時換成 ASCII 寫法 */
    @Test fun regexClassesBecomeAscii() {
        val w = "[A-Za-z0-9_]"
        assertEquals("[0-9][^0-9]", Raclette.asciiRegex("""\d\D"""))
        assertEquals("[,0-9A-Za-z0-9_]", Raclette.asciiRegex("""[,\d\w]"""))
        assertEquals("[\\t\\n\\x0B\\f\\r ]", Raclette.asciiRegex("""\s"""))
        assertEquals("(?:(?<=$w)(?!$w)|(?<!$w)(?=$w))", Raclette.asciiRegex("""\b"""))
        assertEquals("""[\]]\.\\d[^]x]""", Raclette.asciiRegex("""[\]]\.\\d[^]x]"""))
    }

    @Test fun groupCountMustMatchFields() =
        rejects(doc(rule(patterns = """[{"regex":"(\\d+)","fields":["amount","card4"]}]""")), "群組數")

    @Test fun unknownFieldRejected() =
        rejects(doc(rule(patterns = """[{"regex":"(\\d+)","fields":["amount_twd"]}]""")), "不認得的欄位")

    @Test fun amountPatternRequired() =
        rejects(doc(rule(patterns = """[{"regex":"(\\d{4})","fields":["card4"]}]""")), "amount")

    @Test fun unknownSchemaVersionRejected() =
        rejects("""{"schema_version":99,"provider":{"id":"x","name":"x"},"rules":[]}""", "schema_version")

    @Test fun duplicateIdsRejected() = rejects(doc(rule(), rule()), "重複")

    @Test fun legacyParmesanFormat() {
        val got = Raclette.parse(Raclette.loads("""{"version":1,"rules":[${rule()}]}"""), push("付款 1,200"))!!
        assertEquals(listOf("x_push", null, BigDecimal("1200")), listOf(got.ruleId, got.providerId, got.amountDecimal))
    }

    @Test fun bundleFormat() {
        val bundle = """{"schema_version":1,"version":"0.0.0","providers":[${doc(rule())}]}"""
        assertEquals(listOf("x_push"), Raclette.loads(bundle).map { it.id })
    }

    @Test fun inputIsTruncated() {
        val rules = Raclette.loads(doc(rule()))
        val body = "x".repeat(Raclette.MAX_INPUT_CHARS) + "付款 100"
        assertNull(Raclette.parse(rules, push(body)))
        assertNotNull(Raclette.parse(rules, push(body), maxInputChars = Raclette.MAX_INPUT_CHARS + 20))
    }

    @Test fun truncationCountsCodePoints() {
        assertEquals("🧀🧀", Raclette.truncate("🧀🧀🧀", 2))
        assertEquals("ab", Raclette.truncate("ab", 5))
    }

    @Test fun timeIsTaipei() {
        val r = rule(patterns = """[{"regex":"付款\\s*([\\d,]+)","fields":["amount"]},{"regex":"(\\d{4}/\\d\\d/\\d\\d \\d\\d:\\d\\d)","fields":["datetime"]}]""")
        val got = Raclette.parse(Raclette.loads(doc(r)), push("2026/11/03 12:00 付款 100"))!!
        assertEquals("2026-11-03T12:00:00+08:00", got.toJson()["time"]!!.jsonPrimitive.content)
        assertEquals(1793678400000L, got.timeMs)
        assertEquals("message" to "minute", got.timeSource to got.timePrecision)
    }

    @Test fun senderCaseInsensitiveTitleCaseSensitive() {
        val rules = Raclette.loads(doc(rule(match = """{"package":"^com\\.x$","title":"Pay"}""")))
        assertNotNull(Raclette.parse(rules, Message("push", "COM.X", "Pay", "付款 1", 0)))
        assertNull(Raclette.parse(rules, Message("push", "com.x", "pay", "付款 1", 0)))
    }

    @Test fun asciiDigitsOnly() = assertNull(Raclette.parse(Raclette.loads(doc(rule())), push("付款 １００")))

    @Test fun parseAmount() {
        val cases = mapOf(
            "1,280" to "1280", "12.99" to "12.99", "1，000" to "1000", "0" to null, "1_000" to null, "１２" to null, "1e3" to null, "" to null,
            "007" to "7", "00.50" to "0.50", "1." to null, ".5" to null,
        )
        for ((raw, want) in cases) assertEquals(raw, want, Raclette.parseAmount(raw))
        assertNull(Raclette.parseAmount(null))
        assertEquals("0", Raclette.canonicalNumber("000"))
        assertNull(Raclette.canonicalNumber("-1"))
    }

    @Test fun normalizeCurrency() {
        val cases = mapOf("NT$" to "TWD", "新臺幣" to "TWD", "usd" to "USD", "eur" to "EUR", "円" to "JPY", "$" to null, "" to null, "EURO" to null)
        for ((raw, want) in cases) assertEquals(raw, want, Raclette.normalizeCurrency(raw))
    }

    @Test fun yearZeroIsInvalid() = assertNull(Raclette.parseDateTime("0000/01/01"))

    @Test fun unknownInstrumentRejected() = rejects(doc(rule(extra = ""","instrument":"cash"""")), "instrument")

    @Test fun recognizeAndExplain() {
        val rules = Raclette.loads(doc(rule(match = """{"package":"^com\\.x$","title":"付款"}""")))
        val m = push("您有一筆新訊息", title = "公告")
        assertNull(Raclette.parse(rules, m))
        assertEquals("x", Raclette.recognize(rules, m))
        assertNull(Raclette.recognize(rules, Message("push", "com.other", "", "", 0)))
        val trace = Raclette.explain(rules, m)
        assertEquals(
            Json.parseToJsonElement(
                """{"recognized":"x","rules":[{"rule":"x_push","title_matched":false,"patterns":[{"matched":false,"groups":{}}],"amount":null,"selected":false}],"result":null}""",
            ),
            trace,
        )
        val hit = Raclette.explain(rules, push("付款 1,200", title = "付款"))
        assertEquals("1200", hit["result"]!!.jsonObject["amount"]!!.jsonPrimitive.content)
    }

    @Test fun bundledRulesMatchRepo() =
        assertEquals(Raclette.load(java.io.File(Samples.repo, "rules")).map { it.id }, Raclette.bundled().map { it.id })

    @Test fun bundledResourceIsAbsolute() {
        // 用絕對路徑：App 開 minify 時 Raclette 會被改名，相對路徑就找不到（見 ./gradlew r8Check）
        assert(Raclette.BUNDLED_RESOURCE.startsWith("/"))
        assertNotNull(ClassLoader.getSystemResource(Raclette.BUNDLED_RESOURCE.removePrefix("/")))
    }

    @Test fun pushPackages() = assertEquals(listOf("^com\\.x$"), Raclette.pushPackages(Raclette.loads(doc(rule()))))

    private fun parsed(
        amount: String = "210",
        card4: String? = null,
        timeMs: Long = 1_793_000_000_000,
        precision: String = "minute",
        type: String = "expense",
        reversal: String? = null,
    ) = Parsed("x_push", "x", type, amount, "TWD", "", card4, timeMs, "message", precision, reversal = reversal)

    @Test fun sameTransaction() {
        val a = parsed()
        assertEquals("x|expense|TWD|210", Raclette.dedupKey(a))
        assertEquals(Raclette.dedupKey(a), Raclette.dedupKey(parsed(amount = "210.00")))
        assert(Raclette.sameTransaction(a, parsed(card4 = "1234", timeMs = a.timeMs + 29 * 60_000)))
        assert(!Raclette.sameTransaction(a, parsed(timeMs = a.timeMs + 31 * 60_000)))
        assert(!Raclette.sameTransaction(parsed(card4 = "1234"), parsed(card4 = "5678")))
        assert(!Raclette.sameTransaction(a, parsed(amount = "211")))
        assert(!Raclette.sameTransaction(a, parsed(type = "transfer")))
        assert(!Raclette.sameTransaction(a, parsed(reversal = "refund")))
        val noon = 1_793_678_400_000L
        val day = parsed(timeMs = noon, precision = "day")
        assert(Raclette.sameTransaction(day, parsed(timeMs = noon + 9 * 3_600_000)))
        assert(!Raclette.sameTransaction(day, parsed(timeMs = noon + 12 * 3_600_000)))
    }

    @Test fun gmailQuery() {
        val email = """{"id":"x_mail","name":"x","channel":"email","match":{"from":"x\\.example"},"gmail_query":"from:x.example","patterns":[{"regex":"付款\\s*([\\d,]+)","fields":["amount"]}]}"""
        assertEquals("(from:x.example)", Raclette.gmailQuery(Raclette.loads(doc(rule(), email))))
    }
}
