package app.yejian.english.domain.ai

import kotlinx.serialization.Serializable

data class AiSenseRequest(val surface: String, val headword: String?, val sentence: String, val candidateSenseIds: List<String> = emptyList())
@Serializable
data class AiSenseResult(val headword: String, val contextMeaningZh: String, val evidence: String, val senseId: String? = null)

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
