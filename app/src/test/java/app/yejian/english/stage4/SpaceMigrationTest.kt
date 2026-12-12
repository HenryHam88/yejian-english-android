package app.yejian.english.stage4

import app.yejian.english.data.db.SpaceMigration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.sql.DriverManager

/** 用真实 SQLite 验证 v1→v2 迁移：旧数据原样保留，文章归默认空间，表结构与 Room 期望一致。 */
class SpaceMigrationTest {
    private fun v1(c: java.sql.Connection) = c.createStatement().use { s ->
        s.execute("CREATE TABLE IF NOT EXISTS `articles` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `isDemo` INTEGER NOT NULL, `json` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        s.execute("INSERT INTO articles VALUES ('demo','Demo',1,'{\"id\":\"demo\"}',1), ('a1','My article',0,'{\"id\":\"a1\"}',2)")
    }
    @Test fun upgradeKeepsDataAndAddsSpaces() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { c ->
            v1(c); SpaceMigration.STATEMENTS.forEach { c.createStatement().use { s -> s.execute(it) } }
            c.createStatement().use { s ->
                val rs = s.executeQuery("SELECT id, title, isDemo, json, spaceId FROM articles ORDER BY id"); val rows = mutableListOf<List<String>>()
                while (rs.next()) rows += (1..5).map { rs.getString(it) }
                assertEquals(listOf(listOf("a1", "My article", "0", "{\"id\":\"a1\"}", "default"), listOf("demo", "Demo", "1", "{\"id\":\"demo\"}", "default")), rows)
                val sp = s.executeQuery("SELECT id, name, isDefault FROM spaces"); assertTrue(sp.next()); assertEquals(listOf("default", "默认空间", "1"), listOf(sp.getString(1), sp.getString(2), sp.getString(3))); assertFalse(sp.next())
                val cols = s.executeQuery("PRAGMA table_info(spaces)"); val names = mutableListOf<String>(); while (cols.next()) names += cols.getString("name") + ":" + cols.getString("type") + ":" + cols.getInt("notnull") + ":" + cols.getInt("pk")
                assertEquals(listOf("id:TEXT:1:1", "name:TEXT:1:0", "description:TEXT:1:0", "sortOrder:INTEGER:1:0", "createdAt:INTEGER:1:0", "updatedAt:INTEGER:1:0", "isDefault:INTEGER:1:0"), names)
                val ac = s.executeQuery("PRAGMA table_info(articles)"); var found = false; while (ac.next()) if (ac.getString("name") == "spaceId") { found = true; assertEquals("TEXT", ac.getString("type")); assertEquals(1, ac.getInt("notnull")); assertEquals("'default'", ac.getString("dflt_value")) }
                assertTrue(found)
                val ix = s.executeQuery("SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='articles'"); val idx = mutableListOf<String>(); while (ix.next()) idx += ix.getString(1)
                assertTrue("index_articles_spaceId" in idx)
                s.execute("INSERT INTO articles (id,title,isDemo,json,createdAt) VALUES ('n','New',0,'{}',3)")
                val d = s.executeQuery("SELECT spaceId FROM articles WHERE id='n'"); d.next(); assertEquals("default", d.getString(1))
            }
        }
    }
}
