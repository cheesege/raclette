package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** conformance/html_to_text.json：三種語言共用的 HTML → 文字案例 */
class HtmlTest {
    @Test fun sharedCases() {
        val cases = Json.parseToJsonElement(File(Samples.repo, "conformance/html_to_text.json").readText()).jsonObject["cases"]!!.jsonArray
        val failures = cases.map { it.jsonObject }.mapNotNull { c ->
            val want = c["text"]!!.jsonPrimitive.content
            val got = Html.toText(c["html"]!!.jsonPrimitive.content)
            if (got == want) null else "${c["name"]!!.jsonPrimitive.content}\n    expected ${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(want))}\n    got      ${Json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(got))}"
        }
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun entityLengthLimit() {
        val long = "&" + "a".repeat(40) + ";"
        assertEquals(long, Html.decodeEntities(long))
    }
}
