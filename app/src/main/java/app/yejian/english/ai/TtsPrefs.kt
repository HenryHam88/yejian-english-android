package app.yejian.english.ai

import kotlinx.serialization.Serializable

/** 语音设置：DeepSeek 音色（stella / tide）、其他服务商的音色名、系统发音语速。 */
@Serializable
data class TtsPrefs(val deepseekVoice: String = "stella", val openAiVoice: String = "alloy", val speed: Float = 1f,
    /** v1.0.21：朗读服务 "" = 跟随「AI 模型」里的语音选择（旧数据迁移：配置过就继续用）；"system" = 系统朗读；"ai" = 用所选服务商。 */
    val service: String = "",
    /** v1.0.21 语音识别："system" / "deepseek" / "openai"；服务商与模型。 */
    val asrService: String = "system", val asrProviderId: String = "", val asrModel: String = "",
    /** v1.0.22：朗读服务商与模型只存在这里（「设置 → 语音」是唯一设置处）；从旧的「AI 模型 → 语音」分配迁移。 */
    val ttsProviderId: String = "", val ttsModel: String = "",
    /** v1.0.22：语音页自己的服务列表；朗读、识别分开。voiceMigrated：是否已从旧配置迁移过一次。 */
    val ttsServices: List<VoiceService> = emptyList(), val ttsServiceId: String = "",
    val asrServices: List<VoiceService> = emptyList(), val asrServiceId: String = "",
    val voiceMigrated: Boolean = false)
