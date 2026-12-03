package app.banread.model

import java.net.ProtocolException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EndpointUrlPolicyTest {

    @Test
    fun `normalizes https public endpoint and trims trailing slash and blanks`() {
        assertEquals(
            "https://api.openai.com/v1",
            EndpointUrlPolicy.normalizeHttpBaseUrl("  https://api.openai.com/v1/  "),
        )
    }

    @Test
    fun `rejects public cleartext http with the user facing message`() {
        val error = assertThrows(AppFailureException::class.java) {
            EndpointUrlPolicy.normalizeHttpBaseUrl("http://api.openai.com/v1")
        }
        assertTrue(error.message!!.contains("Public endpoint must use https://"))
        assertTrue(error.message!!.contains("api.openai.com"))
    }

    @Test
    fun `allows loopback and private cleartext http`() {
        val allowed = listOf(
            "http://127.0.0.1:11434",
            "http://localhost:11434/v1",
            "http://192.168.1.8:11434",
            "http://10.0.2.2:8780",
            "http://172.20.1.5:8080",
            "http://100.64.0.9:8780",
            "http://[::1]:8780",
            "http://[fd7a:115c:a1e0::1]:8780",
            "http://[fe80::1]:8780",
            "http://ollama.lan:11434",
        )
        allowed.forEach { raw ->
            assertEquals(
                raw.trimEnd('/'),
                EndpointUrlPolicy.normalizeHttpBaseUrl(raw).trimEnd('/'),
            )
        }
    }

    @Test
    fun `rejects forged userinfo that disguises a public host`() {
        val error = assertThrows(AppFailureException::class.java) {
            EndpointUrlPolicy.normalizeHttpBaseUrl("http://127.0.0.1@evil.example.com:8780")
        }
        assertTrue(error.message!!.contains("evil.example.com"))
        assertTrue(error.message!!.contains("Public endpoint must use https://"))
    }

    @Test
    fun `rejects malformed urls with the canonical wording`() {
        val malformed = listOf(
            "ftp://example.com/v1",
            "http://",
            "not a url",
            "http://127.0.0.1:99999",
            "http://127.0.0.1:",
            "http://127.0.0.1:abc",
        )
        malformed.forEach { raw ->
            val error = assertThrows(AppFailureException::class.java) {
                EndpointUrlPolicy.normalizeHttpBaseUrl(raw)
            }
            assertTrue(
                error.message!!.contains("URL must use http:// or https:// with host: $raw"),
                "unexpected message for $raw: ${error.message}",
            )
        }
    }

    @Test
    fun `loopback classification matches lan sharing rules`() {
        val privateHosts = listOf(
            "localhost",
            "127.0.0.1",
            "127.8.9.10",
            "::1",
            "0:0:0:0:0:0:0:1",
            "10.0.2.2",
            "10.1.2.3",
            "172.16.0.1",
            "172.31.255.254",
            "192.168.0.1",
            "100.64.0.1",
            "100.127.255.254",
            "fd12:3456::1",
            "fc00::1",
            "fe80::1",
            "myhost.local",
            "nas.lan",
            "router.home.arpa",
        )
        privateHosts.forEach { assertTrue(EndpointUrlPolicy.isPrivateOrLoopbackHost(it), it) }

        val publicHosts = listOf(
            "api.openai.com",
            "8.8.8.8",
            "172.32.0.1",
            "192.169.0.1",
            "100.128.0.1",
            "2001:4860:4860::8888",
            ".local",
            "..",
            "",
        )
        publicHosts.forEach { assertFalse(EndpointUrlPolicy.isPrivateOrLoopbackHost(it), it) }
    }

    @Test
    fun `tailscale cgnat classification is limited to the shared range`() {
        assertTrue(EndpointUrlPolicy.isTailscaleCgnatIpv4("100.64.0.1"))
        assertTrue(EndpointUrlPolicy.isTailscaleCgnatIpv4("100.127.255.255"))
        assertFalse(EndpointUrlPolicy.isTailscaleCgnatIpv4("100.63.255.255"))
        assertFalse(EndpointUrlPolicy.isTailscaleCgnatIpv4("100.128.0.0"))
        assertFalse(EndpointUrlPolicy.isTailscaleCgnatIpv4("not-an-ip"))
    }

    @Test
    fun `transport guard blocks only public cleartext`() {
        EndpointUrlPolicy.checkTransportAllowed("https", "api.openai.com")
        EndpointUrlPolicy.checkTransportAllowed("http", "127.0.0.1")
        EndpointUrlPolicy.checkTransportAllowed("HTTP", "192.168.1.8")

        val error = assertThrows(ProtocolException::class.java) {
            EndpointUrlPolicy.checkTransportAllowed("http", "api.openai.com")
        }
        assertTrue(error.message!!.contains("Public endpoint must use https:// (api.openai.com)"))

        val uriError = assertThrows(ProtocolException::class.java) {
            EndpointUrlPolicy.checkTransportAllowed(java.net.URI("http://example.com/v1"))
        }
        assertTrue(uriError.message!!.contains("example.com"))
    }
}
