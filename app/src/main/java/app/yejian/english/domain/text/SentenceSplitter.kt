package app.yejian.english.domain.text

/** 英文分句：正确处理 Dr. / Mr. / e.g. / 3.5% / U.S. 等。 */
object SentenceSplitter {
    private val abbreviations = setOf(
        "dr", "mr", "mrs", "ms", "prof", "sr", "jr", "st", "vs", "etc", "inc", "ltd", "co", "corp",
        "e.g", "i.e", "u.s", "u.k", "no", "fig", "approx", "dept", "est", "mt", "jan", "feb", "mar",
        "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec", "a.m", "p.m"
    )

    fun split(paragraph: String): List<String> {
        val text = paragraph.trim()
        if (text.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?') {
                var end = i + 1
                while (end < text.length && (text[end] == '.' || text[end] == '!' || text[end] == '?' || text[end] == '"' || text[end] == '\'' || text[end] == ')' || text[end] == '”' || text[end] == '’')) end++
                if (isBoundary(text, i, end)) {
                    out += text.substring(start, end).trim()
                    start = end
                }
                i = end
            } else i++
        }
        if (start < text.length) text.substring(start).trim().takeIf { it.isNotEmpty() }?.let { out += it }
        return out
    }

    private fun isBoundary(text: String, punctIdx: Int, end: Int): Boolean {
        if (end >= text.length) return true
        if (!text[end].isWhitespace()) return false // 3.5% / e.g.x
        if (text[punctIdx] != '.') return nextStartsSentence(text, end)
        // word before the dot
        var ws = punctIdx - 1
        while (ws >= 0 && !text[ws].isWhitespace() && text[ws] != '(' && text[ws] != '"') ws--
        val word = text.substring(ws + 1, punctIdx).lowercase().trimStart('“', '"')
        if (word in abbreviations) return false
        if (word.length == 1 && word[0].isLetter()) return false // initials: J. K.
        return nextStartsSentence(text, end)
    }

    private fun nextStartsSentence(text: String, from: Int): Boolean {
        var j = from
        while (j < text.length && text[j].isWhitespace()) j++
        if (j >= text.length) return true
        val ch = text[j]
        return ch.isUpperCase() || ch.isDigit() || ch == '"' || ch == '“' || ch == '\'' || ch == '('
    }
}
