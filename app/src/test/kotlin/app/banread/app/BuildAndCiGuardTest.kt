package app.banread.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildAndCiGuardTest {

    @Test
    fun `note and share view filters declare a wildcard host`() {
        val manifest = text("app/src/main/AndroidManifest.xml")
        val filters = Regex("<intent-filter>.*?</intent-filter>", RegexOption.DOT_MATCHES_ALL)
            .findAll(manifest)
            .map { it.value }
            .filter { it.contains("android.intent.action.VIEW") }
        val noteFilter = filters.single { it.contains(".bcnote") }
        val shareFilter = filters.single { it.contains(".bcshare") }
        assertTrue("bcnote filter has no wildcard host: $noteFilter", noteFilter.contains("android:host=\"*\""))
        assertTrue("bcshare filter has no wildcard host: $shareFilter", shareFilter.contains("android:host=\"*\""))
    }

    @Test
    fun `app module drops serialization plugin and isolates debug and release builds`() {
        val build = text("app/build.gradle.kts")
        assertFalse("app must not apply the kotlin serialization plugin", build.contains("kotlin.serialization"))
        assertTrue(build.contains("applicationIdSuffix = \".debug\""))
        assertTrue(build.contains("versionNameSuffix = \"-debug\""))
        assertFalse(
            "release must not fall back to the debug signing config",
            build.contains("signingConfigs.getByName(\"debug\")"),
        )
    }

    @Test
    fun `gradle properties enable caching parallel and configuration cache`() {
        val properties = text("gradle.properties")
        assertTrue(properties.contains("org.gradle.caching=true"))
        assertTrue(properties.contains("org.gradle.parallel=true"))
        assertTrue(properties.contains("org.gradle.configuration-cache=true"))
    }

    @Test
    fun `android modules do not redeclare kotlinx serialization json`() {
        val offenders = listOf("module-reader", "module-sync", "module-viz")
            .filter { text("$it/build.gradle.kts").contains("kotlinx.serialization.json") }
        assertTrue("modules redeclare kotlinx-serialization-json: $offenders", offenders.isEmpty())
    }

    @Test
    fun `ci workflow runs the full gate on pinned node and a dedicated tla job`() {
        val ci = text(".github/workflows/ci.yml")
        listOf(
            ":core-model:test",
            "testDebugUnitTest",
            ":app:lintDebug",
            ":app:assembleDebug",
            ":app:assembleRelease",
            "-Pbanread.allowUnsignedRelease=true",
            "actions/setup-node",
            "node-version: '20'",
            "tla-formal:",
            "formal/reader-session/run-tlc.sh",
        ).forEach { needle ->
            assertTrue("ci.yml is missing '$needle'", ci.contains(needle))
        }
    }

    @Test
    fun `tla runner verifies the pinned sha256`() {
        val runner = text("formal/reader-session/run-tlc.sh")
        assertTrue(
            "run-tlc.sh does not pin the v1.8.0 sha256",
            runner.contains("71c10e61d3ffe3b55549a9915142f5e2da106449d83119ee5418524ac719aae7"),
        )
    }

    private fun text(path: String): String = File(repositoryRoot(), path).readText()

    private fun repositoryRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Repository root not found from ${File("").absolutePath}")
    }
}
