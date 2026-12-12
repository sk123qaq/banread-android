package app.banread.app

import android.content.Context
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.app.data.SharedPrefsAppPreferencesStore
import app.banread.app.di.BanReadAppContainer
import app.banread.app.ui.settings.SettingsViewModel
import app.banread.sync.SyncCoordinatorFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class W33AppLifecycleTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `async flush is nonblocking and serializes overlapping calls`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val lifecycle = runCatching { ProcessLifecycleOwner.get().lifecycle as? LifecycleRegistry }.getOrNull()
        val observersBefore = lifecycle?.observerCount
        val container = BanReadAppContainer(ApplicationProvider.getApplicationContext(), StandardTestDispatcher(testScheduler)) {
            calls.incrementAndGet()
            started.complete(Unit)
            release.await()
        }
        if (observersBefore != null) {
            assertEquals(observersBefore + 1, lifecycle!!.observerCount)
        }
        try {
            container.flushPendingProgressAsyncIfInitialized()
            started.await()
            container.flushPendingProgressAsync()
            runCurrent()
            assertEquals(1, calls.get())
            release.complete(Unit)
            runCurrent()
            assertEquals(2, calls.get())
        } finally {
            container.close()
        }
        if (observersBefore != null) {
            assertEquals(observersBefore, lifecycle!!.observerCount)
        }
        container.close()
        if (observersBefore != null) {
            assertEquals(observersBefore, lifecycle!!.observerCount)
        }
    }

    @Test
    fun `sync factory shares base pool and settings init defers disk update`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = temp.newFolder("lifecycle")
        val prefs = SharedPrefsAppPreferencesStore(context)
        prefs.setDeviceName("Worker Device")
        val base = OkHttpClient()
        val sync = SyncCoordinatorFactory.create(
            context = context,
            filesRoot = File(root, "sync-root"),
            libraryVault = FakeLibraryVault(),
            readerEngine = FakeReaderEngine(),
            companionEngineProvider = { null },
            secretVault = InMemorySecretVaultAdapter(),
            baseHttpClient = base,
        )
        val field = sync.javaClass.getDeclaredField("httpClient").apply { isAccessible = true }
        val client = field.get(sync) as OkHttpClient
        assertSame(base.connectionPool, client.connectionPool)
        assertSame(base.dispatcher, client.dispatcher)
        val configFile = File(root, "sync-root/sync/sync_config.json")
        assertFalse(configFile.exists())
        val vm = SettingsViewModel(
            aiRuntime = app.banread.ai.AiRuntimeFactory.createInMemory(configDir = temp.newFolder("ai")),
            fontManager = null,
            appPreferences = prefs,
            syncCoordinator = sync,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        assertFalse(configFile.exists())
        runCurrent()
        assertTrue(configFile.isFile)
    }
}
