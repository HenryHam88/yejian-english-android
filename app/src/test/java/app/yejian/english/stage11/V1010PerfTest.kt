package app.yejian.english.stage11

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import app.yejian.english.domain.ai.AiSenseRequest
import app.yejian.english.domain.ai.AiSenseResult
import app.yejian.english.domain.ai.SenseAi
import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.dict.*
import app.yejian.english.domain.lookup.LookupCoordinator
import app.yejian.english.domain.lookup.SenseBatch
import app.yejian.english.domain.vocab.*
import app.yejian.english.stage9.V108Test
import app.yejian.english.ui.ParagraphLayout
import app.yejian.english.ui.theme.DarkYejian
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** v1.0.10 流畅度：查词 O(1)、短语只比对词头、段落样式预计算且与旧版逐字一致、批量缓存统计只解析一次模型配置。 */
class V1010PerfTest {
    private val dict = V108Test.layered
    private val article = ArticleFactory.create("a1", V108Test.SEASON_TITLE, V108Test.SEASON + listOf("The cherry trees bloom in spring, and the flowers make the whole street look like a painting. We take a lot of photos in the park."), false, 1)
    private fun ms(block: () -> Unit): Double { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1e6 }

    @Test fun ecdictAndExamTagLookupUnder5ms() {
        val reg = BankRegistry(); V108Test.loaded.banks.forEach { (p, e) -> reg.install(object : BankPackage by p { override fun entries() = e }) }
        reg.warm() // 应用里在后台线程做
        val words = listOf("bloom", "season", "undoubtedly", "gradually", "pumpkin", "harvest", "grateful", "peaceful", "countryside", "crisp")
        words.forEach { dict.lookup(it); reg.examTags(it) } // JIT 预热
        words.forEach { w ->
            val d = ms { repeat(20) { assertTrue(dict.lookup(w).isNotEmpty(), w); reg.examTags(w) } } / 20
            assertTrue(d < 5.0, "$w took $d ms")
        }
        assertTrue(reg.examTags("season").isNotEmpty(), reg.examTags("season").toString()); assertTrue(reg.examTags("abandon").contains("CET-4"), reg.examTags("abandon").toString())
    }

    @Test fun phraseLookupMatchesOldAlgorithmAndIsFast() {
        val wl = WordLookup(dict)
        // 旧算法：每个候选短语都完整解析释义后再比对
        fun oldFind(sentence: String, idx: Int): List<Pair<Int, Int>> { val toks = Tokenizer.tokens(sentence); val lemmas = Lemmatizer.candidates(toks[idx].text)
            val found = mutableListOf<Triple<Int, Int, String>>()
            for (e in lemmas.flatMap { dict.phrasesContaining(it) }.distinct()) { val n = e.tokens.size
                for (pos in e.tokens.indices) { if (e.tokens[pos] !in lemmas) continue; val begin = idx - pos; if (begin < 0 || begin + n > toks.size) continue
                    val ok = (0 until n).all { k -> e.tokens[k] in Lemmatizer.candidates(toks[begin + k].text) && dict.baseForm(toks[begin + k].text).let { b -> b == null || b == e.tokens[k] || toks[begin + k].text.lowercase() == e.tokens[k] } }
                    if (ok) found += Triple(toks[begin].start, toks[begin + n - 1].end, e.headword) } }
            return found.distinctBy { it.first to it.second }.sortedByDescending { it.second - it.first }.map { it.first to it.second } }
        for (seg in article.current.segments) for ((i, _) in Tokenizer.tokens(seg.text).withIndex()) {
            val r = wl.lookupAt(seg.text, i)!!
            val newSpans = (listOf(r) + r.alternatives).filter { it.isPhrase }.map { it.start to it.end }
            assertEquals(oldFind(seg.text, i), newSpans, "phrases differ at " + seg.text + " #" + i)
        }
        repeat(3) { for (seg in article.current.segments) for ((i, _) in Tokenizer.tokens(seg.text).withIndex()) wl.lookupAt(seg.text, i) }
        val total = ms { for (seg in article.current.segments) for ((i, _) in Tokenizer.tokens(seg.text).withIndex()) wl.lookupAt(seg.text, i) }
        val n = article.current.segments.sumOf { Tokenizer.tokens(it.text).size }
        assertTrue(total / n < 5.0, "avg lookupAt " + total / n + " ms")
        val the = ms { repeat(10) { wl.lookupAt("The leaves on the trees turn golden.", 0) } } / 10
        assertTrue(the < 5.0, "'the' lookup $the ms") // 旧版要逐条解析 1600+ 个含 the 的短语
    }

    @Test fun paragraphAnnotatedStringIdenticalToOldAndCached() {
        val c = DarkYejian; val wb = WordMasteryBook(); wb.mark("autumn", WordStatus.MARKED_UNKNOWN, 1); wb.mark("weather", WordStatus.KNOWN, 1)
        val p = article.current.paragraphs[0]; val pl = ParagraphLayout.of(p); val st = pl.statuses { wb.effective(it, emptyMap()) }
        val seg = p.segments[1]; val sel = Triple(seg.id, 5, 11)
        for (f in ReadFilter.entries) {
            val old = buildAnnotatedString { p.segments.forEachIndexed { i, s -> if (i > 0) append(" "); val b = length; append(s.text)
                Tokenizer.tokens(s.text).forEach { t -> val ws = wb.effective(t.text, emptyMap()); val marked = ws == WordStatus.MARKED_UNKNOWN
                    val styleT = when (f) { ReadFilter.ALL -> if (marked) SpanStyle(background = c.goldSoft, textDecoration = TextDecoration.Underline) else null
                        ReadFilter.HIDE_FAMILIAR -> if (ws == WordStatus.KNOWN) SpanStyle(color = c.text.copy(alpha = 0.30f)) else if (marked) SpanStyle(background = c.goldSoft, textDecoration = TextDecoration.Underline) else null
                        ReadFilter.MARKED_ONLY -> if (marked) SpanStyle(background = c.goldSoft, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, textDecoration = TextDecoration.Underline) else SpanStyle(color = c.text.copy(alpha = 0.42f)) }
                    if (styleT != null) addStyle(styleT, b + t.start, b + t.end) }
                if (s.id == sel.first) addStyle(SpanStyle(background = c.selection, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, textDecoration = TextDecoration.Underline), b + sel.second, b + sel.third) } }
            val now = pl.annotated(st, f, c, sel)
            assertEquals(old.text, now.text); assertEquals(old.spanStyles.toSet(), now.spanStyles.toSet(), "filter $f")
        }
        // 点击命中：第二句里的 "weather"
        val off = pl.text.indexOf("weather") + 2; val (hs, ti) = pl.hit(off)!!
        assertEquals(seg.id, hs.id); assertEquals("weather", Tokenizer.tokens(hs.text)[ti].text)
        assertNull(pl.hit(pl.text.indexOf(". ") + 1)) // 空格不是词
        repeat(50) { pl.annotated(st, ReadFilter.ALL, c, null) }
        val build = ms { repeat(100) { pl.annotated(st, ReadFilter.HIDE_FAMILIAR, c, sel) } } / 100
        assertTrue(build < 2.0, "annotated build $build ms")
        assertTrue(pl.tokenCount > 30)
    }

    @Test fun cacheCountReadsModelConfigOnce() = runBlocking {
        var modelReads = 0
        val ai = object : SenseAi { override val serviceId = "s"; override val modelId: String get() { modelReads++; return "m" }; override val promptVersion = "p"
            override suspend fun contextSense(req: AiSenseRequest) = AiSenseResult(req.surface, "义", "", null) }
        val lc = LookupCoordinator(CoroutineScope(Dispatchers.Unconfined), ai) { true }
        val targets = SenseBatch.targets(article.current.segments, 1, WordLookup(dict)) { true }
        assertTrue(targets.size > 40)
        targets.take(10).forEach { lc.prefetch(it.segmentId, it.versionNo, it.sentence, it.local) }
        modelReads = 0
        assertEquals(10, lc.countCached(targets)); assertEquals(1, modelReads) // 旧版每个目标都重新解析一次模型配置（真机上每次都要解密密钥）
        assertEquals(targets.count { lc.isCached(it) }, lc.countCached(targets))
    }
}
