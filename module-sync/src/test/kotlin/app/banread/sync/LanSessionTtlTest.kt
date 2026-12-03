package app.banread.sync

import app.banread.model.DeviceId
import app.banread.model.ReadProfileId
import app.banread.model.WorkId
import app.banread.sync.internal.EphemeralLanHttpServer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSessionTtlTest {

    private val session = LanShareSession(
        shareId = "share-test",
        baseUrl = "http://127.0.0.1:9721/share/v1?code=123456",
        pairingCode = "123-456",
        manifest = ShareManifest(
            shareId = "share-test",
            bookSourceSha256 = "0".repeat(64),
            workId = WorkId("B0001"),
            title = "测试书",
            readProfileId = ReadProfileId("literature"),
            senderDeviceId = DeviceId("ttl-test-device"),
            createdAtEpochMs = 0L,
        ),
    )

    @Test
    fun `session expires once the ttl has elapsed`() {
        val server = liveServer()
        try {
            assertTrue(shouldExpireLanSession(session, server, expiresAtMs = 1_000L, nowMs = 1_000L))
            assertFalse(shouldExpireLanSession(session, server, expiresAtMs = 1_000L, nowMs = 999L))
        } finally {
            server.close()
        }
    }

    @Test
    fun `session expires as soon as the backing server stops`() {
        val server = liveServer()
        server.close()

        assertFalse(server.isActive)
        assertTrue(shouldExpireLanSession(session, server, expiresAtMs = Long.MAX_VALUE, nowMs = 0L))
    }

    @Test
    fun `live session before ttl is kept and absent session never expires`() {
        val server = liveServer()
        try {
            assertTrue(server.isActive)
            assertFalse(shouldExpireLanSession(session, server, expiresAtMs = Long.MAX_VALUE, nowMs = 0L))
            assertFalse(shouldExpireLanSession(null, server, expiresAtMs = 0L, nowMs = 0L))
        } finally {
            server.close()
        }
    }

    private fun liveServer(): EphemeralLanHttpServer = EphemeralLanHttpServer(
        manifestJsonBytes = ByteArray(0),
        companionJsonBytes = ByteArray(0),
        bookFile = null,
        pairingCode = "123456",
        bindHost = "127.0.0.1",
        preferredPort = 0,
    )
}
