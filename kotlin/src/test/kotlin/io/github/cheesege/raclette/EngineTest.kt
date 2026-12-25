package io.github.cheesege.raclette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class EngineTest {
    private fun doc(vararg rules: String, timezone: String = "Asia/Taipei") =
        """{"schema_version":1,"provider":{"id":"x","name":"X","timezone":"$timezone"},"rules":[${rules.joinToString(",")}]}"""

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
        assertEquals(listOf("x_push", null, BigDecimal("1200"), "Asia/Taipei"), listOf(got.ruleId, got.providerId, got.amount, got.timezone))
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

    @Test fun timezoneFromProviderAndOverride() {
        val r = rule(patterns = """[{"regex":"付款\\s*([\\d,]+)","fields":["amount"]},{"regex":"(\\d{4}/\\d\\d/\\d\\d \\d\\d:\\d\\d)","fields":["datetime"]}]""")
        val body = "2026/11/03 12:00 付款 100"
        val tokyo = Raclette.parse(Raclette.loads(doc(r, timezone = "Asia/Tokyo")), push(body))!!
        val taipei = Raclette.parse(Raclette.loads(doc(r)), push(body))!!
        assertEquals(3600 * 1000L, taipei.timeMs - tokyo.timeMs)
        assertEquals("2026-11-03T12:00:00+09:00", tokyo.toJson()["time"]!!.toString().trim('"'))
        val override = Raclette.parse(Raclette.loads(doc(r, timezone = "Asia/Tokyo")), push(body), zone = "Asia/Taipei")!!
        assertEquals(taipei.timeMs, override.timeMs)
    }

    @Test fun senderCaseInsensitiveTitleCaseSensitive() {
        val rules = Raclette.loads(doc(rule(match = """{"package":"^com\\.x$","title":"Pay"}""")))
        assertNotNull(Raclette.parse(rules, Message("push", "COM.X", "Pay", "付款 1", 0)))
        assertNull(Raclette.parse(rules, Message("push", "com.x", "pay", "付款 1", 0)))
    }

    @Test fun asciiDigitsOnly() = assertNull(Raclette.parse(Raclette.loads(doc(rule())), push("付款 １００")))

    @Test fun parseAmount() {
        val cases = mapOf("1,280" to "1280", "12.99" to "12.99", "1，000" to "1000", "0" to null, "1_000" to null, "１２" to null, "1e3" to null, "" to null)
        for ((raw, want) in cases) assertEquals(raw, want, Raclette.parseAmount(raw)?.toPlainString())
        assertNull(Raclette.parseAmount(null))
    }

    @Test fun normalizeCurrency() {
        val cases = mapOf("NT$" to "TWD", "新臺幣" to "TWD", "usd" to "USD", "eur" to "EUR", "円" to "JPY", "$" to null, "" to null, "EURO" to null)
        for ((raw, want) in cases) assertEquals(raw, want, Raclette.normalizeCurrency(raw))
    }

    @Test fun yearZeroIsInvalid() = assertNull(Raclette.parseDateTime("0000/01/01", "Asia/Taipei"))

    @Test fun gmailQuery() {
        val email = """{"id":"x_mail","name":"x","channel":"email","match":{"from":"x\\.example"},"gmail_query":"from:x.example","patterns":[{"regex":"付款\\s*([\\d,]+)","fields":["amount"]}]}"""
        assertEquals("(from:x.example)", Raclette.gmailQuery(Raclette.loads(doc(rule(), email))))
    }
}
