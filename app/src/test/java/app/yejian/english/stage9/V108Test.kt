package app.yejian.english.stage9

import app.yejian.english.ai.ArticleTranslation
import app.yejian.english.domain.article.ArticleFactory
import app.yejian.english.domain.cards.*
import app.yejian.english.domain.dict.*
import app.yejian.english.domain.space.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** v1.0.8：内置词典真的能加载（含 APK 里被 aapt 去掉 .gz 的情况）、候选词完整、闪卡正反面、全文翻译缓存、默认书架改名。 */
class V108Test {
    companion object {
        val SRC = File("src/main/assets")
        /** 模拟 APK：aapt 把 dict/x.gz 解压成 dict/x。 */
        val APK: File by lazy {
            val d = File(System.getProperty("java.io.tmpdir"), "yejian-apk-assets-" + System.nanoTime()).apply { File(this, "dict").mkdirs() }
            File(SRC, "dict").listFiles()!!.forEach { f -> val out = File(d, "dict/" + f.name.removeSuffix(".gz"))
                if (f.name.endsWith(".gz")) GZIPInputStream(f.inputStream()).use { i -> out.outputStream().use { i.copyTo(it) } } else f.copyTo(out, true) }
            d
        }
        val loaded: DictAssets.Loaded by lazy { DictAssets.loadAll({ File(APK, it).inputStream() }, BuiltinDictionary()) }
        val layered: LayeredDictionary by lazy { LayeredDictionary(BuiltinDictionary()).also { it.full = loaded.dict } }
        const val SEASON_TITLE = "My Favorite Season"
        val SEASON = listOf(
            "My favorite season is undoubtedly autumn. When summer ends, the weather gradually becomes cool and pleasant. The leaves on the trees turn golden and red, and the countryside looks like a beautiful painting.",
            "In autumn, farmers harvest their crops, and markets are full of fresh apples, pears and pumpkins. I enjoy walking in the park after school, listening to the crisp sound of fallen leaves under my feet.",
            "Autumn also reminds me to be grateful. I hope this peaceful season will last a little longer every year.")
    }

    @Test fun apkStyleAssetNamesLoadFullEcdict() {
        // 根因：APK 里没有 .gz 后缀，旧代码 open("dict/ecdict-core.tsv.gz") 抛 FileNotFoundException 被吞掉
        assertFalse(File(APK, "dict/ecdict-core.tsv.gz").exists()); assertTrue(File(APK, "dict/ecdict-core.tsv").exists())
        val d = loaded.dict
        assertTrue(d.size > 100_000, "entries+phrases " + d.size); assertTrue(d.formCount > 39_000)
        assertEquals("adv", d.lookup("undoubtedly").first().pos); assertTrue(d.lookup("undoubtedly").first().senses[0].zh.contains("无疑"))
        assertTrue(d.lookup("gradually").first().senses[0].zh.contains("逐渐"))
        assertEquals("go", d.lemmaOf("went")); assertEquals("season", d.lemmaOf("seasons")); assertEquals("leaf", d.lemmaOf("leaves") ?: "leaf")
        assertEquals(emptyList<String>(), loaded.errors)
        assertTrue(layered.sourceLabel.startsWith("ECDICT 开源词典")); assertFalse(layered.sourceLabel.contains("自编示例数据"))
        assertFalse(LayeredDictionary(BuiltinDictionary()).sourceLabel.contains("自编示例数据"))
    }
    @Test fun sourceGzNamesStillWork() {
        val l = DictAssets.loadAll({ File(SRC, it).inputStream() }, BuiltinDictionary())
        assertEquals(11, l.banks.size); assertTrue(l.dict.contains("undoubtedly"))
    }
    @Test fun allElevenExamBanksHaveRealCounts() {
        val ids = loaded.banks.map { it.first.bankId }
        assertEquals(listOf("cet4", "cet6", "tem4", "tem8", "kaoyan", "ielts", "toefl", "gre", "gaozhong", "chuzhong", "sat"), ids)
        val counts = loaded.banks.associate { it.first.bankId to it.second.size }
        assertEquals(4544, counts["cet4"]); assertEquals(12271, counts["tem8"]); assertEquals(1987, counts["chuzhong"])
        assertTrue(counts.values.all { it > 1000 })
        val cet4 = loaded.banks.first { it.first.bankId == "cet4" }.second
        assertTrue(cet4.count { it.zh.isNotBlank() } > 4400) // 释义来自 ECDICT
    }
    @Test fun lookupUndoubtedlyInSentence() {
        val wl = WordLookup(layered); val s = SEASON[0]
        val r = wl.lookupAt(s, Tokenizer.tokens(s).indexOfFirst { it.text == "undoubtedly" })!!
        assertEquals("undoubtedly", r.entry!!.headword); assertTrue(r.sourceLabel.contains("ECDICT"))
        val leaves = wl.lookupAt(SEASON[0], Tokenizer.tokens(SEASON[0]).indexOfFirst { it.text == "leaves" })!!
        assertNotNull(leaves.entry)
    }
    private fun season() = ArticleFactory.create("a1", SEASON_TITLE, SEASON, false, 1)
    @Test fun candidatesFromRealPassageAreRich() {
        val words = SEASON.joinToString(" ").split(Regex("\\s+")).size
        assertTrue(words in 80..95, "passage words $words")
        val cands = CandidateGenerator(layered) { it.length <= 1 }.generate("a1", season().current)
        val heads = cands.map { it.point.headword }.toSet()
        listOf("undoubtedly", "gradually", "weather", "favorite", "season", "autumn", "harvest", "crop", "pumpkin", "grateful", "peaceful", "countryside", "painting", "crisp").forEach { assertTrue(it in heads, "missing $it in $heads") }
        assertTrue(cands.size >= 40, "only " + cands.size)
        assertFalse("leave on" in heads, "leaves on the trees ≠ leave on"); assertTrue("leaf" in heads)
        listOf("the", "and", "is", "my", "to", "of").forEach { assertFalse(it in heads, "stopword $it") }
        assertTrue(cands.filter { it.point.headword in setOf("undoubtedly", "gradually") }.all { it.senseZh.isNotBlank() && it.senseZh != CandidateGenerator.UNKNOWN_GLOSS && it.point.senseId != null && !it.ambiguous })
    }
    @Test fun wordsMissingFromDictionaryAreStillListed() {
        // 词典还没加载（只有少量精修词条）也不会只剩 hope 一个词
        val cands = CandidateGenerator(BuiltinDictionary()) { it.length <= 1 }.generate("a1", season().current)
        val heads = cands.map { it.point.headword }
        assertTrue(cands.size >= 40, "only " + cands.size); assertTrue("undoubtedly" in heads && "hope" in heads)
        val plan = CardBook().plan(cands, CardMode.RECOGNIZE); assertEquals(0, plan.pendingCount) // 全选后可直接制卡
    }
    @Test fun paragraphGroupsAndQuickSelection() {
        val a = season(); val cands = CandidateGenerator(layered) { it.length <= 1 }.generate("a1", a.current)
        val groups = ParagraphGroups.of(a.current, cands)
        assertEquals(listOf(0, 1, 2), groups.map { it.index }); assertEquals(cands.size, groups.sumOf { it.candidates.size })
        assertTrue(groups[0].preview.startsWith("My favorite season")); assertTrue("autumn" !in groups[1].candidates.map { it.point.headword }) // 归到首次出现的段
        val sel = SelectionState(cands)
        sel.selectAll(cands); assertEquals(cands.size, sel.selected.size)
        sel.selectOnly(cands) { it.point.headword in setOf("undoubtedly", "grateful") }; assertEquals(2, sel.selected.size)
        sel.toggleGroup(groups[1].candidates); assertEquals(2 + groups[1].candidates.size, sel.selected.size)
        sel.toggleGroup(groups[1].candidates); assertEquals(2, sel.selected.size)
        sel.clear(); assertTrue(sel.selected.isEmpty())
    }
    @Test fun flashcardFacesFrontAndBack() {
        val a = season(); val cands = CandidateGenerator(layered) { it.length <= 1 }.generate("a1", a.current)
        val book = CardBook(); val c = cands.first { it.point.headword == "undoubtedly" }
        val r = book.commit("b", book.plan(listOf(c), CardMode.RECOGNIZE), CardMode.RECOGNIZE); val card = book.cards[r.created.single()]!!
        val seg = a.current.segment(card.occurrences[0].anchor.segmentId)!!
        val f = CardFaceBuilder.build(card, seg.text, layered, loaded.dict, listOf("CET-6"), "毫无疑问地")
        assertEquals("undoubtedly", f.front.word); assertTrue(f.front.phonetic.startsWith("/")); assertEquals("undoubtedly", seg.text.substring(f.front.hlStart, f.front.hlEnd))
        assertTrue(f.front.cloze.contains("___") && !f.front.cloze.contains("undoubtedly"))
        assertTrue(f.back.definitions.any { it.first == "adv" && it.second.contains("无疑") }); assertTrue("CET-6" in f.back.tags); assertEquals("毫无疑问地", f.back.contextZh)
        val season = CardFaceBuilder.build(card.copy(point = TestPoint("season", "n", "x")), null, layered, loaded.dict, emptyList())
        assertTrue(season.back.definitions.size >= 2) // 名词 + 动词释义都在背面
    }
    @Test fun fullArticleTranslationCachesAndResumes() = runBlocking {
        var calls = 0; var fail = true
        val tr: suspend (String) -> String = { p -> calls++; if (p.startsWith("In autumn") && fail) error("429 请求过快") else "【译】" + p.take(10) }
        val first = ArticleTranslation.run(SEASON, null, tr, policy = app.yejian.english.ai.RetryPolicy(maxRetries = 0))
        assertEquals(3, calls); assertEquals(1, first.failures); assertNull(first.list[1]); assertNotNull(first.list[0])
        fail = false
        val second = ArticleTranslation.run(SEASON, first.list, tr, policy = app.yejian.english.ai.RetryPolicy(maxRetries = 0))
        assertEquals(4, calls); assertEquals(1, second.requested); assertTrue(second.list.all { it != null })
        val third = ArticleTranslation.run(SEASON, second.list, tr, policy = app.yejian.english.ai.RetryPolicy(maxRetries = 0))
        assertEquals(4, calls); assertEquals(0, third.requested) // 缓存命中，不再花 Token
    }
    @Test fun defaultShelfRenamedWithoutDataLoss() {
        assertEquals("默认书架", INBOX_NAME); assertEquals("未分类文章默认保存在这里", INBOX_DESC)
        val b = SpaceBook(listOf(Space(DEFAULT_SPACE_ID, "收件箱", "未分类与临时导入", -1, 0, 0, true)))
        val m = b.migrateDefaultName(5)!!; assertEquals(DEFAULT_SPACE_ID, m.id); assertEquals("默认书架", m.name); assertEquals(INBOX_DESC, m.description)
        assertNull(b.migrateDefaultName(6))
        val custom = SpaceBook(listOf(Space(DEFAULT_SPACE_ID, "我的文章", "", -1, 0, 0, true))); assertNull(custom.migrateDefaultName(1))
        assertEquals("默认书架", SpaceBook().also { it.ensureDefault(1) }.get(DEFAULT_SPACE_ID)!!.name)
    }
    @Test fun aiFocusParsesRealModelReply() {
        assertEquals(listOf("undoubtedly", "harvest"), app.yejian.english.ai.ChatRankAi.parse("""好的：["Undoubtedly", "harvest", "not-in-list"]""", listOf("undoubtedly", "harvest", "season")))
    }
}
