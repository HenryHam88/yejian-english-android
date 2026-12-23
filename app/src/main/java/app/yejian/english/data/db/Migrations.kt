package app.yejian.english.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** v1 → v2：引入学习空间。不改动、不删除任何已有数据；已有文章全部归入默认空间。 */
object SpaceMigration {
    val STATEMENTS = listOf(
        "CREATE TABLE IF NOT EXISTS `spaces` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `isDefault` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "ALTER TABLE `articles` ADD COLUMN `spaceId` TEXT NOT NULL DEFAULT 'default'",
        "CREATE INDEX IF NOT EXISTS `index_articles_spaceId` ON `articles` (`spaceId`)",
        "INSERT OR IGNORE INTO `spaces` (`id`, `name`, `description`, `sortOrder`, `createdAt`, `updatedAt`, `isDefault`) VALUES ('default', '默认空间', '', -1, 0, 0, 1)",
    )
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) { SpaceMigration.STATEMENTS.forEach { db.execSQL(it) } }
}

/** v2 → v3：书架式空间。文章新增置顶 / 阅读状态 / 最近打开时间，空间新增置顶；新增全局词汇掌握表 word_mastery；未被改名的默认空间更名为「收件箱」。 */
object ShelfMigration {
    val STATEMENTS = listOf(
        "ALTER TABLE `articles` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE `articles` ADD COLUMN `readingStatus` TEXT NOT NULL DEFAULT 'UNREAD'",
        "ALTER TABLE `articles` ADD COLUMN `lastOpenedAt` INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE `spaces` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0",
        "CREATE TABLE IF NOT EXISTS `word_mastery` (`lemma` TEXT NOT NULL, `status` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`lemma`))",
        "UPDATE `spaces` SET `name` = '收件箱', `description` = CASE WHEN `description` = '' THEN '未分类与临时导入' ELSE `description` END WHERE `id` = 'default' AND `name` = '默认空间'",
    )
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) { ShelfMigration.STATEMENTS.forEach { db.execSQL(it) } }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db:SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS agent_log (op TEXT NOT NULL, item TEXT NOT NULL, snapshot TEXT NOT NULL, afterHash TEXT NOT NULL, created INTEGER NOT NULL, PRIMARY KEY(op,item))")
    }
}
