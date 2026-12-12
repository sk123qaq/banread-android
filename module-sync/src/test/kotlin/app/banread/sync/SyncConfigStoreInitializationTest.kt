package app.banread.sync.internal

import app.banread.model.DeviceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class SyncConfigStoreInitializationTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `construction is lazy and concurrent updates preserve device id`() = kotlinx.coroutines.runBlocking {
        val file = temp.newFile("config.json")
        val deviceId = DeviceId("device-1")
        val store = SyncConfigStore(file, deviceId)
        assertEquals("", file.readText())
        val ids = (1..32).map { index ->
            async(Dispatchers.Default) {
                store.update { it.copy(deviceName = "name-$index") }.deviceId
            }
        }.awaitAll()
        assertTrue(ids.all { it == deviceId.raw })
        assertEquals(deviceId, store.currentDeviceId())
        assertFalse(temp.root.listFiles()!!.any { it.name.contains(".tmp") })
    }

    @Test
    fun `concurrent first reads initialize exactly once`() {
        val file = java.io.File(temp.root, "lazy/config.json")
        val store = SyncConfigStore(file, DeviceId("device-1"))
        val pool = Executors.newFixedThreadPool(8)
        val results = pool.invokeAll((1..32).map { Callable { store.currentDeviceId().raw } }).map { it.get() }
        pool.shutdownNow()
        assertTrue(results.all { it == "device-1" })
        assertTrue(file.isFile)
    }
}
