package app.yejian.english
import app.yejian.english.ai.CachedImage
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.Json

class Review26RedrawTest {
    private val a=CachedImage("a","apple","苹果")
    private val b=CachedImage("b","cat","猫")
    private val c=DrawConfig("provider","model","endpoint","template")
    @Test fun appendWhileRunningAndReviewing() {
        val d=DrawLedger().append(listOf(a,a),c,3,false)
        val e=d.update(d.rows[0].id){ it.copy(status="待挑选") }.update(d.rows[1].id){ it.copy(status="生成中") }
        val f=e.append(listOf(a,b),c,1,false)
        assertEquals(4,f.rows.size)
        assertEquals(6,f.append(listOf(a),c,2,true).rows.size)
        assertTrue(f.rows[0].ready)
    }
    @Test fun uncertainChargesNeverAutoReplay() {
        val d=DrawLedger().append(listOf(a,b),c,1,false)
        val e=d.update(d.rows.first().id){ it.copy(status="生成中") }
        val f=Json.decodeFromString(DrawLedger.serializer(),Json.encodeToString(DrawLedger.serializer(),e)).recover()
        assertTrue(f.paused)
        assertEquals(listOf("待核对","等待中"),f.rows.map { it.status })
    }
    @Test fun failedReplacementPreservesVisibleImage() {
        val dir=java.nio.file.Files.createTempDirectory("replacement").toFile()
        try {
            val cache=app.yejian.english.ai.ImageCache(dir)
            val w=app.yejian.english.domain.game.GameWord("apple","苹果")
            val old=cache.putStored(w,byteArrayOf(1,2),10L)
            val block=java.io.File(dir,cache.file(w.key).name+".part")
            assertTrue(block.mkdir())
            assertTrue(runCatching { cache.putStored(w,byteArrayOf(3),20L) }.isFailure)
            cache.load()
            assertEquals(old,cache.get(w.key))
            assertArrayEquals(byteArrayOf(1,2),cache.bytes(w.key))
        } finally { dir.deleteRecursively() }
    }
}
