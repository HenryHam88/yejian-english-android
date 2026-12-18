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

    @Test fun streamAndFormatting() {
        val chunk = """data: {"choices":[{"delta":{"content":"中"}}]}"""
        val seen = mutableListOf<String>()
        assertEquals("中中", app.yejian.english.ai.readChat(sequenceOf(chunk,chunk,"data: [DONE]")) { seen.add(it) })
        assertEquals("中",seen.first())
        assertTrue(runCatching { app.yejian.english.ai.readChat(sequenceOf(chunk)) {} }.isFailure)
        val blocks = answerLines("> 引用\n|词|含义|\n|---|:---:|\n|bank|河岸|")
        assertTrue(blocks.first().quote)
        assertEquals("河岸",blocks.last().table[1][1])
    }

    @Test fun separateHistories() {
        val a = StudySource("a",1,"s","Hello")
        val h = StudySource("",0,"","")
        val turns = listOf(StudyTurn(a,"private","earlier","m"),StudyTurn(h,"help","guide-answer","m"))
        assertFalse(studyMessages(a.copy(session="new"),"q",turns,false).toString().contains("earlier"))
        val help = studyMessages(h,"q",turns,false).toString()
        assertFalse(help.contains("private"))
        assertTrue(help.contains("guide-answer"))
        assertFalse(studyMessages(a,"q",turns,false).toString().contains("guide-answer"))
    }
}
