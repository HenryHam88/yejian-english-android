package app.yejian.english.stage16

import app.yejian.english.domain.dict.EcdictDictionary
import app.yejian.english.domain.dict.PrimarySense
import app.yejian.english.domain.game.Depictability
import app.yejian.english.domain.game.GameText
import app.yejian.english.domain.game.GameWord
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** v1.0.19：把 11 套内置词表整体跑一遍——哪些词改判成「虚词，不做图片卡」、哪些词的释义从第一行换成了常用义。报告写到 docs/v1019-audit.txt。 */
class V1019AuditTest {
    private val dir = File("src/main/assets/dict")
    private val dict by lazy { EcdictDictionary.load(File(dir, "ecdict-core.tsv.gz").inputStream(), File(dir, "forms.tsv.gz").inputStream()) }
    @After fun reset() { Depictability.dictPos = null }

    @Test fun auditBanks() {
        val banks = dir.listFiles()!!.filter { it.name.startsWith("bank-") }.sortedBy { it.name }
        val words = LinkedHashMap<String, MutableSet<String>>()
        banks.forEach { f -> GZIPInputStream(f.inputStream()).bufferedReader().lineSequence().map { it.trim() }.filter { it.isNotEmpty() && ' ' !in it }
            .forEach { w -> words.getOrPut(w.lowercase()) { LinkedHashSet() } += f.name.removePrefix("bank-").removeSuffix(".txt.gz") } }
        val newlyNo = ArrayList<String>(); val changed = ArrayList<String>()
        for ((w, _) in words) {
            val es = dict.lookup(w); if (es.isEmpty()) continue
            val first = es.first(); val pick = PrimarySense.pick(es)!!
            if (pick !== first) changed += w + "：" + first.pos + ". " + GameText.sense(first.senses[0].zh) + " → " + pick.pos + ". " + GameText.sense(pick.senses[0].zh)
            // v1.0.18：卡片带第一行的词性，只看它；v1.0.19 补的虚词还不在表里
            Depictability.dictPos = null
            val before = w !in Depictability.EXTRA_FUNCTION_WORDS && Depictability.ruleNo(GameWord(w, first.senses[0].zh, first.pos))
            Depictability.dictPos = { x -> dict.definitions(x).joinToString(" ") { it.pos } }; val after = Depictability.ruleNo(GameWord(w, pick.senses[0].zh, pick.pos))
            if (after && !before) newlyNo += w + "（" + dict.definitions(w).joinToString("/") { it.pos } + "）"
        }
        val out = File("../docs/v1019-audit.txt")
        out.writeText(buildString {
            append("v1.0.19 词表审计（11 套内置词表，去重后 ").append(words.size).append(" 个单词）\n\n")
            append("一、按词典全部词性改判为「虚词，不做图片卡」：").append(newlyNo.size).append(" 个\n").append(newlyNo.joinToString("、")).append("\n\n")
            append("二、释义从第一行换成常用义：").append(changed.size).append(" 个\n").append(changed.joinToString("\n")).append("\n")
        })
        println("audit: words=" + words.size + " newlyNo=" + newlyNo.size + " changed=" + changed.size)
        assertTrue(newlyNo.any { it.startsWith("else（") })
        assertTrue(changed.any { it.startsWith("along：") })
        // 名词 / 动词不受影响
        Depictability.dictPos = { x -> dict.definitions(x).joinToString(" ") { it.pos } }
        listOf("apple", "river", "swim", "round", "past", "bottle").forEach { assertFalse(it, Depictability.ruleNo(GameWord(it, "x", PrimarySense.pick(dict.lookup(it))!!.pos))) }
        listOf("else", "along", "ever", "somewhat", "across", "rather").forEach { assertTrue(it, Depictability.ruleNo(GameWord(it, "x", PrimarySense.pick(dict.lookup(it))!!.pos))) }
    }
}
