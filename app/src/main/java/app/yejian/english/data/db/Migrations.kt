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
