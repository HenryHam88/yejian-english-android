package app.yejian.english.ai.config

import app.yejian.english.ai.ocr.OcrApiException
import app.yejian.english.ai.ocr.OcrEndpoint
import app.yejian.english.ai.ocr.DeepSeekOcrService
import app.yejian.english.ai.ocr.OcrPurpose
import app.yejian.english.ai.ocr.OcrUpload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 测试前告知：目标、样本、可能费用；用户确认后才发真实请求。 */
data class TestPlan(val config: ServiceConfig, val target: String, val sample: String, val cost: String)
data class TestOutcome(val status: TestStatus, val detail: String, val failure: FailureKind? = null, val httpCode: Int? = null, val subItems: Map<String, TestStatus> = emptyMap(), val requestsSent: Int = 0)

class Cancellation { @Volatile var cancelled = false; var call: Call? = null; fun cancel() { cancelled = true; call?.cancel() } }

/** 各能力独立测试器：严格校验返回内容（只拿到模型列表/任务 ID/自称已搜均不通过）。 */
class CapabilityTester(private val vault: CredentialVault, private val client: OkHttpClient = OkHttpClient(),
                       /** 生图测试专用：与真实生图同一个客户端（读 120 秒 / 整体 180 秒）。 */
                       private val imageClient: OkHttpClient = app.yejian.english.ai.HttpImageGenerator.imageClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON = "application/json".toMediaType()

    fun plan(c: ServiceConfig): TestPlan {
        val url = UrlResolver.resolve(c).toString().let { if (c.capability == Capability.OCR) OcrEndpoint.normalize(it) else it }
        val sample = when (c.capability) {
            Capability.TEXT -> "让模型给出 went 的原形（期望 go），含纯文本/结构化/流式三项"
            Capability.VISION -> "内置几何图：询问图中目标的颜色和形状（提示词不含答案）"
            Capability.OCR -> "内置两页无隐私图片样本（BLUE HARBOR 17 / GREEN HILL 29）"
            Capability.IMAGE -> "生成一张 256×256 小图（可能计费）"
            Capability.TTS -> "合成一小段语音（可能计费）"
            Capability.WEB -> "公开词典查询：define \"serendipity\""
        }
        return TestPlan(c, url.toString(), sample, if (c.capability == Capability.IMAGE) "可能按张计费" else "少量 token 费用")
    }

    private suspend fun send(c: ServiceConfig, req: Request, cancel: Cancellation?): Triple<Int, String, String?> = sendWith(client, req, cancel)
    private suspend fun sendWith(cl: OkHttpClient, req: Request, cancel: Cancellation?): Triple<Int, String, String?> = withContext(Dispatchers.IO) {
        val call = cl.newCall(req); cancel?.call = call
        if (cancel?.cancelled == true) throw java.io.IOException("Canceled")
        call.execute().use { r -> Triple(r.code, r.body.string(), r.header("Content-Type")) }
    }

    private fun auth(c: ServiceConfig): Pair<String?, TestOutcome?> = when (val k = vault.checkFor(c)) {
        is CredentialCheck.Ok -> k.secret to null
        is CredentialCheck.NeedsRebind -> null to TestOutcome(TestStatus.FAILED, "凭据绑定在 ${k.from}，目标为 ${k.to}：需要重新确认后才会发送")
        CredentialCheck.Missing -> null to TestOutcome(TestStatus.FAILED, "未设置密钥")
    }

    private fun req(c: ServiceConfig, secret: String, body: JsonObject, url: HttpUrl = UrlResolver.resolve(c)) =
        Request.Builder().url(url).header("Authorization", "Bearer $secret").post(body.toString().toRequestBody(JSON)).build()

    private fun chatBody(c: ServiceConfig, user: String, extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("model", c.model)
        putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", user) } }
        ThinkingParams.map(c.thinking, c.effort).forEach { (k, v) -> put(k, toJson(v)) }
        extra()
    }
    private fun toJson(v: Any): JsonElement = when (v) { is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value!!) }); is String -> JsonPrimitive(v); is Number -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }

    private suspend fun guarded(c: ServiceConfig, cancel: Cancellation?, block: suspend (String) -> TestOutcome): TestOutcome {
        if (cancel?.cancelled == true) return TestOutcome(TestStatus.CANCELLED, "已取消，未发送请求")
        val (secret, err) = auth(c); if (err != null) return err
        return try { block(secret!!) } catch (e: Exception) {
            val k = FailureClassifier.fromException(e)
            TestOutcome(if (k == FailureKind.CANCELLED) TestStatus.CANCELLED else TestStatus.FAILED, k.zh + "：" + k.advice, k)
        }
    }
    private fun httpFail(code: Int, ct: String?, body: String): TestOutcome? = FailureClassifier.fromHttp(code, ct, body)?.let { TestOutcome(TestStatus.FAILED, it.zh + "：" + it.advice, it, code) }
    private fun contentOf(body: String): String? = runCatching { json.parseToJsonElement(body).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content }.getOrNull()

    /** 通用文本：纯文本 / 结构化 / 流式 三项。 */
    suspend fun testText(c: ServiceConfig, cancel: Cancellation? = null): TestOutcome = guarded(c, cancel) { s ->
        val sub = LinkedHashMap<String, TestStatus>(); var lastFail: TestOutcome? = null
        val (c1, b1, t1) = send(c, req(c, s, chatBody(c, "What is the base form of the English verb \"went\"? Reply with one word.")), cancel)
        sub["纯文本"] = httpFail(c1, t1, b1)?.also { lastFail = it }?.let { TestStatus.FAILED } ?: if (contentOf(b1)?.trim()?.trim('.')?.lowercase() == "go") TestStatus.PASSED else TestStatus.FAILED
        val (c2, b2, t2) = send(c, req(c, s, chatBody(c, "Return JSON {\"lemma\": base form of \"went\"}") { putJsonObject("response_format") { put("type", "json_object") } }), cancel)
        sub["结构化"] = httpFail(c2, t2, b2)?.also { lastFail = it }?.let { TestStatus.FAILED } ?: if (runCatching { json.parseToJsonElement(contentOf(b2)!!).jsonObject["lemma"]!!.jsonPrimitive.content.lowercase() == "go" }.getOrDefault(false)) TestStatus.PASSED else TestStatus.FAILED
        val (c3, b3, t3) = send(c, req(c, s, chatBody(c, "Base form of went? One word.") { put("stream", true) }), cancel)
        sub["流式"] = httpFail(c3, t3, b3)?.also { lastFail = it }?.let { TestStatus.FAILED } ?: run {
            val text = b3.lines().filter { it.startsWith("data:") && !it.contains("[DONE]") }.mapNotNull { l -> runCatching { json.parseToJsonElement(l.removePrefix("data:").trim()).jsonObject["choices"]!!.jsonArray[0].jsonObject["delta"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull }.getOrNull() }.joinToString("")
            if (text.trim().trim('.').lowercase() == "go") TestStatus.PASSED else TestStatus.FAILED }
        val passed = sub.values.count { it == TestStatus.PASSED }
        val st = when (passed) { 3 -> TestStatus.PASSED; 0 -> TestStatus.FAILED; else -> TestStatus.PARTIAL }
        TestOutcome(st, sub.entries.joinToString { it.key + ":" + it.value.zh }, lastFail?.failure, lastFail?.httpCode, sub, 3)
    }

    /** 思考模式：拒绝 / 已接受但未证实 / 可验证（有推理内容字段）。绝不按速度判断。 */
    suspend fun testThinking(c: ServiceConfig, cancel: Cancellation? = null): TestOutcome = guarded(c, cancel) { s ->
        val sub = LinkedHashMap<String, TestStatus>()
        for (mode in listOf(ThinkingMode.ON, ThinkingMode.OFF)) {
            val cc = c.copy(thinking = mode)
            val (code, body, _) = send(cc, req(cc, s, chatBody(cc, "Base form of went? One word.")), cancel)
            sub[if (mode == ThinkingMode.ON) "开启" else "关闭"] = when {
                code == 400 -> TestStatus.FAILED
                code !in 200..299 -> TestStatus.FAILED
                else -> {
                    val msg = runCatching { json.parseToJsonElement(body).jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject }.getOrNull()
                    val hasReasoning = msg?.get("reasoning_content")?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
                    val usageReasoning = runCatching { json.parseToJsonElement(body).jsonObject["usage"]!!.jsonObject["completion_tokens_details"]!!.jsonObject["reasoning_tokens"]!!.jsonPrimitive.int }.getOrNull()
                    when (mode) {
                        ThinkingMode.ON -> if (hasReasoning || (usageReasoning ?: 0) > 0) TestStatus.PASSED else TestStatus.UNVERIFIED
                        else -> if (hasReasoning || (usageReasoning ?: 0) > 0) TestStatus.FAILED else if (usageReasoning == 0) TestStatus.PASSED else TestStatus.UNVERIFIED
                    }
                }
            }
        }
        val st = when { sub.values.all { it == TestStatus.PASSED } -> TestStatus.PASSED; sub.values.any { it == TestStatus.FAILED } -> TestStatus.FAILED; else -> TestStatus.UNVERIFIED }
        val eff = ThinkingChoices.effective(c.baseUrl, c.effort)
        val tested = "实际测试：思考开启 · " + (c.effort?.let { "reasoning_effort=" + it + (if (eff != it) "（服务端按 " + eff + "）" else "") } ?: "未指定强度（服务默认）") + "；思考关闭"
        TestOutcome(st, tested + "。 " + sub.entries.joinToString { "思考" + it.key + ":" + if (it.value == TestStatus.FAILED) "参数被拒绝或未生效" else it.value.zh }, subItems = sub, requestsSent = 2)
    }

    /** 视觉：内置几何图（红色三角形），提示词不含答案。 */
    suspend fun testVision(c: ServiceConfig, imagePngBase64: String, cancel: Cancellation? = null): TestOutcome = guarded(c, cancel) { s ->
        val body = buildJsonObject { put("model", c.model); putJsonArray("messages") { addJsonObject { put("role", "user"); putJsonArray("content") {
            addJsonObject { put("type", "text"); put("text", "What colour and shape is the single object in this picture? Answer: <colour> <shape>.") }
            addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:image/png;base64,$imagePngBase64") } } } } } }
        val (code, b, ct) = send(c, req(c, s, body), cancel)
        httpFail(code, ct, b) ?: run { val t = contentOf(b)?.lowercase().orEmpty()
            if (t.contains("red") && t.contains("triangle")) TestOutcome(TestStatus.PASSED, "识别正确", requestsSent = 1) else TestOutcome(TestStatus.FAILED, "颜色/形状不符：$t", FailureKind.STRUCTURE, requestsSent = 1) }
    }

    /** OCR：两页样本，核对页数、页序与两处文字。 */
    suspend fun testOcr(c: ServiceConfig, samplePdf: ByteArray, cancel: Cancellation? = null): TestOutcome = guarded(c, cancel) { s ->
        val svc = DeepSeekOcrService(OcrEndpoint.normalize(UrlResolver.resolve(c).toString()), { s }, client)
        val r = runCatching { svc.recognize(OcrUpload("yejian-ocr-sample.pdf", "application/pdf", samplePdf, listOf(1, 2)), OcrPurpose.TEXT) }
        (r.exceptionOrNull() as? OcrApiException)?.let { e -> return@guarded TestOutcome(TestStatus.FAILED, e.message.orEmpty()) }
        r.exceptionOrNull()?.let { e -> val code = Regex("HTTP (\\d+)").find(e.message.orEmpty())?.groupValues?.get(1)?.toInt()
            val k = code?.let { FailureClassifier.fromHttp(it, null, "x") } ?: FailureClassifier.fromException(e); return@guarded TestOutcome(TestStatus.FAILED, k.zh, k, code) }
        val res = r.getOrThrow()
        val p1 = res.pages.firstOrNull { it.userPage == 1 }?.text.orEmpty(); val p2 = res.pages.firstOrNull { it.userPage == 2 }?.text.orEmpty()
        when {
            res.pages.size != 2 || res.missingUserPages.isNotEmpty() -> TestOutcome(TestStatus.FAILED, "页数不符/缺页", FailureKind.STRUCTURE, requestsSent = 1)
            p1.contains("BLUE HARBOR 17") && p2.contains("GREEN HILL 29") -> TestOutcome(TestStatus.PASSED, "两页文字与页序正确", requestsSent = 1)
            p1.contains("GREEN HILL 29") && p2.contains("BLUE HARBOR 17") -> TestOutcome(TestStatus.FAILED, "页序互换", FailureKind.STRUCTURE, requestsSent = 1)
            else -> TestOutcome(TestStatus.FAILED, "文字不符或为空（仅文件 ID 不算通过）", FailureKind.STRUCTURE, requestsSent = 1)
        }
    }

    /** 生图：提交 → 轮询至最终可解码图片；只有任务 ID 不通过；取消不发请求。 */
    suspend fun testImage(c: ServiceConfig, cancel: Cancellation? = null, pollDelayMs: Long = 50, maxPolls: Int = 3600): TestOutcome = guarded(c, cancel) { s ->
        var sent = 0
        val (code, b, ct) = sendWith(imageClient, req(c, s, buildJsonObject { put("model", c.model); put("prompt", "a small plain blue circle on white"); put("size", "256x256") }), cancel); sent++
        httpFail(code, ct, b)?.let { return@guarded it.copy(requestsSent = sent) }
        var obj = json.parseToJsonElement(b).jsonObject
        repeat(maxPolls) {
            imageBytes(obj)?.let { bytes -> return@guarded if (isDecodableImage(bytes)) TestOutcome(TestStatus.PASSED, "已得到可解码图片 ${bytes.size} 字节", requestsSent = sent) else TestOutcome(TestStatus.FAILED, "图片无法解码", FailureKind.STRUCTURE, requestsSent = sent) }
            val taskId = obj["task_id"]?.jsonPrimitive?.contentOrNull ?: obj["id"]?.jsonPrimitive?.contentOrNull
                ?: return@guarded TestOutcome(TestStatus.FAILED, "返回中没有图片", FailureKind.STRUCTURE, requestsSent = sent)
            val status = obj["status"]?.jsonPrimitive?.contentOrNull
            if (status == "failed") return@guarded TestOutcome(TestStatus.FAILED, "生成任务失败", FailureKind.SERVER, requestsSent = sent)
            if (cancel?.cancelled == true) return@guarded TestOutcome(TestStatus.CANCELLED, "已取消", requestsSent = sent)
            delay(pollDelayMs)
            if (cancel?.cancelled == true) return@guarded TestOutcome(TestStatus.CANCELLED, "已取消", requestsSent = sent)
            val pollUrl = UrlResolver.resolve(c).newBuilder().addPathSegment(taskId).build()
            val (pc, pb, pct) = sendWith(imageClient, Request.Builder().url(pollUrl).header("Authorization", "Bearer $s").get().build(), cancel); sent++
            httpFail(pc, pct, pb)?.let { return@guarded it.copy(requestsSent = sent) }
            obj = json.parseToJsonElement(pb).jsonObject
        }
        TestOutcome(TestStatus.FAILED, "轮询超时，只拿到任务 ID 不算通过", FailureKind.TIMEOUT, requestsSent = sent)
    }
    private fun imageBytes(o: JsonObject): ByteArray? {
        val b64 = o["data"]?.jsonArray?.firstOrNull()?.jsonObject?.get("b64_json")?.jsonPrimitive?.contentOrNull ?: o["image_base64"]?.jsonPrimitive?.contentOrNull ?: return null
        return runCatching { java.util.Base64.getDecoder().decode(b64) }.getOrNull()
    }
    fun isDecodableImage(b: ByteArray): Boolean = (b.size > 24 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()) ||
        (b.size > 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte())

    /** 联网：必须有结构化搜索结果或可核验工具记录 + 有效来源链接。 */
    suspend fun testWeb(c: ServiceConfig, cancel: Cancellation? = null): TestOutcome = guarded(c, cancel) { s ->
        val (code, b, ct) = send(c, req(c, s, buildJsonObject { put("query", "serendipity definition dictionary"); put("max_results", 3) }), cancel)
        httpFail(code, ct, b) ?: run {
            val o = runCatching { json.parseToJsonElement(b).jsonObject }.getOrNull() ?: return@run TestOutcome(TestStatus.FAILED, "结构错误", FailureKind.STRUCTURE, requestsSent = 1)
            val results = o["results"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
            val tool = o["tool_calls"]?.jsonArray.orEmpty().mapNotNull { (it as? JsonObject)?.get("result")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull }
            val urls = results.mapNotNull { it["url"]?.jsonPrimitive?.contentOrNull } + tool
            val valid = urls.filter { it.toHttpUrlOrNull()?.let { u -> u.scheme == "https" || u.scheme == "http" } == true }
            if (valid.isNotEmpty()) TestOutcome(TestStatus.PASSED, "得到 ${valid.size} 条有效来源", requestsSent = 1)
            else TestOutcome(TestStatus.FAILED, "无结构化结果或来源链接（模型自称已搜不算通过）", FailureKind.STRUCTURE, requestsSent = 1)
        }
    }
}
