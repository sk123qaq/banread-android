package app.banread.sync

import app.banread.ai.InMemorySecretVaultAdapter
import app.banread.model.CompanionEngine
import app.banread.model.DesktopBridgePort
import app.banread.model.DeviceId
import app.banread.model.LibraryVault
import app.banread.model.ReaderEngine
import app.banread.model.SecretVaultPort
import app.banread.model.StateSyncPort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File

object SyncCoordinatorTestFactory {

    fun createForTest(
        filesRoot: File,
        libraryVault: LibraryVault,
        readerEngine: ReaderEngine,
        companionEngine: CompanionEngine? = null,
        secretVault: SecretVaultPort = InMemorySecretVaultAdapter(),
        deviceId: DeviceId = DeviceId("test-device"),
        desktopBridge: DesktopBridgePort = InMemoryDesktopGatewayAdapter(),
        stateSyncPort: StateSyncPort? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): DefaultSyncCoordinator = SyncCoordinatorFactory.create(
        filesRoot = filesRoot,
        libraryVault = libraryVault,
        readerEngine = readerEngine,
        companionEngineProvider = { companionEngine },
        secretVault = secretVault,
        deviceId = deviceId,
        desktopBridge = desktopBridge,
        stateSyncPort = stateSyncPort,
        ioDispatcher = ioDispatcher,
    )
}
