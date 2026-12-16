package app.yejian.english.ai

import kotlinx.serialization.Serializable

/** v1.0.22：「设置 → 语音」自己的服务条目（朗读、识别各自一份）。密钥存在 Keystore 保管里，引用名 voice_key_<id>。 */
@Serializable
data class VoiceService(
    val id: String,
    /** "deepseek" 或 "openai"（OpenAI 兼容自定义服务） */
    val kind: String,
    val name: String,
    val baseUrl: String,
    val model: String = "",
) {
    val deepseek: Boolean get() = kind == "deepseek"
    val keyRef: String get() = "voice_key_" + id
}
