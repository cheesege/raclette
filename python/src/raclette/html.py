"""通知信的 HTML → 純文字。規則假設信件內文是用這個方式轉出來的（docs/SPEC.md §4）。

表格的每一列變成一行「| 欄位 | 值 |」，區塊元素換行，script、style、head 整段去掉，
空白照 HTML 的規則合併。和 kotlin/、js/ 的實作逐字對應，測試案例在 conformance/html_to_text.json。
"""

BLOCK_TAGS = frozenset(
    "address article aside blockquote caption center dd div dl dt fieldset figcaption figure "
    "footer form h1 h2 h3 h4 h5 h6 header hr li main nav ol p pre section table tbody tfoot "
    "thead ul".split()
)
SKIP_TAGS = frozenset({"script", "style", "head", "template"})

ENTITIES = {
    "amp": "&",
    "lt": "<",
    "gt": ">",
    "quot": '"',
    "apos": "'",
    "nbsp": " ",
    "ensp": " ",
    "emsp": " ",
    "thinsp": " ",
    "zwnj": "‌",
    "zwj": "‍",
    "shy": "­",
    "copy": "©",
    "reg": "®",
    "trade": "™",
    "yen": "¥",
    "middot": "·",
    "bull": "•",
    "hellip": "…",
    "ndash": "–",
    "mdash": "—",
    "lsquo": "‘",
    "rsquo": "’",
    "ldquo": "“",
    "rdquo": "”",
    "laquo": "«",
    "raquo": "»",
    "times": "×",
    "divide": "÷",
}

# 信件預覽文字常用來填空的看不見的字元，直接刪掉
INVISIBLE = frozenset("​‌‍⁠﻿͏­")
# HTML 的空白（文字節點裡的換行也只是空白）
HTML_SPACE = frozenset(" \t\n\r\f")


def decode_entities(s: str) -> str:
    out: list[str] = []
    i, n = 0, len(s)
    while i < n:
        c = s[i]
        if c != "&":
            out.append(c)
            i += 1
            continue
        end = s.find(";", i + 1, i + 34)
        if end == -1:
            out.append(c)
            i += 1
            continue
        name = s[i + 1 : end]
        decoded = _entity(name)
        if decoded is None:
            out.append(c)
            i += 1
            continue
        out.append(decoded)
        i = end + 1
    return "".join(out)


def _entity(name: str) -> str | None:
    if name in ENTITIES:
        return ENTITIES[name]
    if name[:1] == "#":
        digits = name[1:]
        base = 10
        if digits[:1] in ("x", "X"):
            digits, base = digits[1:], 16
        valid = "0123456789abcdefABCDEF" if base == 16 else "0123456789"
        if not digits or len(digits) > 8 or any(ch not in valid for ch in digits):
            return None
        cp = int(digits, base)
        if cp == 0 or cp > 0x10FFFF or 0xD800 <= cp <= 0xDFFF:
            return "�"
        return chr(cp)
    return None


def _tag_end(s: str, i: int) -> int:
    """從 < 後面開始找標籤的結尾 >（跳過引號裡的 >）；找不到回傳 len(s)"""
    quote = ""
    n = len(s)
    while i < n:
        c = s[i]
        if quote:
            if c == quote:
                quote = ""
        elif c in "\"'":
            quote = c
        elif c == ">":
            return i
        i += 1
    return n


def html_to_text(html: str) -> str:
    out: list[str] = []
    i, n = 0, len(html)
    text_start = 0

    def flush_text(end: int) -> None:
        if end > text_start:
            out.append(_collapse(decode_entities(html[text_start:end])))

    while i < n:
        if html[i] != "<":
            i += 1
            continue
        if html.startswith("<!--", i):
            flush_text(i)
            end = html.find("-->", i + 4)
            i = n if end == -1 else end + 3
            text_start = i
            continue
        j = i + 1
        closing = j < n and html[j] == "/"
        if closing:
            j += 1
        if j < n and html[j] in "!?":
            flush_text(i)
            i = _tag_end(html, j) + 1
            text_start = i
            continue
        k = j
        while k < n and html[k].isascii() and html[k].isalnum():
            k += 1
        if k == j or not html[j].isascii() or not html[j].isalpha():
            i += 1  # 不是標籤，< 當成文字
            continue
        name = html[j:k].lower()
        flush_text(i)
        end = _tag_end(html, k)
        i = end + 1
        if not closing and name in SKIP_TAGS:
            close = _find_close(html, name, i)
            i = n if close == -1 else _tag_end(html, close) + 1
        elif name == "br":
            out.append("\n")
        elif name == "tr":
            out.append(" |" if closing else "\n")
        elif name in ("td", "th"):
            if not closing:
                out.append(" | ")
        elif name in BLOCK_TAGS:
            out.append("\n")
        text_start = i
    flush_text(n)
    return _finish("".join(out))


def _find_close(s: str, name: str, i: int) -> int:
    """找 </name（標籤名稱只比 ASCII、不分大小寫）"""
    while True:
        j = s.find("</", i)
        if j == -1:
            return -1
        k = j + 2
        cand = s[k : k + len(name)]
        after = k + len(name)
        if (
            cand.isascii()
            and cand.lower() == name
            and (after >= len(s) or not (s[after].isascii() and s[after].isalnum()))
        ):
            return j
        i = k


def _collapse(text: str) -> str:
    """文字節點：HTML 空白合併成一個空白，看不見的字元刪掉"""
    out: list[str] = []
    space = False
    for c in text:
        if c in INVISIBLE:
            continue
        if c in HTML_SPACE:
            space = True
            continue
        if space:
            out.append(" ")
            space = False
        out.append(c)
    if space:
        out.append(" ")
    return "".join(out)


def _finish(text: str) -> str:
    """每行：nbsp 當空白、連續空白合併、去掉頭尾空白；連續三個以上的換行變成兩個；去掉頭尾空行"""
    lines = []
    for line in text.replace(" ", " ").split("\n"):
        merged: list[str] = []
        prev_space = False
        for c in line:
            if c == " " or c == "\t":
                if not prev_space:
                    merged.append(" ")
                prev_space = True
            else:
                merged.append(c)
                prev_space = False
        lines.append("".join(merged).strip(" "))
    joined = "\n".join(lines)
    while "\n\n\n" in joined:
        joined = joined.replace("\n\n\n", "\n\n")
    return joined.strip("\n")
