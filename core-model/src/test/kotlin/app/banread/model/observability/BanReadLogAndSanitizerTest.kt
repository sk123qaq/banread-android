package app.banread.model.observability

import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BanReadLogAndSanitizerTest {

    @AfterEach
    fun tearDown() {
        BanReadLog.reset()
    }

    @Test
    fun `sanitizeText redacts auth headers, bare tokens, url credentials, query params, fragments, pins, and extra secrets`() {
        val raw = buildString {
            append("Authorization: Bearer tok_abc12345; ")
            append("Authorization: Basic dXNlcjpwYXNz; ")
            append("Authorization: Token tkn-99887766; ")
            append("Authorization: AWS4-HMAC-SHA256 Credential=AKIA12345/20261213/auto/s3/aws4_request, Signature=deadbeef00; ")
            append("x-api-key: my-xapi-secret-value; ")
            append("x-goog-api-key=goog-header-secret; ")
            append("api-key: header-api-key-val; ")
            append("x-auth-token: auth-tok-val; ")
            append("Bearer bareBearerToken98765 ")
            append("sk-openai-live-secret-123456 ")
            append("AIzaSyDummyGoogleKey1234567 ")
            append("https://alice:hunter2@dav.example.com/path?token=t1&key=k1&api_key=ak1&apikey=ak2&code=c1&secret=s1&pin=1234&sig=sg1&password=pw1&pass=p1&auth=au1&access_token=at1&refresh_token=rt1&X-Amz-Credential=cred1&X-Amz-Signature=sig1&X-Amz-Security-Token=st1#k=Base64Key999 ")
            append("bc-pair://v1?base=http://192.168.1.10:8080&token=pairSecret99 ")
            append("pin=4321 passcode=987654 code=654321 ")
            append("customLongSecretValue1234 customLongSecret short")
        }

        val sanitized = LogSanitizer.sanitizeText(
            raw = raw,
            extraSecrets = listOf("customLongSecret", "customLongSecretValue1234", "abc"),
        )

        listOf(
            "tok_abc12345",
            "dXNlcjpwYXNz",
            "tkn-99887766",
            "AKIA12345",
            "deadbeef00",
            "my-xapi-secret-value",
            "goog-header-secret",
            "header-api-key-val",
            "auth-tok-val",
            "bareBearerToken98765",
            "sk-openai-live-secret-123456",
            "AIzaSyDummyGoogleKey1234567",
            "alice:hunter2",
            "hunter2",
            "token=t1",
            "key=k1",
            "api_key=ak1",
            "apikey=ak2",
            "code=c1",
            "secret=s1",
            "pin=1234",
            "sig=sg1",
            "password=pw1",
            "pass=p1",
            "auth=au1",
            "access_token=at1",
            "refresh_token=rt1",
            "cred1",
            "sig1",
            "st1",
            "Base64Key999",
            "pairSecret99",
            "4321",
            "987654",
            "654321",
            "customLongSecretValue1234",
            "customLongSecret",
        ).forEach { secret ->
            assertFalse(sanitized.contains(secret), "Leaked secret '$secret' in: $sanitized")
        }

        assertTrue(sanitized.contains("[REDACTED]"))
        assertTrue(sanitized.contains("http://192.168.1.10:8080"))
        assertTrue(sanitized.contains("short"))
    }

    @Test
    fun `sanitizeText normalizes newlines and caps length, while sanitizeUrl handles R2 fragments and authority`() {
        val multiline = "line1\nline2\r\nline3 " + "x".repeat(1500)
        val normalized = LogSanitizer.sanitizeText(multiline)
        assertFalse(normalized.contains('\n'))
        assertFalse(normalized.contains('\r'))
        assertTrue(normalized.length <= 1024)

        val url = "https://u:p@r2.example.com/bucket/item.bin?X-Amz-Signature=abc123&safe=ok#key=fragSecret"
        val cleanUrl = LogSanitizer.sanitizeUrl(url)
        assertFalse(cleanUrl.contains("u:p"))
        assertFalse(cleanUrl.contains("abc123"))
        assertFalse(cleanUrl.contains("fragSecret"))
        assertTrue(cleanUrl.contains("safe=ok"))
        assertTrue(cleanUrl.contains("r2.example.com/bucket/item.bin"))
    }

    @Test
    fun `sanitizeThrowable includes class, sanitized message, and cause chain without leaking secrets`() {
        val root = IllegalStateException("Auth failed with sk-root-secret-88888 and pin=7788")
        val top = RuntimeException("Sync error at https://bob:pass99@sync.local/dav?token=tok77", root)
        val rendered = LogSanitizer.sanitizeThrowable(top, extraSecrets = listOf("extraTopSecret"))

        assertTrue(rendered.contains("RuntimeException"))
        assertTrue(rendered.contains("IllegalStateException"))
        assertFalse(rendered.contains("sk-root-secret-88888"))
        assertFalse(rendered.contains("7788"))
        assertFalse(rendered.contains("bob:pass99"))
        assertFalse(rendered.contains("tok77"))
        assertTrue(rendered.contains("[REDACTED]"))
    }

    @Test
    fun `BanReadLog sanitizes message and throwable BEFORE calling DiagnosticLogSink`() {
        val captured = mutableListOf<Triple<LogLevel, String, Pair<String, String?>>>()
        BanReadLog.install(
            object : DiagnosticLogSink {
                override fun write(
                    level: LogLevel,
                    tag: String,
                    sanitizedMessage: String,
                    sanitizedError: String?,
                ) {
                    captured += Triple(level, tag, sanitizedMessage to sanitizedError)
                }
            },
        )

        val secret = "sk-pre-sink-check-554433"
        val extra = "my-custom-extra-99"
        BanReadLog.w(
            tag = "SyncTest",
            message = "Upload failed for Bearer $secret with $extra",
            throwable = IllegalArgumentException("Bad token $secret and $extra"),
            extraSecrets = listOf(extra),
        )

        assertEquals(1, captured.size)
        val (level, tag, payload) = captured.single()
        assertEquals(LogLevel.WARN, level)
        assertEquals("SyncTest", tag)
        assertFalse(payload.first.contains(secret))
        assertFalse(payload.first.contains(extra))
        assertNotNull(payload.second)
        assertFalse(payload.second!!.contains(secret))
        assertFalse(payload.second!!.contains(extra))
    }

    @Test
    fun `runCatchingCancellable rethrows CancellationException and logFailure logs sanitized non-cancellation errors`() {
        val recorded = mutableListOf<Pair<LogLevel, String?>>()
        BanReadLog.install(
            object : DiagnosticLogSink {
                override fun write(
                    level: LogLevel,
                    tag: String,
                    sanitizedMessage: String,
                    sanitizedError: String?,
                ) {
                    recorded += level to "$sanitizedMessage | $sanitizedError"
                }
            },
        )

        assertThrows(CancellationException::class.java) {
            runCatchingCancellable {
                throw CancellationException("cancelled")
            }
        }

        val result = runCatchingCancellable {
            throw IllegalStateException("boom Bearer sk-fail-12345678")
        }.logFailure(tag = "OpTag", action = "load config", level = LogLevel.ERROR)

        assertTrue(result.isFailure)
        assertEquals(1, recorded.size)
        assertEquals(LogLevel.ERROR, recorded.single().first)
        assertFalse(recorded.single().second!!.contains("sk-fail-12345678"))
        assertTrue(recorded.single().second!!.contains("[REDACTED]"))
    }
}
