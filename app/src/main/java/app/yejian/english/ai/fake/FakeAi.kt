package app.yejian.english.ai.fake

import app.yejian.english.domain.ai.*
import kotlinx.coroutines.delay

/**
 * 本地测试替身（明确标注：非真实接口联调）。
 * 模式：NORMAL 正常、SLOW 慢响应、OUT_OF_ORDER 竞态乱序、LEAKY 模型泄题、OFFLINE 断网失败。
 */
enum class FakeMode { NORMAL, SLOW, OUT_OF_ORDER, LEAKY, OFFLINE }

class FakeSenseAi(var mode: FakeMode = FakeMode.NORMAL, override val serviceId: String = "fake-local", override val modelId: String = "fake-model") : SenseAi {
    override val promptVersion = "sense-v1"
    private var calls = 0
    override suspend fun contextSense(req: AiSenseRequest): AiSenseResult {
        val n = ++calls
        when (mode) {
            FakeMode.SLOW -> delay(1500)
            FakeMode.OUT_OF_ORDER -> delay(if (n % 2 == 1) 1000 else 50) // 先发的后到
            FakeMode.OFFLINE -> throw AiOfflineException()
            else -> delay(30)
        }
        val s = req.sentence.lowercase()
        val hw = req.headword ?: req.surface.lowercase()
        val meaning = when {
            hw == "break down" && (s.contains("car") || s.contains("engine")) -> "（车辆）抛锚，出故障"
            hw == "break down" -> "（谈判）破裂"
            hw == "address" -> "处理，解决（问题）"
            hw == "rule out" -> "排除（可能性）"
            else -> "【测试替身】$hw 在本句中的含义"
        }
        return AiSenseResult(hw, meaning, "【测试替身】依据原句：" + req.sentence.take(60))
    }
}

class FakeTranslationAi(var mode: FakeMode = FakeMode.NORMAL) : TranslationAi {
    override val serviceId = "fake-local"
    override suspend fun critique(source: String, draft: String, round: Int): RawCritique {
        if (mode == FakeMode.OFFLINE) throw AiOfflineException()
        if (mode == FakeMode.SLOW) delay(1500)
        val items = mutableListOf<RawCritiqueItem>()
        if (source.contains("broke down") && !(draft.contains("破裂") || draft.contains("失败") || draft.contains("抛锚") || draft.contains("故障"))) {
            items += RawCritiqueItem("SUBSTANTIVE_ERROR", "broke down", draft.take(4), "MEANING", "H_PHRASAL",
                freeText = if (mode == FakeMode.LEAKY) "正确译文应为：谈判破裂了" else null)
        }
        if (source.contains("3.5%") && !draft.contains("3.5")) items += RawCritiqueItem("SUBSTANTIVE_ERROR", "3.5%", "", "OMISSION", "H_NUMBER")
        if (mode == FakeMode.LEAKY) {
            // 泄题：把参考译文塞进 draftSpan / 未知提示码
            items += RawCritiqueItem("SUBSTANTIVE_ERROR", source.take(10), "工会与市政府之间的谈判破裂了", "MEANING", "H_MEANING_SHIFT")
            items += RawCritiqueItem("SUBSTANTIVE_ERROR", source.take(10), "", "MEANING", "LEAK: 答案是……")
        }
        return RawCritique(if (items.isEmpty()) "CORRECT" else "SUBSTANTIVE_ERROR", items)
    }
    override suspend fun reference(source: String): String = "【测试替身参考译文】" + source.take(40)
}

class FakeRankAi : CardRankAi {
    override suspend fun rank(candidateKeys: List<String>, articleText: String) = candidateKeys.filter { it.contains(' ') || it.startsWith("address") || it.startsWith("neither") }
}
