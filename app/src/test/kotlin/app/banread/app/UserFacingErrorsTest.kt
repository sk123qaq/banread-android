package app.banread.app

import app.banread.app.ui.common.friendlyConflictText
import app.banread.app.ui.common.unwrapFailureText
import app.banread.app.ui.common.userFacingErrorText
import app.banread.app.ui.common.userFacingErrorText as commonUserFacingErrorText
import app.banread.app.ui.common.userFacingFailureText
import app.banread.model.AppFailure
import app.banread.model.AppFailureException
import app.banread.model.WorkId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

class UserFacingErrorsTest {

    @Test
    fun `sync conflict wrapper is unwrapped so UI text has no class name or message marker`() {
        val error = AppFailureException(
            AppFailure.NetworkOrSyncConflict("Invalid URL: https://<account-id>.r2.cloudflarestorage.com"),
        )
        // AppFailureException 默认 message 就是界面曾经直接贴出来的包装文本。
        assertTrue(error.message!!.contains("NetworkOrSyncConflict(message="))

        val text = userFacingErrorText(error, "请检查配置")

        assertFalse(text.contains("NetworkOrSyncConflict"))
        assertFalse(text.contains("message="))
        assertEquals(
            "地址需以 http:// 或 https:// 开头并包含主机名：https://<account-id>.r2.cloudflarestorage.com",
            text,
        )
        assertFalse(text.contains("无效"))
    }

    @Test
    fun `conflict messages that already contain parentheses survive unwrapping intact`() {
        val error = AppFailureException(
            AppFailure.NetworkOrSyncConflict("Public endpoint must use https:// (example.com)"),
        )

        val text = userFacingErrorText(error, "请检查配置")

        assertFalse(text.contains("NetworkOrSyncConflict"))
        assertEquals("公网地址必须使用 https://（example.com）", text)
    }

    @Test
    fun `provider auth failures keep the http code and message without the wrapper`() {
        val error = AppFailureException(
            AppFailure.ProviderAuthOrQuota(providerId = "deepseek", httpCode = 401, message = "鉴权失败（HTTP 401）"),
        )

        val text = userFacingErrorText(error, "网络不可达")

        assertFalse(text.contains("NetworkOrSyncConflict"))
        assertFalse(text.contains("message="))
        assertEquals("鉴权失败（HTTP 401）", text)
        assertEquals(
            "鉴权失败（HTTP 401）：请检查 API Key",
            userFacingErrorText(
                AppFailureException(AppFailure.ProviderAuthOrQuota("deepseek", 401, "请检查 API Key")),
                "网络不可达",
            ),
        )
    }

    @Test
    fun `provider auth failures that really mean no model configured map to settings guidance`() {
        val noModel = AppFailure.ProviderAuthOrQuota(
            providerId = "deepseek",
            httpCode = 400,
            message = "No LLM provider configured",
        )

        val text = userFacingFailureText(noModel, "网络不可达")

        assertEquals("尚未配置 AI 模型，请先前往「设置 → AI 模型」添加", text)
        assertFalse(text.contains("No LLM provider configured"))
        assertEquals(text, userFacingErrorText(AppFailureException(noModel), "网络不可达"))
    }

    @Test
    fun `unknown throwables and blank messages fall back to natural text`() {
        assertEquals("网络不可达", userFacingErrorText(RuntimeException("  "), "网络不可达"))
        assertEquals(
            "这本扫描版 PDF 需要先 OCR",
            userFacingErrorText(AppFailureException(AppFailure.ScannedPdfNeedsOcr(WorkId("w1")), ""), "请检查配置"),
        )
    }

    @Test
    fun `raw wrapper text is unwrapped even when no typed failure is available`() {
        assertEquals(
            "Bucket 不能为空",
            unwrapFailureText("NetworkOrSyncConflict(message=Bucket 不能为空)"),
        )
    }

    @Test
    fun `network exception messages are localized without leaking java class names`() {
        val cases = listOf(
            UnknownHostException("api.example.invalid") to "无法解析服务器地址",
            SocketTimeoutException("timeout") to "连接超时",
            ConnectException("failed to connect") to "无法连接到目标服务",
            SSLException("handshake failed") to "安全连接",
            FileNotFoundException("/sdcard/book.epub") to "找不到本地文件",
            SecurityException("permission denied") to "缺少文件或系统访问权限",
        )
        for ((error, expectedFragment) in cases) {
            val text = commonUserFacingErrorText(error, "操作失败")
            assertTrue("$error -> $text", text.contains(expectedFragment))
            assertFalse("$error -> $text", text.contains("java."))
            assertFalse("$error -> $text", text.contains("Exception"))
        }
    }

    @Test
    fun `endpoint messages are translated for users`() {
        assertEquals(
            "地址需以 http:// 或 https:// 开头并包含主机名：r2.example.com",
            friendlyConflictText("URL must use http:// or https:// with host: r2.example.com"),
        )
    }
}
