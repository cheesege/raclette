package io.github.cheesege.raclette.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.cheesege.raclette.Html
import io.github.cheesege.raclette.Message
import io.github.cheesege.raclette.Raclette
import io.github.cheesege.raclette.Redact
import io.github.cheesege.raclette.Rule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime

/** 在 Android 上跑 rules/、conformance/ 的全部樣本，以及 HTML、遮罩的共用案例 */
@RunWith(AndroidJUnit4::class)
class OnDeviceTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun read(path: String) = assets.open(path).bufferedReader().use { it.readText() }

    /** assets 底下 root 目錄裡所有叫 name 的檔案（依路徑排序，和其他實作一樣） */
    private fun files(root: String, name: String): List<String> {
        val out = mutableListOf<String>()
        fun walk(dir: String) {
            for (entry in assets.list(dir).orEmpty()) {
                val p = "$dir/$entry"
                if (entry == name) out += p else if (assets.list(p).orEmpty().isNotEmpty()) walk(p)
            }
        }
        walk(root)
        return out.sortedBy { it.removePrefix("$root/") }
    }

    private fun epochMs(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private fun message(m: JsonObject): Message {
        fun s(k: String) = m[k]!!.jsonPrimitive.content
        return Message(s("channel"), s("sender"), s("title"), s("body"), epochMs(s("received")))
    }

    private fun load(root: String): List<Rule> = files(root, "rules.json").flatMap { Raclette.loads(read(it), it) }

    private fun mismatches(got: JsonObject?, want: JsonElement?): List<String> {
        if (want == null || want is JsonNull || got == null) return if ((want ?: JsonNull) == (got ?: JsonNull)) emptyList() else listOf("expected $want, got $got")
        val w = want.jsonObject
        return w.keys.mapNotNull { key ->
            val same = if (key == "time") epochMs(w[key]!!.jsonPrimitive.content) == got["time_ms"]!!.jsonPrimitive.longOrNull else w[key] == got[key]
            if (same) null else "$key: expected ${w[key]}, got ${got[key]}"
        }
    }

    private fun checkRoot(root: String) {
        val rules = load(root)
        val failures = files(root, "samples.json").flatMap { f ->
            Json.parseToJsonElement(read(f)).jsonObject["samples"]!!.jsonArray.mapNotNull { s ->
                val o = s.jsonObject
                val diffs = mismatches(Raclette.parse(rules, message(o["message"]!!.jsonObject))?.toJson(), o["expected"])
                if (diffs.isEmpty()) null else "$f：${o["name"]}\n    " + diffs.joinToString("\n    ")
            }
        }
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun communityRules() = checkRoot("rules")

    @Test fun conformance() = checkRoot("conformance")

    @Test fun htmlToText() {
        val cases = Json.parseToJsonElement(read("conformance/html_to_text.json")).jsonObject["cases"]!!.jsonArray
        for (c in cases.map { it.jsonObject }) {
            assertEquals(c["name"]!!.jsonPrimitive.content, c["text"]!!.jsonPrimitive.content, Html.toText(c["html"]!!.jsonPrimitive.content))
        }
    }

    @Test fun redact() {
        val data = Json.parseToJsonElement(read("conformance/redact.json")).jsonObject
        val rules = load(data["rules"]!!.jsonPrimitive.content)
        for (c in data["cases"]!!.jsonArray.map { it.jsonObject }) {
            val got = Redact.toSample(rules, message(c["message"]!!.jsonObject), Redact.cycleDigits(data["digits"]!!.jsonPrimitive.content))
            assertEquals(c["name"]!!.jsonPrimitive.content, c["output"], got)
        }
    }
}
