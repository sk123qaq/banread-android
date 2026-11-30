package app.banread.app.ui.settings

import app.banread.model.AppFailure
import app.banread.model.AppFailureException

/**
 * 用户可见的错误文案：剥掉异常包装，只保留能读懂的要点。
 *
 * sync / BYOK 的错误以 [AppFailureException] 抛出，`message` 默认是
 * `NetworkOrSyncConflict(message=…)` 这样的类名包装，不能直接贴到界面上。
 */
internal fun userFacingErrorText(error: Throwable, fallback: String): String {
    val failure = (error as? AppFailureException)?.failure
    val raw = when (failure) {
        is AppFailure.ProviderAuthOrQuota -> providerAuthText(failure)
        is AppFailure.DesktopConnectionRequired -> "需要先配对桌面网关：${failure.featureName}"
        is AppFailure.UnsupportedDrmOrFormat -> failure.reason
        is AppFailure.CapacityPreflightBlocked -> failure.reason
        is AppFailure.ScannedPdfNeedsOcr -> "这本扫描版 PDF 需要先 OCR"
        is AppFailure.NetworkOrSyncConflict -> friendlyConflictText(failure.message)
        null -> error.message.orEmpty()
    }
    return unwrapFailureText(raw).ifBlank { fallback }
}

private fun providerAuthText(failure: AppFailure.ProviderAuthOrQuota): String {
    val detail = failure.message.trim()
    // 提供商自己的 message 常常已经带了「鉴权失败（HTTP xxx）」前缀，别重复一次。
    if (detail.startsWith("鉴权失败")) return detail
    val headline = "鉴权失败${failure.httpCode?.let { "（HTTP $it）" }.orEmpty()}"
    return if (detail.isEmpty()) headline else "$headline：$detail"
}

/** 同步/网络类内部 message 的中文化；未知的 message 原样保留。 */
internal fun friendlyConflictText(message: String): String {
    val detail = message.trim()
    return when {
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
