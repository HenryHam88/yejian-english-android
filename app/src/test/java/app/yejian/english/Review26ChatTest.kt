package app.yejian.english
import app.yejian.english.ui.*
import org.junit.Assert.*
import org.junit.Test

class Review26ChatTest {
    @Test fun format() {
        val lines = answerLines("**主干**\n## 句意\n- **主语** 是学生\n  - 修饰成分")
        assertEquals(listOf("主干","句意"),lines.filter { it.title }.map { it.text })
        assertTrue(lines.last().inset)
        val rich = richText(lines[2].text)
        assertEquals("主语 是学生",rich.text)
        assertEquals(2,rich.spanStyles.single().end)
        assertEquals("2 * 3", richText("2 * 3").text)
    }
    @Test fun boundContext() {
        val src = StudySource("one",1,"a","A book.")
        val first = StudyTurn(src,"query","reply","model")
        val prior = (1..5).map { first.copy(answer="answer$it") } +
            listOf(first.copy(source=src.copy(articleId="two")),first.copy(source=src.copy(version=2)),first.copy(translation=true))
        val payload = studyMessages(src,"follow-up",prior,false).toString()
        assertFalse(payload.contains("reply") || payload.contains("answer2"))
        assertTrue(payload.contains("answer3") && payload.contains("answer5"))
        assertFalse(studyMessages(src,"translate",prior,true).toString().contains("answer5"))
    }
}
