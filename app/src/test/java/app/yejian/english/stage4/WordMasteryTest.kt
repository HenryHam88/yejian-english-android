package app.yejian.english.stage4

import app.yejian.english.domain.backup.*
import app.yejian.english.domain.vocab.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WordMasteryTest {
    private val first = "The committee debated the proposal. Economists warned that inflation could undermine growth."
    private val second = "Inflation keeps rising, and economists warn that the proposal may undermine savings."

    @Test fun markKnownAndUnknownAcrossArticles() {
        val b = WordMasteryBook()
        b.mark("inflation", WordStatus.KNOWN, 1); b.mark("undermine", WordStatus.MARKED_UNKNOWN, 2)
        // 第二篇文章里的变形词同样识别
        assertEquals(WordStatus.KNOWN, b.effective("Inflation", emptyMap()))
        assertEquals(WordStatus.MARKED_UNKNOWN, b.effective("undermines", emptyMap()))
        assertEquals(WordStatus.UNKNOWN, b.effective("savings", emptyMap()))
        b.mark("undermine", WordStatus.UNKNOWN, 3)
        assertEquals(WordStatus.UNKNOWN, b.explicit("undermine"), "再次点击取消标记")
    }
    @Test fun familiarCountShrinksOnSecondArticle() {
        val b = WordMasteryBook()
        val before = b.load(second, emptyMap())
        // 读第一篇时把几个词标为认识，并有一张 FSRS 已掌握的卡
        listOf("committee", "debated", "economists", "warned", "proposal").forEach { b.mark(it, WordStatus.KNOWN, 1) }
        val after = b.load(second, mapOf("inflation" to true, "rising" to false))
        assertEquals(before.total, after.total)
        assertTrue(after.familiar > before.familiar, "跨文章熟词减少需关注量：" + before + " -> " + after)
        assertTrue(after.remaining < before.remaining)
        assertTrue(after.label.startsWith("本篇 " + after.total + " 词 · 已掌握 " + after.familiar + " · 仅剩 " + after.remaining))
    }
    @Test fun masteredCardsCountAsFamiliarButMarkedUnknownWins() {
        val b = WordMasteryBook()
        val lem = mapOf("inflation" to true, "growth" to false)
        assertEquals(WordStatus.KNOWN, b.effective("inflation", lem))
        assertEquals(WordStatus.LEARNING, b.effective("growth", lem))
        assertEquals(WordStatus.KNOWN, b.effective("the", emptyMap()), "基础功能词默认熟悉")
        b.mark("inflation", WordStatus.MARKED_UNKNOWN, 1)
        assertEquals(WordStatus.MARKED_UNKNOWN, b.effective("inflation", lem), "用户标记不懂优先")
        assertEquals(1, b.load(first, lem).markedUnknown)
    }
    @Test fun backupRoundTripAndOldBackupCompat() {
        val b = WordMasteryBook(); b.mark("Inflation", WordStatus.KNOWN, 5); b.mark("undermine", WordStatus.MARKED_UNKNOWN, 6)
        val codec = BackupCodec(1000)
        val back = codec.decode(codec.encode(BackupPayload(words = b.all().map { WordMasteryBook.encode(it) }), "password1".toCharArray(), 1), "password1".toCharArray()).second
        val restored = WordMasteryBook(WordRestore.fromBackup(back.words))
        assertEquals(WordStatus.KNOWN, restored.explicit("inflation")); assertEquals(WordStatus.MARKED_UNKNOWN, restored.explicit("undermine"))
        val old = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(BackupPayload.serializer(), """{"articles":[],"cards":[]}""")
        assertTrue(old.words.isEmpty()); assertEquals(0, WordMasteryBook(WordRestore.fromBackup(old.words)).size)
        val dirty = listOf("garbage", WordMasteryBook.encode(WordMark("Run", "KNOWN", 1)), WordMasteryBook.encode(WordMark("run", "MARKED_UNKNOWN", 9)), WordMasteryBook.encode(WordMark("x", "BOGUS", 1)), WordMasteryBook.encode(WordMark("y", "UNKNOWN", 1)))
        val r = WordRestore.fromBackup(dirty)
        assertEquals(listOf(WordMark("run", "MARKED_UNKNOWN", 9)), r)
    }
}
