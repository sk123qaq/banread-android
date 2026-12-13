package app.banread.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.diagnostics.FileDiagnosticLogSink
import app.banread.app.ui.settings.AppearanceSettingsViewModel
import app.banread.model.observability.BanReadLog
import app.banread.model.observability.LogLevel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W41ReleaseAssetsAndDiagnosticsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        BanReadLog.reset()
    }

    @Test
    fun `manifest, adaptive icon xmls, and multi-density png slices match release asset contract`() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile)
        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = dbf.newDocumentBuilder().parse(manifest)
        val appEl = doc.getElementsByTagName("application").item(0) as Element
        assertEquals(
            "@mipmap/ic_launcher",
            appEl.getAttributeNS("http://schemas.android.com/apk/res/android", "icon"),
        )
        assertEquals(
            "@mipmap/ic_launcher_round",
            appEl.getAttributeNS("http://schemas.android.com/apk/res/android", "roundIcon"),
        )

        listOf("ic_launcher.xml", "ic_launcher_round.xml").forEach { name ->
            val xml = resolveAppFile("src/main/res/mipmap-anydpi-v26/$name").readText()
            assertTrue("$name missing <background>", xml.contains("<background") && xml.contains("@drawable/ic_launcher_background"))
            assertTrue("$name missing <foreground>", xml.contains("<foreground") && xml.contains("@drawable/ic_launcher_foreground"))
            assertTrue("$name missing <monochrome>", xml.contains("<monochrome") && xml.contains("@drawable/ic_launcher_monochrome"))
        }

        listOf(
            "ic_launcher_background.xml",
            "ic_launcher_foreground.xml",
            "ic_launcher_monochrome.xml",
        ).forEach { drawable ->
            assertTrue("Missing drawable $drawable", resolveAppFile("src/main/res/drawable/$drawable").isFile)
        }

        val expectedSizes = mapOf(
            "mipmap-mdpi" to 48,
            "mipmap-hdpi" to 72,
            "mipmap-xhdpi" to 96,
            "mipmap-xxhdpi" to 144,
            "mipmap-xxxhdpi" to 192,
        )
        expectedSizes.forEach { (density, px) ->
            listOf("ic_launcher.png", "ic_launcher_round.png").forEach { pngName ->
                val pngFile = resolveAppFile("src/main/res/$density/$pngName")
                assertTrue("Missing $density/$pngName", pngFile.isFile)
                val bytes = pngFile.readBytes()
                assertTrue("$density/$pngName must be valid PNG", bytes.size >= 24 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte())
                val buf = ByteBuffer.wrap(bytes, 16, 8)
                val width = buf.int
                val height = buf.int
                assertEquals("$density/$pngName width", px, width)
                assertEquals("$density/$pngName height", px, height)
            }
        }
    }

    @Test
    fun `FileDiagnosticLogSink enforces debug vs release logcat gating, size-capped rotation, redacted exports, and clear`() {
        val debugEvents = mutableListOf<LogLevel>()
        val releaseEvents = mutableListOf<LogLevel>()
        var tick = 0L

        val debugRoot = tempFolder.newFolder("diag_debug")
        val debugSink = FileDiagnosticLogSink(
            diagnosticsRoot = debugRoot,
            isDebugBuild = true,
            maxFileBytes = 512L,
            maxExports = 3,
            clock = { Instant.ofEpochSecond(1_700_000_000L + tick++) },
            platformLogger = { level, _, _, _ -> debugEvents += level },
        )
        BanReadLog.install(debugSink)
        BanReadLog.d("TagD", "debug detail")
        BanReadLog.i("TagI", "info detail")
        BanReadLog.w("TagW", "warn detail")
        BanReadLog.e("TagE", "error detail")
        assertEquals(listOf(LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR), debugEvents)

        val releaseRoot = tempFolder.newFolder("diag_release")
        val releaseSink = FileDiagnosticLogSink(
            diagnosticsRoot = releaseRoot,
            isDebugBuild = false,
            maxFileBytes = 420L,
            maxExports = 3,
            clock = { Instant.ofEpochSecond(1_700_001_000L + tick++) },
            platformLogger = { level, _, _, _ -> releaseEvents += level },
        )
        BanReadLog.install(releaseSink)
        BanReadLog.d("TagD", "should never hit file or release logcat sk-secret-debug-111111")
        BanReadLog.i("TagI", "info-only-in-file Bearer sk-info-leak-222222")
        repeat(12) { idx ->
            BanReadLog.w("Sync", "rotation line #$idx payload=${"a".repeat(40)} pin=9876")
        }
        BanReadLog.e("Sync", "fatal err", IllegalStateException("fail at https://u:p@host/dav?token=tok123"))

        assertTrue(releaseEvents.none { it == LogLevel.DEBUG || it == LogLevel.INFO })
        assertTrue(releaseEvents.contains(LogLevel.WARN))
        assertTrue(releaseEvents.contains(LogLevel.ERROR))

        val activeLog = File(releaseRoot, FileDiagnosticLogSink.ACTIVE_FILE_NAME)
        val backupLog = File(releaseRoot, FileDiagnosticLogSink.BACKUP_FILE_NAME)
        assertTrue(activeLog.isFile)
        assertTrue(backupLog.isFile)
        assertTrue(activeLog.length() <= 420L)
        assertTrue(backupLog.length() <= 420L)

        val exports = (1..4).map {
            releaseSink.exportDiagnosticBundle(
                appVersion = "0.1.0",
                buildType = "release",
                apiLevel = 35,
                deviceModel = "Pixel 6",
            )
        }
        val exportsDir = File(releaseRoot, FileDiagnosticLogSink.EXPORTS_DIR_NAME)
        val remainingExports = exportsDir.listFiles()?.toList().orEmpty()
        assertEquals(3, remainingExports.size)

        val latestContent = exports.last().readText(Charsets.UTF_8)
        assertTrue(latestContent.contains("AppVersion: 0.1.0"))
        assertTrue(latestContent.contains("BuildType: release"))
        assertTrue(latestContent.contains("AndroidApi: 35"))
        assertTrue(latestContent.contains("DeviceModel: Pixel 6"))
        assertFalse(latestContent.contains("sk-secret-debug-111111"))
        assertFalse(latestContent.contains("sk-info-leak-222222"))
        assertFalse(latestContent.contains("9876"))
        assertFalse(latestContent.contains("u:p"))
        assertFalse(latestContent.contains("tok123"))
        assertTrue(releaseSink.currentLogBytes() > 0L)

        releaseSink.clearLogs()
        assertEquals(0L, releaseSink.currentLogBytes())
        assertFalse(activeLog.exists())
        assertFalse(backupLog.exists())
    }

    @Test
    fun `AppearanceSettingsViewModel exports and clears diagnostic logs safely without leaking secrets`() = runTest {
        val root = tempFolder.newFolder("vm_diag")
        val sink = FileDiagnosticLogSink(
            diagnosticsRoot = File(root, "diagnostics"),
            isDebugBuild = false,
            platformLogger = { _, _, _, _ -> },
        )
        BanReadLog.install(sink)
        BanReadLog.i("Smoke", "Connected with Bearer sk-vm-test-secret-778899")

        val vm = AppearanceSettingsViewModel(
            appPreferences = InMemoryAppPreferencesStore(),
            filesRoot = root,
            ioDispatcher = mainRule.dispatcher,
            diagnosticLogSink = sink,
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.diagnosticLogBytes > 0L)

        vm.exportDiagnosticLogs(
            appVersion = "0.1.0",
            buildType = "release",
            apiLevel = 35,
            deviceModel = "Emulator",
        )
        advanceUntilIdle()
        val exportPath = vm.uiState.value.pendingDiagnosticExportPath
        assertNotNull(exportPath)
        val exported = File(exportPath!!)
        assertTrue(exported.isFile)
        val text = exported.readText(Charsets.UTF_8)
        assertTrue(text.contains("Connected with Bearer [REDACTED]"))
        assertFalse(text.contains("sk-vm-test-secret-778899"))

        vm.consumePendingDiagnosticExport()
        assertEquals(null, vm.uiState.value.pendingDiagnosticExportPath)

        vm.clearDiagnosticLogs()
        advanceUntilIdle()
        assertEquals(0L, vm.uiState.value.diagnosticLogBytes)
    }

    @Test
    fun `proguard-rules drops over-broad rules while preserving required R8 keeps`() {
        val rules = resolveAppFile("proguard-rules.pro").readText(Charsets.UTF_8)
        listOf(
            "com.google.crypto.tink.**",
            "TinkKeystoreVaultAdapter",
            "@kotlinx.serialization.Serializable",
            "@androidx.room.Entity",
            "@androidx.room.Dao",
            "SyncPendingWorker { *; }",
            "FoliateWebAdapter\$NativeJsBridge { *; }",
            "VizWebViewPool\$LegacyVizJsBridge { *; }",
            "androidx.lifecycle.ViewModel",
            "androidx.lifecycle.AndroidViewModel",
            "public <init>(android.content.Context, androidx.work.WorkerParameters)",
        ).forEach { pruned ->
            assertFalse("Over-broad ProGuard rule must stay removed: $pruned", rules.contains(pruned))
        }
        listOf(
            "@android.webkit.JavascriptInterface <methods>;",
            "FoliateWebAdapter\$NativeJsBridge",
            "VizWebViewPool\$LegacyVizJsBridge",
            "AuditedArtifactSerializer",
            "ExtItemSerializer",
            "* extends androidx.work.ListenableWorker",
            "<init>(android.content.Context, androidx.work.WorkerParameters);",
        ).forEach { required ->
            assertTrue("Required ProGuard keep missing: $required", rules.contains(required))
        }
    }

    private fun resolveAppFile(relativeToApp: String): File {
        val direct = File(relativeToApp)
        if (direct.exists()) return direct
        return File("app", relativeToApp)
    }
}
