package app.yejian.english.domain.space

import kotlinx.serialization.json.Json

/** 备份中的空间还原：兼容没有 spaces 字段的旧备份；保证默认空间一定存在且只有一个。 */
object SpaceRestore {
    private val json = Json { ignoreUnknownKeys = true }
    fun fromBackup(lines: List<String>, now: Long): List<Space> {
        val parsed = lines.mapNotNull { runCatching { json.decodeFromString(Space.serializer(), it) }.getOrNull() }
            .filter { it.id.isNotBlank() && it.name.isNotBlank() }.distinctBy { it.id }
        val custom = parsed.filter { it.id != DEFAULT_SPACE_ID }.map { it.copy(isDefault = false) }
        val d = parsed.firstOrNull { it.id == DEFAULT_SPACE_ID }?.copy(isDefault = true) ?: Space(DEFAULT_SPACE_ID, INBOX_NAME, INBOX_DESC, -1, now, now, true)
        return listOf(d) + custom
    }
}
