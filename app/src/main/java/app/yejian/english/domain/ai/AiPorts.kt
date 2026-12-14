package app.yejian.english.domain.ai

import kotlinx.serialization.Serializable

data class AiSenseRequest(val surface: String, val headword: String?, val sentence: String, val candidateSenseIds: List<String> = emptyList())
@Serializable
data class AiSenseResult(val headword: String, val contextMeaningZh: String, val evidence: String, val senseId: String? = null,
                         /** 是否真的用了联网资料（联网失败时为 false，不得按联网版缓存）；旧缓存 JSON 无此字段默认 false。 */
                         val webUsed: Boolean = false,
                         /** 是否来自模拟模式测试替身（不得进持久缓存/正式统计）。 */
                         val isFake: Boolean = false)

interface SenseAi {
    val serviceId: String
    val modelId: String
    val promptVersion: String
    suspend fun contextSense(req: AiSenseRequest): AiSenseResult
}

/** AI 重点排序：只返回候选 key 的排序与理由，不新增候选。 */
interface CardRankAi { suspend fun rank(candidateKeys: List<String>, articleText: String): List<String> }

/** 初译批改的模型原始结构化返回（未经校验，不可直接展示）。 */
@Serializable
data class RawCritiqueItem(
    val verdict: String,
    val sourceSpan: String,
    val draftSpan: String,
    val errorType: String,
    val hintCode: String,
    val freeText: String? = null,
)
@Serializable
data class RawCritique(val overall: String, val items: List<RawCritiqueItem>)

interface TranslationAi {
    val serviceId: String
    suspend fun critique(source: String, draft: String, round: Int): RawCritique
    suspend fun reference(source: String): String
}

class AiOfflineException : Exception("网络不可用")

/**
 * 未配置真实 AI（或密钥缺失）且不在模拟模式时抛出。
 * UI 应据此提示「先去设置里配置通用文本模型」，禁止用测试替身冒充真实结果。
 */
class AiNotConfiguredException(message: String = "还没有配置 AI 模型：请到「设置 → AI 模型」添加服务商、填密钥并选择通用文本模型") : Exception(message)
