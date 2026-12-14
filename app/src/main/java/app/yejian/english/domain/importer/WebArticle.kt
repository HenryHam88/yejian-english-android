package app.yejian.english.domain.importer

/**
 * 网页正文 → 可导入的英文文章：去掉 Markdown 标题符号、列表符号、表格行、导航 / 版权 / 订阅之类的零碎行，
 * 只保留以英文为主、成句的段落；标题去掉「 - 站点名」「 | 站点名」后缀。
 */
object WebArticle {
    private val boiler = Regex("(?i)^(cookie|accept all|subscribe|sign in|sign up|log in|share this|advertisement|related articles?|read more|all rights reserved|copyright|©|skip to (main )?content|menu|search)\\b")

    fun cleanTitle(title: String, url: String): String {
        val t = title.trim().split(Regex("\\s+[|\\-–—·]\\s+")).firstOrNull()?.trim().orEmpty()
        return t.ifEmpty { url.substringAfter("://").substringBefore('/').ifEmpty { "网页文章" } }
    }

    fun latinRatio(s: String): Double { val letters = s.count { it.isLetter() }; if (letters == 0) return 0.0; return s.count { it in 'a'..'z' || it in 'A'..'Z' }.toDouble() / letters }

    fun paragraphs(content: String): List<String> = content.take(5_000_000).replace("\r", "").split(Regex("\n\\s*\n")).mapNotNull { block ->
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.contains(" | ") && !it.startsWith("|") }
            .map { it.replace(Regex("^#{1,6}\\s+"), "").replace(Regex("^[-*•]\\s+"), "").trim() }
            .filter { it.isNotEmpty() && !boiler.containsMatchIn(it) }
        val p = lines.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        p.takeIf { it.split(' ').size >= 6 && latinRatio(it) >= 0.6 && it.any { ch -> ch == '.' || ch == '?' || ch == '!' || ch == '"' || ch == '”' } }
    }

    /** 返回（标题，段落）；抽不出英文段落时返回 null。 */
    fun extract(title: String, url: String, content: String): Pair<String, List<String>>? {
        val ps = paragraphs(content); if (ps.isEmpty()) return null
        return cleanTitle(title, url) to ps
    }
}
