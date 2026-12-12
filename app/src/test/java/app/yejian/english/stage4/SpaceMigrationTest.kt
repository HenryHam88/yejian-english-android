package app.yejian.english.stage4

import app.yejian.english.data.db.ShelfMigration
import app.yejian.english.data.db.SpaceMigration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.DriverManager

/** 用真实 SQLite 验证 v1→v2→v3 与 v2→v3 迁移：旧数据原样保留，表结构与 Room 实体一致。 */
class SpaceMigrationTest {
    private fun exec(c: Connection, sql: String) = c.createStatement().use { it.execute(sql) }
    private fun rows(c: Connection, sql: String, n: Int): List<List<String?>> = c.createStatement().use { s -> val rs = s.executeQuery(sql); val out = mutableListOf<List<String?>>(); while (rs.next()) out += (1..n).map { rs.getString(it) }; out }
    private fun cols(c: Connection, table: String) = c.createStatement().use { s -> val rs = s.executeQuery("PRAGMA table_info(" + table + ")"); val out = mutableListOf<String>()
        while (rs.next()) out += rs.getString("name") + ":" + rs.getString("type") + ":" + rs.getInt("notnull") + ":" + rs.getInt("pk") + ":" + rs.getString("dflt_value"); out }
    private fun v1(c: Connection) {
        exec(c, "CREATE TABLE IF NOT EXISTS `articles` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `isDemo` INTEGER NOT NULL, `json` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        exec(c, "INSERT INTO articles VALUES ('demo','Demo',1,'{\"id\":\"demo\"}',1), ('a1','My article',0,'{\"id\":\"a1\"}',2)")
    }
    private fun v2(c: Connection) = SpaceMigration.STATEMENTS.forEach { exec(c, it) }
    private fun v3(c: Connection) = ShelfMigration.STATEMENTS.forEach { exec(c, it) }
    private fun mem() = DriverManager.getConnection("jdbc:sqlite::memory:")

    @Test fun upgradeOneToTwoKeepsDataAndAddsSpaces() = mem().use { c ->
        v1(c); v2(c)
        assertEquals(listOf(listOf("a1", "My article", "0", "default"), listOf("demo", "Demo", "1", "default")), rows(c, "SELECT id, title, isDemo, spaceId FROM articles ORDER BY id", 4))
        assertEquals(listOf(listOf("default", "默认空间", "1")), rows(c, "SELECT id, name, isDefault FROM spaces", 3))
        assertTrue("index_articles_spaceId" in rows(c, "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='articles'", 1).map { it[0] })
    }
    @Test fun upgradeOneToTwoToThree() = mem().use { c ->
        v1(c); v2(c); v3(c)
        assertEquals(listOf(listOf("a1", "My article", "default", "0", "UNREAD", "0"), listOf("demo", "Demo", "default", "0", "UNREAD", "0")),
            rows(c, "SELECT id, title, spaceId, isPinned, readingStatus, lastOpenedAt FROM articles ORDER BY id", 6))
        assertEquals(listOf(listOf("default", "收件箱", "未分类与临时导入", "1", "0")), rows(c, "SELECT id, name, description, isDefault, isPinned FROM spaces", 5))
        assertEquals(listOf("id:TEXT:1:1:null", "title:TEXT:1:0:null", "isDemo:INTEGER:1:0:null", "json:TEXT:1:0:null", "createdAt:INTEGER:1:0:null", "spaceId:TEXT:1:0:'default'",
            "isPinned:INTEGER:1:0:0", "readingStatus:TEXT:1:0:'UNREAD'", "lastOpenedAt:INTEGER:1:0:0"), cols(c, "articles"))
        assertEquals(listOf("id:TEXT:1:1:null", "name:TEXT:1:0:null", "description:TEXT:1:0:null", "sortOrder:INTEGER:1:0:null", "createdAt:INTEGER:1:0:null", "updatedAt:INTEGER:1:0:null", "isDefault:INTEGER:1:0:null", "isPinned:INTEGER:1:0:0"), cols(c, "spaces"))
        assertEquals(listOf("lemma:TEXT:1:1:null", "status:TEXT:1:0:null", "updatedAt:INTEGER:1:0:null"), cols(c, "word_mastery"))
        exec(c, "INSERT INTO word_mastery VALUES ('inflation','KNOWN',5)")
        assertEquals(listOf(listOf("inflation", "KNOWN")), rows(c, "SELECT lemma, status FROM word_mastery", 2))
    }
    @Test fun upgradeTwoToThreeRespectsCustomRenameAndKeepsSpaces() = mem().use { c ->
        v1(c); v2(c)
        exec(c, "UPDATE spaces SET name = '我的杂物' WHERE id = 'default'")
        exec(c, "INSERT INTO spaces VALUES ('k','考研','真题',1,2,3,0)")
        exec(c, "UPDATE articles SET spaceId = 'k' WHERE id = 'a1'")
        v3(c)
        assertEquals(listOf(listOf("default", "我的杂物", "0"), listOf("k", "考研", "0")), rows(c, "SELECT id, name, isPinned FROM spaces ORDER BY id", 3))
        assertEquals(listOf(listOf("a1", "k", "UNREAD")), rows(c, "SELECT id, spaceId, readingStatus FROM articles WHERE id = 'a1'", 3))
        exec(c, "INSERT INTO articles (id,title,isDemo,json,createdAt) VALUES ('n','New',0,'{}',3)")
        assertEquals(listOf(listOf("default", "0", "UNREAD", "0")), rows(c, "SELECT spaceId, isPinned, readingStatus, lastOpenedAt FROM articles WHERE id='n'", 4))
    }
}
