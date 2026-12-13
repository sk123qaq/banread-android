package app.banread.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class NodeBridgeTestHelperTest {

    @Test
    fun `resolveReaderAsset finds reader_bridge js regardless of starting working directory`() {
        val repoRoot = NodeBridgeTestHelper.resolveRepoRoot()
        val fromRoot = NodeBridgeTestHelper.resolveReaderAsset("reader_bridge.js", repoRoot)
        val fromModule = NodeBridgeTestHelper.resolveReaderAsset("reader_bridge.js", File(repoRoot, "module-reader"))
        val fromTestDir = NodeBridgeTestHelper.resolveReaderAsset(
            "reader_bridge.js",
            File(repoRoot, "module-reader/src/test"),
        )

        assertTrue(fromRoot.isFile)
        assertEquals(fromRoot.canonicalFile, fromModule.canonicalFile)
        assertEquals(fromRoot.canonicalFile, fromTestDir.canonicalFile)
    }

    @Test
    fun `resolveNodeExecutable returns a runnable node binary`() {
        val nodeBin = NodeBridgeTestHelper.resolveNodeExecutable()
        val proc = ProcessBuilder(nodeBin, "--version")
            .redirectErrorStream(true)
            .start()
        assertTrue("node --version timed out", proc.waitFor(5, TimeUnit.SECONDS))
        val output = proc.inputStream.bufferedReader().readText().trim()
        assertEquals("node --version failed: $output", 0, proc.exitValue())
        assertTrue("Expected version string starting with v, got '$output'", output.startsWith("v"))
    }
}
