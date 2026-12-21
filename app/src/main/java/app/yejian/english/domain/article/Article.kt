package app.yejian.english.domain.article

import app.yejian.english.domain.text.SentenceSplitter
import kotlinx.serialization.Serializable

@Serializable
data class Segment(val id: String, val text: String)

@Serializable
data class Paragraph(val id: String, val segments: List<Segment>)

/** 句段变更谱系：用于把旧版本区间重映射到新版本，防止编辑后错绑。 */
@Serializable
data class Lineage(val fromSegmentId: String, val toSegmentId: String, val offsetDelta: Int, val fromStart: Int = 0, val fromEnd: Int = Int.MAX_VALUE)

@Serializable
data class ArticleVersion(val versionNo: Int, val paragraphs: List<Paragraph>, val lineage: List<Lineage> = emptyList()) {
    val segments: List<Segment> get() = paragraphs.flatMap { it.segments }
    fun segment(id: String): Segment? = segments.firstOrNull { it.id == id }
    val fullText: String get() = paragraphs.joinToString("\n\n") { p -> p.segments.joinToString(" ") { it.text } }
}

@Serializable
data class Correction(
    val key: app.yejian.english.domain.translation.DraftKey,
    val issue: app.yejian.english.domain.translation.Issue,
    val source: String,
    val draft: String,
    val retry: Boolean = false,
    val fixed: Boolean = false
)

@Serializable
data class Article(
    val id: String,
    val title: String,
    val isDemo: Boolean,
    val versions: List<ArticleVersion>,
    val createdAt: Long,
    val spaceId: String = "default",
    /** 置顶：在空间内的列表中始终排在最前。 */
    val isPinned: Boolean = false,
    /** 阅读状态：UNREAD / IN_PROGRESS / COMPLETED（字符串存储，便于迁移与向后兼容）。 */
    val readingStatus: String = "UNREAD",
    /** 最近一次打开的时间（毫秒）；0 表示从未打开。 */
    val lastOpenedAt: Long = 0L,
    val favorite: Boolean = false,
    val archived: Boolean = false,
    val tags: List<String> = emptyList(),
    val trashedAt: Long? = null,
    val corrections: List<Correction> = emptyList(),
    val sourceInfo: app.yejian.english.domain.importer.SourceInfo? = null,
) {
    val current: ArticleVersion get() = versions.maxBy { it.versionNo }
}

/** 稳定区间锚点：绑定到 (句段ID, 字符区间, 版本)。 */
@Serializable
data class SpanAnchor(val segmentId: String, val start: Int, val end: Int, val versionNo: Int)

class IdGen(private val prefix: String = "s") {
    private var n = 0
    fun next(): String = prefix + (++n).toString().padStart(4, '0')
    fun seed(existing: Collection<String>) { existing.mapNotNull { it.removePrefix(prefix).toIntOrNull() }.maxOrNull()?.let { if (it > n) n = it } }
}

object ArticleFactory {
    fun create(id: String, title: String, paragraphs: List<String>, isDemo: Boolean, now: Long, spaceId: String = "default"): Article {
        val ids = IdGen("s"); val pids = IdGen("p")
        val paras = paragraphs.map { p -> Paragraph(pids.next(), SentenceSplitter.split(p).map { Segment(ids.next(), it) }) }
            .filter { it.segments.isNotEmpty() }
        return Article(id, title, isDemo, listOf(ArticleVersion(1, paras)), now, spaceId)
    }
}

object ArticleEditor {
    private fun nextIds(v: ArticleVersion) = IdGen("s").also { g -> g.seed(v.segments.map { it.id }) }

    /** 合句：b 合入 a（同段相邻），a 保留ID；b 的区间偏移到 a 中。 */
    fun merge(article: Article, aId: String, bId: String): Article {
        val v = article.current
        val newParas = v.paragraphs.map { p ->
            val ia = p.segments.indexOfFirst { it.id == aId }
            val ib = p.segments.indexOfFirst { it.id == bId }
            if (ia >= 0 && ib == ia + 1) {
                val a = p.segments[ia]; val b = p.segments[ib]
                val merged = Segment(a.id, a.text + " " + b.text)
                p.copy(segments = p.segments.toMutableList().apply { removeAt(ib); set(ia, merged) })
            } else p
        }
        require(newParas != v.paragraphs) { "只能合并同段相邻句" }
        val a = v.segment(aId)!!
        val lineage = listOf(Lineage(bId, aId, a.text.length + 1))
        return article.copy(versions = article.versions + ArticleVersion(v.versionNo + 1, newParas, lineage))
    }

    /** 拆句：在 at 处拆分；前半保留原ID，后半获得新ID。 */
    fun split(article: Article, segId: String, at: Int): Article {
        val v = article.current
        val seg = v.segment(segId) ?: error("no segment")
        require(at in 1 until seg.text.length) { "拆分位置无效" }
        val left = seg.text.substring(0, at).trimEnd()
        val rawRight = seg.text.substring(at)
        val lead = rawRight.length - rawRight.trimStart().length
        val right = rawRight.trim()
        require(left.isNotEmpty() && right.isNotEmpty())
        val newId = nextIds(v).next()
        val newParas = v.paragraphs.map { p ->
            val i = p.segments.indexOfFirst { it.id == segId }
            if (i < 0) p else p.copy(segments = p.segments.toMutableList().apply {
                set(i, Segment(segId, left)); add(i + 1, Segment(newId, right))
            })
        }
        val lineage = listOf(Lineage(segId, newId, -(at + lead), fromStart = at, fromEnd = Int.MAX_VALUE))
        return article.copy(versions = article.versions + ArticleVersion(v.versionNo + 1, newParas, lineage))
    }

    /** 改句：替换文本；区间若文本不变则按查找重定位，否则失效（返回 null 交给“待复核”）。 */
    fun editText(article: Article, segId: String, newText: String): Article {
        val v = article.current
        val newParas = v.paragraphs.map { p -> p.copy(segments = p.segments.map { if (it.id == segId) it.copy(text = newText.trim()) else it }) }
        return article.copy(versions = article.versions + ArticleVersion(v.versionNo + 1, newParas))
    }

    /** 把旧版本锚点重映射到最新版本；失败返回 null（不会错绑到其他词）。 */
    fun remap(article: Article, anchor: SpanAnchor, expectedText: String): SpanAnchor? {
        var cur = anchor
        val versions = article.versions.sortedBy { it.versionNo }
        for (v in versions) {
            if (v.versionNo <= cur.versionNo) continue
            val l = v.lineage.firstOrNull { it.fromSegmentId == cur.segmentId && cur.start >= it.fromStart && cur.start < it.fromEnd }
            cur = if (l != null) SpanAnchor(l.toSegmentId, cur.start + l.offsetDelta, cur.end + l.offsetDelta, v.versionNo)
            else cur.copy(versionNo = v.versionNo)
            val seg = v.segment(cur.segmentId) ?: return null
            val ok = cur.start >= 0 && cur.end <= seg.text.length && seg.text.substring(cur.start, cur.end) == expectedText
            if (!ok) {
                // 文本被改：仅当期望文本在该句唯一出现时重定位
                val first = seg.text.indexOf(expectedText)
                if (first < 0 || seg.text.indexOf(expectedText, first + 1) >= 0) return null
                cur = SpanAnchor(cur.segmentId, first, first + expectedText.length, v.versionNo)
            }
        }
        return cur
    }
}
