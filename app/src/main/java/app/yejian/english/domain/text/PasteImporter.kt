package app.yejian.english.domain.text

/** 粘贴导入：保留段落、清理异常空格（保留原文以便撤销）、空白不入库。 */
data class ImportDraft(
    val original: String,
    val cleaned: String,
    val title: String,
    val paragraphs: List<String>,
    val cleanedChanges: Int,
) {
    /** 撤销清理：回到原文段落，仅做段落切分。 */
    fun undoCleaning(): ImportDraft = copy(cleaned = original, paragraphs = PasteImporter.splitParagraphs(original), cleanedChanges = 0)
}

object PasteImporter {
    private val oddSpaces = Regex("[\\u00A0\\u2000-\\u200B\\u202F\\u205F\\u3000\\t]")
    private val multiSpace = Regex(" {2,}")
    private val spaceBeforePunct = Regex(" +([,.;:!?])")

    fun splitParagraphs(text: String): List<String> =
        text.replace("\r\n", "\n").replace('\r', '\n')
            .split(Regex("\n\\s*\n|\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** 返回 null 表示空白内容，不得入库。 */
    fun prepare(raw: String, title: String? = null): ImportDraft? {
        if (raw.isBlank()) return null
        var changes = 0
        val cleanedParas = splitParagraphs(raw).map { p ->
            var s = p
            val a = oddSpaces.replace(s, " "); if (a != s) changes++; s = a
            val b = multiSpace.replace(s, " "); if (b != s) changes++; s = b
            val c = spaceBeforePunct.replace(s, "$1"); if (c != s) changes++; s = c
            s.trim()
        }.filter { it.isNotEmpty() }
        if (cleanedParas.isEmpty()) return null
        val t = title?.trim()?.takeIf { it.isNotEmpty() } ?: guessTitle(cleanedParas.first())
        return ImportDraft(raw, cleanedParas.joinToString("\n\n"), t, cleanedParas, changes)
    }

    fun guessTitle(first: String): String {
        val words = first.split(' ').filter { it.isNotBlank() }
        return if (words.size <= 8) first.trimEnd('.') else words.take(6).joinToString(" ") + "…"
    }
}
