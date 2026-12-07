package app.banread.app.ui.common

import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 用户可见的错误文案：剥掉异常包装，只保留能读懂的要点。
 *
 * sync / BYOK 的错误以 [AppFailureException] 抛出，`message` 默认是
 * `NetworkOrSyncConflict(message=…)` 这样的类名包装，不能直接贴到界面上。
 */
internal fun userFacingErrorText(error: Throwable, fallback: String): String {
    val failure = (error as? AppFailureException)?.failure
    if (failure != null) return userFacingFailureText(failure, fallback)
    val raw = unwrapFailureText(error.message.orEmpty())
    return readableNetworkOrIoText(error, raw).ifBlank { fallback }
}

internal fun userFacingFailureText(failure: AppFailure, fallback: String): String = when (failure) {
    is AppFailure.ProviderAuthOrQuota -> providerAuthText(failure)
    is AppFailure.DesktopConnectionRequired -> "需要先配对桌面网关：${failure.featureName}"
    is AppFailure.UnsupportedDrmOrFormat -> friendlyFormatErrorText(failure.reason)
    is AppFailure.CapacityPreflightBlocked -> failure.reason
    is AppFailure.ScannedPdfNeedsOcr -> "这本扫描版 PDF 需要先 OCR"
    is AppFailure.NetworkOrSyncConflict -> friendlyConflictText(failure.message)
}.ifBlank { fallback }

private fun friendlyFormatErrorText(reason: String): String {
    val clean = reason.trim()
    val isSfntError = clean.contains("SFNT", ignoreCase = true) ||
        clean.contains("font magic", ignoreCase = true) ||
        clean.contains("TTC font", ignoreCase = true) ||
        clean.contains("Font file is missing", ignoreCase = true)
    if (isSfntError) {
        return "文件头校验未通过，仅支持有效的 .ttf / .otf / .ttc 字体文件"
    }
    return clean
}

private fun providerAuthText(failure: AppFailure.ProviderAuthOrQuota): String {
    val detail = failure.message.trim()
    if (detail.contains("No LLM provider configured", ignoreCase = true) ||
        detail.contains("No active LLM provider", ignoreCase = true)
    ) {
        return "尚未配置 AI 模型，请先前往「设置 → AI 模型」添加"
    }
    // 提供商自己的 message 常常已经带了「鉴权失败（HTTP xxx）」前缀，别重复一次。
    if (detail.startsWith("鉴权失败")) return detail
    val headline = "鉴权失败${failure.httpCode?.let { "（HTTP $it）" }.orEmpty()}"
    return if (detail.isEmpty()) headline else "$headline：$detail"
}

/** 同步/网络类内部 message 的中文化；未知的 message 原样保留。 */
internal fun friendlyConflictText(message: String): String {
    val detail = message.trim()
    return when {
        detail.contains("No LLM provider configured", ignoreCase = true) ||
            detail.contains("No active LLM provider", ignoreCase = true) ->
            "尚未配置 AI 模型，请先前往「设置 → AI 模型」添加"
        detail.startsWith("Invalid URL:") ->
            "地址需以 http:// 或 https:// 开头并包含主机名：${
                detail.removePrefix("Invalid URL:").trim()
            }"
        detail.startsWith("URL must use http:// or https:// with host:") ->
            "地址需以 http:// 或 https:// 开头并包含主机名：${
                detail.removePrefix("URL must use http:// or https:// with host:").trim()
            }"
        detail.startsWith("Public endpoint must use https://") ->
            "公网地址必须使用 https://（${detail.removePrefix("Public endpoint must use https://").trim().trim('(', ')')}）"
        else -> detail
    }
}

private fun readableNetworkOrIoText(error: Throwable, raw: String): String {
    val text = raw.trim()
    if (text.contains("No LLM provider configured", ignoreCase = true) ||
        text.contains("No active LLM provider", ignoreCase = true)
    ) {
        return "尚未配置 AI 模型，请先前往「设置 → AI 模型」添加"
    }
    return when (error) {
        is UnknownHostException -> "无法解析服务器地址，请检查网络或地址拼写"
        is SocketTimeoutException -> "连接超时，请稍后重试"
        is ConnectException -> "无法连接到目标服务"
        is SSLException -> "安全连接（HTTPS/TLS）建立失败"
        is FileNotFoundException -> "找不到本地文件或文件已被移动"
        is SecurityException -> "缺少文件或系统访问权限"
        else -> text
    }
}

/** 地址类错误是否指向 Endpoint 字段。 */
internal fun isEndpointFailure(error: Throwable): Boolean {
    val failure = (error as? AppFailureException)?.failure as? AppFailure.NetworkOrSyncConflict ?: return false
    return failure.message.startsWith("Invalid URL:") ||
        failure.message.startsWith("URL must use http:// or https:// with host:") ||
        failure.message.startsWith("Public endpoint must use https://")
}

private val failureWrapper = Regex(
    """^[A-Za-z_][A-Za-z0-9_.$]*\(message=(.*)\)$""",
    RegexOption.DOT_MATCHES_ALL,
)

/** 兜底：剥掉 `SomeFailure(message=…)` 这类包装，不管它来自哪一层。 */
internal fun unwrapFailureText(text: String): String =
    failureWrapper.matchEntire(text.trim())?.groupValues?.get(1)?.trim() ?: text.trim()
