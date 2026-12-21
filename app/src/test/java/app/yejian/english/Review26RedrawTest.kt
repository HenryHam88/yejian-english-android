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
}
