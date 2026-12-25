package io.github.cheesege.raclette

/**
 * 通知信的 HTML → 純文字。規則假設信件內文是用這個方式轉出來的（docs/SPEC.md §4）。
 *
 * 表格的每一列變成一行「| 欄位 | 值 |」，區塊元素換行，script、style、head 整段去掉，
 * 空白照 HTML 的規則合併。和 python/、js/ 的實作逐字對應，測試案例在 conformance/html_to_text.json。
 */
public object Html {
    private val BLOCK_TAGS = (
        "address article aside blockquote caption center dd div dl dt fieldset figcaption figure " +
            "footer form h1 h2 h3 h4 h5 h6 header hr li main nav ol p pre section table tbody tfoot thead ul"
        ).split(" ").toSet()
    private val SKIP_TAGS = setOf("script", "style", "head", "template")

    private val ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "zwnj" to "‌", "zwj" to "‍", "shy" to "­",
        "copy" to "©", "reg" to "®", "trade" to "™", "yen" to "¥", "middot" to "·", "bull" to "•",
        "hellip" to "…", "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’",
        "ldquo" to "“", "rdquo" to "”", "laquo" to "«", "raquo" to "»", "times" to "×", "divide" to "÷",
    )

    /** 信件預覽文字常用來填空的看不見的字元，直接刪掉 */
    private const val INVISIBLE = "​‌‍⁠﻿͏­"

    /** HTML 的空白（文字節點裡的換行也只是空白） */
    private const val HTML_SPACE = " \t\n\r\u000c"

    private fun isAsciiAlnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    private fun isAsciiAlpha(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    public fun decodeEntities(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '&') {
                out.append(c)
                i++
                continue
            }
            val end = s.indexOf(';', i + 1).takeIf { it != -1 && it < i + 34 }
            val decoded = end?.let { entity(s.substring(i + 1, it)) }
            if (end == null || decoded == null) {
                out.append(c)
                i++
                continue
            }
            out.append(decoded)
            i = end + 1
        }
        return out.toString()
    }

    private fun entity(name: String): String? {
        ENTITIES[name]?.let { return it }
        if (!name.startsWith("#")) return null
        var digits = name.substring(1)
        var base = 10
        if (digits.startsWith("x") || digits.startsWith("X")) {
            digits = digits.substring(1)
            base = 16
        }
        val valid = if (base == 16) "0123456789abcdefABCDEF" else "0123456789"
        if (digits.isEmpty() || digits.length > 8 || digits.any { it !in valid }) return null
        val cp = digits.toLong(base)
        if (cp == 0L || cp > 0x10FFFF || cp in 0xD800..0xDFFF) return "�"
        return String(Character.toChars(cp.toInt()))
    }

    /** 從 < 後面開始找標籤的結尾 >（跳過引號裡的 >）；找不到回傳 length */
    private fun tagEnd(s: String, from: Int): Int {
        var quote: Char? = null
        var i = from
        while (i < s.length) {
            val c = s[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                return i
            }
            i++
        }
        return s.length
    }

    /** 找 </name（標籤名稱只比 ASCII、不分大小寫） */
    private fun findClose(s: String, name: String, from: Int): Int {
        var i = from
        while (true) {
            val j = s.indexOf("</", i)
            if (j == -1) return -1
            val k = j + 2
            val after = k + name.length
            if (after <= s.length && s.regionMatches(k, name, 0, name.length, ignoreCase = true) &&
                s.substring(k, after).all { it.code < 128 } &&
                (after >= s.length || !isAsciiAlnum(s[after]))
            ) {
                return j
            }
            i = k
        }
    }

    public fun toText(html: String): String {
        val out = StringBuilder()
        var i = 0
        val n = html.length
        var textStart = 0
        fun flushText(end: Int) {
            if (end > textStart) out.append(collapse(decodeEntities(html.substring(textStart, end))))
        }
        while (i < n) {
            if (html[i] != '<') {
                i++
                continue
            }
            if (html.startsWith("<!--", i)) {
                flushText(i)
                val end = html.indexOf("-->", i + 4)
                i = if (end == -1) n else end + 3
                textStart = i
                continue
            }
            var j = i + 1
            val closing = j < n && html[j] == '/'
            if (closing) j++
            if (j < n && (html[j] == '!' || html[j] == '?')) {
                flushText(i)
                i = tagEnd(html, j) + 1
                textStart = i
                continue
            }
            var k = j
            while (k < n && isAsciiAlnum(html[k])) k++
            if (k == j || !isAsciiAlpha(html[j])) {
                i++ // 不是標籤，< 當成文字
                continue
            }
            val name = html.substring(j, k).lowercase()
            flushText(i)
            i = tagEnd(html, k) + 1
            when {
                !closing && name in SKIP_TAGS -> {
                    val close = findClose(html, name, i)
                    i = if (close == -1) n else tagEnd(html, close) + 1
                }
                name == "br" -> out.append('\n')
                name == "tr" -> out.append(if (closing) " |" else "\n")
                name == "td" || name == "th" -> if (!closing) out.append(" | ")
                name in BLOCK_TAGS -> out.append('\n')
            }
            if (i > n) i = n
            textStart = i
        }
        flushText(n)
        return finish(out.toString())
    }

    /** 文字節點：HTML 空白合併成一個空白，看不見的字元刪掉 */
    private fun collapse(text: String): String {
        val out = StringBuilder()
        var space = false
        for (c in text) {
            if (c in INVISIBLE) continue
            if (c in HTML_SPACE) {
                space = true
                continue
            }
            if (space) {
                out.append(' ')
                space = false
            }
            out.append(c)
        }
        if (space) out.append(' ')
        return out.toString()
    }

    /** 每行：nbsp 當空白、連續空白合併、去掉頭尾空白；連續三個以上的換行變成兩個；去掉頭尾空行 */
    private fun finish(text: String): String {
        val lines = text.replace(' ', ' ').split('\n').map { line ->
            val merged = StringBuilder()
            var prevSpace = false
            for (c in line) {
                if (c == ' ' || c == '\t') {
                    if (!prevSpace) merged.append(' ')
                    prevSpace = true
                } else {
                    merged.append(c)
                    prevSpace = false
                }
            }
            merged.toString().trim(' ')
        }
        var joined = lines.joinToString("\n")
        while ("\n\n\n" in joined) joined = joined.replace("\n\n\n", "\n\n")
        return joined.trim('\n')
    }
}
