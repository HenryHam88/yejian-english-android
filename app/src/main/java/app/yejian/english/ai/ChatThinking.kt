package app.yejian.english.ai

import app.yejian.english.ai.config.*
import kotlinx.serialization.json.*

// Chat overrides are scoped to the selected endpoint and model, never to all TEXT uses.
internal fun chatLevels(kind: String, model: String): List<ReasoningLevel> {
    val id = model.trim().lowercase().substringAfterLast('/').replace(Regex("-[0-9]{4}-[0-9]{2}-[0-9]{2}$"), "").replace(Regex("-[0-9]{4}$"), "")
    val standard = listOf(Reasoning.low, Reasoning.medium, Reasoning.high)
    return when (id) {
        "gpt-5", "gpt-5-mini", "gpt-5-nano" -> listOf(ReasoningLevel("minimal","极低")) + standard
        "gpt-5.1" -> listOf(Reasoning.off) + standard
        "gpt-5.2", "gpt-5.4", "gpt-5.4-mini", "gpt-5.4-nano" -> listOf(Reasoning.off) + standard + Reasoning.xhigh
        "o3", "o3-mini", "o4-mini", "o1" -> standard
        else -> {
            if (id.contains("instruct") || id.contains("thinking") || !Regex(
                "deepseek-(flash|v4(-[0-9]+)?-(flash|pro)|v4|reasoner)|qwen3(-[0-9]+b(-a[0-9]+b)?|-(plus|max|turbo)|[.]8.*)|qwen4(-.*)?|glm-(4[.]6|5([.][123])?)|kimi-(k2[.][56]|k3)|doubao-seed-2[-.][01](-.*)?"
            ).matches(id)) return emptyList()
            Reasoning.of(kind, model)?.levels.orEmpty().map {
                if (it.id == "minimal") it.copy(label = "极低") else it
            }
        }
    }
}

internal fun studyBody(target: ConfiguredSenseAi.Target, messages: JsonArray, choice: String?, stream: Boolean): JsonObject {
    val levels = chatLevels(target.kind,target.model)
    require(choice == null || levels.any { it.id == choice }) { "模型已更换，请重新选择思考程度" }
    val level = choice ?: target.level?.takeIf { saved -> levels.any { it.id == saved } }
    val body = ChatRequest.body(target.model,messages,target.kind,null,stream = stream).toMutableMap()
    val id = target.model.trim().lowercase().substringAfterLast('/')
    if (level != null) {
        if (id.startsWith("gpt-") || id.startsWith("o") && id.getOrNull(1)?.isDigit() == true)
            body["reasoning_effort"] = JsonPrimitive(level)
        else Reasoning.apply(body,target.kind,target.model,level)
        check(body.keys.any { it in setOf("reasoning_effort","thinking","enable_thinking") })
    }
    return JsonObject(body)
}
