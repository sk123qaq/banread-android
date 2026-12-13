package app.banread.reader

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class W33ReaderPinPerformanceTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `listener registration is idempotent and pin relocation diffs only changed blocks`() {
        val bridge = NodeBridgeTestHelper.resolveReaderAsset("reader_bridge.js")
        val script = temp.newFile("w33_bridge_pins.js")
        javaClass.getResourceAsStream("/w33_bridge_pins.js")!!.use { input ->
            script.outputStream().use { output -> input.copyTo(output) }
        }
        val process = ProcessBuilder(
            NodeBridgeTestHelper.resolveNodeExecutable(),
            script.absolutePath,
            bridge.absolutePath,
        ).redirectErrorStream(true).start()
        val finished = process.waitFor(10, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(output, 0, process.exitValue())
    }
}
