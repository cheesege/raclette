package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** conformance/redact.json：三種語言共用的遮罩案例（固定的數字序列取代亂數） */
class RedactTest {
    @Test fun sharedCases() {
        val data = Json.parseToJsonElement(File(Samples.repo, "conformance/redact.json").readText()).jsonObject
        val rules = Raclette.load(File(Samples.repo, data["rules"]!!.jsonPrimitive.content))
        val digits = data["digits"]!!.jsonPrimitive.content
        for (c in data["cases"]!!.jsonArray.map { it.jsonObject }) {
            val m = c["message"]!!.jsonObject
            fun s(k: String) = m[k]!!.jsonPrimitive.content
            val msg = Message(s("channel"), s("sender"), s("title"), s("body"), Samples.epochMs(s("received")))
            assertEquals(c["name"]!!.jsonPrimitive.content, c["output"], Redact.toSample(rules, msg, Redact.cycleDigits(digits)))
        }
    }

    @Test fun fakeTail() = assertEquals(listOf("4", "34", "1234", "01234", "00001234"), listOf(1, 2, 4, 5, 8).map(Redact::fakeTail))

    @Test fun randomDigitsChangeAmount() {
        val m = Message("push", "x", "", "付款 NT$ 1,350 元", 0)
        val outs = (1..20).map { Redact.redact(m).message.body }.toSet()
        assertTrue(outs.all { it.startsWith("付款 NT$ ") && it.length == m.body.length })
        assertTrue(outs.size > 1)
    }
}
