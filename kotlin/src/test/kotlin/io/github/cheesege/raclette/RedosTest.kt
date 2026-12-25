package io.github.cheesege.raclette

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.regex.Pattern

/**
 * ReDoS 壓力測試，產生輸入的方式和 tools/redos_check.py 一模一樣：
 * 前綴 = 空字串，加上從 regex 原始碼抽出來的每一段字面字串；輸入 = 前綴 + 重複單位 × REPEAT + "\u0000"。
 */
class RedosTest {
    private val repeat = 10_000
    private val budgetMs = 100L
    private val units = listOf("1", " ", "|", "a", "1,", "\n", "*", "：", "$", "新臺幣", "日", "。", "/", "1 ", "| ")
    private val meta = "\\^$.|?*+()[]{}".toSet()

    private fun literals(source: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < source.length) {
            val c = source[i]
            if (c == '\\' && i + 1 < source.length) {
                val next = source[i + 1]
                if (next in meta || next in "/-") cur.append(next) else { out += cur.toString(); cur.clear() }
                i += 2
                continue
            }
            if (c in meta) { out += cur.toString(); cur.clear() } else cur.append(c)
            i++
        }
        out += cur.toString()
        return out.filter { it.isNotEmpty() }.toSortedSet().toList()
    }

    /** 超過時間就丟例外，讓卡住的 regex 也能停下來（java.util.regex 會一直呼叫 charAt） */
    private class Deadline(private val inner: CharSequence, private val deadline: Long) : CharSequence {
        override val length get() = inner.length
        override fun get(index: Int): Char {
            if (System.nanoTime() > deadline) throw IllegalStateException("timeout")
            return inner[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int) = inner.subSequence(startIndex, endIndex)
        override fun toString() = inner.toString()
    }

    private fun worstMs(regex: Pattern): Long {
        var worst = 0L
        for (prefix in listOf("") + literals(regex.pattern())) {
            for (unit in units) {
                val text = prefix + unit.repeat(repeat) + "\u0000"
                val start = System.nanoTime()
                try {
                    regex.matcher(Deadline(text, start + 2_000_000_000L)).find()
                } catch (e: IllegalStateException) {
                    return Long.MAX_VALUE
                }
                worst = maxOf(worst, (System.nanoTime() - start) / 1_000_000)
            }
        }
        return worst
    }

    @Test fun everyRegexIsFast() {
        val slow = mutableListOf<String>()
        for (root in listOf("rules", "conformance")) {
            for (rule in Raclette.load(File(Samples.repo, root))) {
                val all = listOf("sender" to rule.sender) + listOfNotNull(rule.title?.let { "title" to it }) +
                    rule.patterns.mapIndexed { i, p -> "pattern[$i]" to p.first }
                for ((where, regex) in all) {
                    worstMs(regex) // 先讓 JIT 暖身
                    val ms = worstMs(regex)
                    if (ms > budgetMs) slow += "${rule.id} $where：最慢 ${if (ms == Long.MAX_VALUE) "超過時間" else "$ms ms"}（上限 $budgetMs ms）\n    ${regex.pattern()}"
                }
            }
        }
        assertEquals("", slow.joinToString("\n"))
    }
}
