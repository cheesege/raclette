package io.github.cheesege.raclette

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.OffsetDateTime

/** 樣本檔（samples.json）：讀取、執行、和 expected 比對。和 python/src/raclette/samples.py 對應 */
data class Sample(val file: String, val name: String, val message: Message, val expected: JsonObject?)

object Samples {
    /** expected 一定要寫的欄位；其他選填（沒寫就不比） */
    private val REQUIRED = listOf("rule", "type", "amount", "currency", "merchant", "card4", "time")
    private val OPTIONAL = listOf(
        "time_source", "time_precision", "instrument", "reversal", "balance", "original_amount", "original_currency", "category",
    )

    val repo: File = File(System.getProperty("raclette.repo") ?: "..").absoluteFile

    /** ISO 8601，一定要有時區（+08:00） */
    fun epochMs(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    fun load(root: File): List<Sample> =
        root.walk().filter { it.isFile && it.name == "samples.json" }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
            .flatMap { f ->
                val rel = f.relativeTo(root).invariantSeparatorsPath
                Json.parseToJsonElement(f.readText()).jsonObject["samples"]!!.jsonArray.map { s ->
                    val o = s.jsonObject
                    val m = o["message"]!!.jsonObject
                    fun str(k: String) = m[k]!!.jsonPrimitive.content
                    Sample(
                        file = rel,
                        name = o["name"]!!.jsonPrimitive.content,
                        message = Message(str("channel"), str("sender"), str("title"), str("body"), epochMs(str("received"))),
                        expected = o["expected"] as? JsonObject,
                    )
                }
            }
            .toList()

    fun run(rules: List<Rule>, s: Sample): JsonObject? = Raclette.parse(rules, s.message)?.toJson()

    /** 和 expected 不同的地方；空的就是通過 */
    fun mismatches(got: JsonObject?, want: JsonObject?): List<String> {
        if (want == null || got == null) return if (want == got) emptyList() else listOf("expected $want, got $got")
        val diffs = mutableListOf<String>()
        for (key in REQUIRED + OPTIONAL) {
            if (key !in want) {
                if (key in REQUIRED) diffs += "expected 缺少 $key"
                continue
            }
            val same = if (key == "time") {
                epochMs(want[key]!!.jsonPrimitive.content) == got["time_ms"]!!.jsonPrimitive.longOrNull
            } else {
                normalize(want[key]) == normalize(got[key])
            }
            if (!same) diffs += "$key: expected ${want[key]}, got ${got[key]}"
        }
        return diffs
    }

    private fun normalize(e: JsonElement?): JsonElement = e ?: JsonNull

    /** root 底下所有樣本的完整 explain 輸出（含解析結果），給 tools/cross_check.py 比對各語言 */
    fun dump(root: File): JsonArray {
        val rules = Raclette.load(root)
        return buildJsonArray {
            for (s in load(root)) {
                add(
                    buildJsonObject {
                        put("file", s.file)
                        put("name", s.name)
                        put("explain", Raclette.explain(rules, s.message))
                    },
                )
            }
        }
    }
}
