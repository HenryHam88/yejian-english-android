package app.yejian.english.ai

import kotlinx.serialization.Serializable

/** 语音设置：DeepSeek 音色（stella / tide）、其他服务商的音色名、系统发音语速。 */
@Serializable
data class TtsPrefs(val deepseekVoice: String = "stella", val openAiVoice: String = "alloy", val speed: Float = 1f)
