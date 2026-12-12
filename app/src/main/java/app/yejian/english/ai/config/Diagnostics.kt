package app.yejian.english.ai.config

import java.io.IOException
import java.io.InterruptedIOException
import javax.net.ssl.SSLException

enum class FailureKind(val zh: String, val advice: String) {
    CONNECTION("连接失败", "检查网络、地址与端口"), CERTIFICATE("证书错误", "确认服务使用有效 HTTPS 证书；应用不会绕过证书校验"),
    UNAUTHORIZED("401 鉴权失败", "检查密钥是否正确、是否绑定到该主机"), FORBIDDEN("403 无权限", "确认账号已开通该能力或额度"),
    NOT_FOUND("404 路径不存在", "检查路径前缀、端口与完整 Endpoint 模式"), BAD_REQUEST("400 参数被拒绝", "关闭不支持的参数（如思考模式）后重试"),
    TOO_LARGE("413 内容过大", "缩小样本或分批"), RATE_LIMIT("429 频率/额度限制", "稍后重试或检查额度"), TIMEOUT("超时", "稍后重试或调大超时"),
    SERVER("5xx 服务端错误", "服务暂时不可用，稍后重试"), HTML("返回了网页而非接口数据", "地址可能指向网页或登录页，检查路径"),
    EMPTY("200 空响应", "服务未返回内容，检查模型与路径"), STRUCTURE("返回结构不符", "确认服务兼容该协议"), CANCELLED("已取消", "")
}

object FailureClassifier {
    fun fromHttp(code: Int, contentType: String?, body: String): FailureKind? = when {
        code == 401 -> FailureKind.UNAUTHORIZED; code == 403 -> FailureKind.FORBIDDEN; code == 404 -> FailureKind.NOT_FOUND
        code == 400 -> FailureKind.BAD_REQUEST; code == 413 -> FailureKind.TOO_LARGE; code == 429 -> FailureKind.RATE_LIMIT
        code >= 500 -> FailureKind.SERVER
        code in 200..299 && (contentType?.contains("html") == true || body.trimStart().startsWith("<")) -> FailureKind.HTML
        code in 200..299 && body.isBlank() -> FailureKind.EMPTY
        else -> null
    }
    fun fromException(e: Throwable): FailureKind = when (e) {
        is SSLException -> FailureKind.CERTIFICATE
        is InterruptedIOException -> if (e.message?.contains("cancel", true) == true || e.message == "Canceled") FailureKind.CANCELLED else FailureKind.TIMEOUT
        is IOException -> if (e.message?.contains("Canceled", true) == true) FailureKind.CANCELLED else FailureKind.CONNECTION
        else -> FailureKind.STRUCTURE
    }
}

/** 脱敏诊断：不含密钥、鉴权头、私人正文。 */
object Diagnostics {
    private val secretPatterns = listOf(Regex("(?i)bearer\\s+[A-Za-z0-9._\\-]+"), Regex("sk-[A-Za-z0-9_\\-]{4,}"), Regex("(?i)(api[_-]?key|token|authorization)[\"']?\\s*[:=]\\s*[\"']?[^\\s\"',}]+"))
    fun redact(s: String, extraSecrets: List<String> = emptyList()): String {
        var r = s
        extraSecrets.filter { it.length >= 4 }.forEach { r = r.replace(it, "«已隐藏»") }
        secretPatterns.forEach { p -> r = p.replace(r, "«已隐藏»") }
        return r
    }
    fun report(c: ServiceConfig, kind: FailureKind?, httpCode: Int?, secret: String?): String = redact(buildString {
        appendLine("能力：${c.capability.zh}")
        appendLine("目标：" + runCatching { UrlResolver.resolve(c).let { it.scheme + "://" + it.host + ":" + it.port + it.encodedPath } }.getOrDefault("无效地址"))
        appendLine("模型：${c.model.ifEmpty { "—" }}  思考：${c.thinking}")
        appendLine("结果：${kind?.zh ?: "成功"}" + (httpCode?.let { " (HTTP $it)" } ?: ""))
        kind?.let { appendLine("建议：${it.advice}") }
        appendLine("凭据：${Masking.mask(secret)}")
    }, listOfNotNull(secret))
}
