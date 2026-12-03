package app.banread.app

import app.banread.app.data.InMemoryAppPreferencesStore
import app.banread.app.ui.pdf.PdfReaderViewModel
import app.banread.app.ui.reader.ReflowReaderViewModel
import app.banread.model.WorkId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderSurfaceRehydrateTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val workId = WorkId("w_surface")

    private fun reflowSubject(): Pair<ReflowReaderViewModel, FakeReaderEngine> {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_surface", "重建测试"))
        }
        val engine = FakeReaderEngine()
        val vm = ReflowReaderViewModel(
            workId,
            vault,
            engine,
            FakeReflowSurfaceController(),
            null,
            InMemoryAppPreferencesStore(),
        )
        return vm to engine
    }

    @Test
    fun `first reflow surface attach does not open the session a second time`() = runTest {
        val (vm, engine) = reflowSubject()
        assertEquals(1, engine.openCalls)

        vm.onSurfaceAttached()

        assertEquals(1, engine.openCalls)
    }

    @Test
    fun `reflow surface recreated by a rotation rehydrates the session`() = runTest {
        val (vm, engine) = reflowSubject()

        vm.onSurfaceDetached()
        vm.onSurfaceAttached()

        assertEquals(2, engine.openCalls)
    }

    @Test
    fun `reflow webview replaced on the same screen rehydrates once`() = runTest {
        val (vm, engine) = reflowSubject()

        vm.onWebViewAttached(11)
        assertEquals(1, engine.openCalls)

        vm.onWebViewAttached(22)
        assertEquals(2, engine.openCalls)

        vm.onWebViewAttached(22)
        assertEquals(2, engine.openCalls)
    }

    @Test
    fun `reflow detach plus webview swap on one rotation opens only once`() = runTest {
        val (vm, engine) = reflowSubject()

        vm.onSurfaceDetached()
        vm.onWebViewAttached(22)
        vm.onSurfaceAttached()

        assertEquals(2, engine.openCalls)
    }

    @Test
    fun `pdf surface rehydrate renders once per recreated surface, not on first attach`() = runTest {
        val vault = FakeLibraryVault().apply {
            worksFlow.value = listOf(sampleWorkSummary("w_surface", "重建测试"))
        }
        val engine = FakeReaderEngine()
        val surface = FakePdfSurfaceController()
        val vm = PdfReaderViewModel(
            workId,
            vault,
            engine,
            surface,
            FakeCompanionEngine(loadTestProfileRegistry()),
            InMemoryAppPreferencesStore(),
        )
        assertEquals(1, engine.openCalls)
        val renderedAfterOpen = surface.renderCalls

        vm.onSurfaceAttached()
        assertEquals(renderedAfterOpen, surface.renderCalls)

        vm.onSurfaceDetached()
        vm.onSurfaceAttached()
        assertEquals(renderedAfterOpen + 1, surface.renderCalls)
    }
}
