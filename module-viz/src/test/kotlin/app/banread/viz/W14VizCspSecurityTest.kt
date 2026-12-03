package app.banread.viz

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class W14VizCspSecurityTest {

    private fun hostHtml(): String {
        val candidates = listOf(
            File("src/main/assets/viz/mobile_viz_host.html"),
            File("module-viz/src/main/assets/viz/mobile_viz_host.html"),
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun `viz host declares a strict offline csp`() {
        val html = hostHtml()
        assertTrue(html.contains("""<meta http-equiv="Content-Security-Policy""""))
        val csp = Regex("""Content-Security-Policy"\s+content="([^"]+)"""")
            .find(html)?.groupValues?.get(1)
        assertNotNull(csp)
        val directives = csp!!.split(';').map { it.trim() }
        fun directive(name: String): String = directives.first { it.startsWith("$name ") }

        assertTrue(directive("default-src").endsWith("'none'"))
        val scriptSrc = directive("script-src")
        assertFalse(scriptSrc, scriptSrc.contains("'unsafe-inline'"))
        assertFalse(scriptSrc, scriptSrc.contains("'unsafe-eval'"))
        assertFalse(scriptSrc, scriptSrc.contains("http:"))
        assertTrue(scriptSrc, scriptSrc.contains("'self'"))
        assertTrue(directive("connect-src").endsWith("'none'"))
        assertTrue(directive("object-src").endsWith("'none'"))
        assertTrue(directive("base-uri").endsWith("'none'"))
        assertTrue(directive("style-src").contains("'unsafe-inline'"))
    }
}
