package app.yejian.english.ai

import kotlinx.serialization.Serializable

/** 语音设置：DeepSeek 音色（stella / tide）、其他服务商的音色名、系统发音语速。 */
@Serializable
data class TtsPrefs(val deepseekVoice: String = "stella", val openAiVoice: String = "alloy", val speed: Float = 1f,
    /** v1.0.21：朗读服务 "" = 跟随「AI 模型」里的语音选择（旧数据迁移：配置过就继续用）；"system" = 系统朗读；"ai" = 用所选服务商。 */
    val service: String = "",
    /** v1.0.21 语音识别："system" / "deepseek" / "openai"；服务商与模型。 */
    val asrService: String = "system", val asrProviderId: String = "", val asrModel: String = "")
