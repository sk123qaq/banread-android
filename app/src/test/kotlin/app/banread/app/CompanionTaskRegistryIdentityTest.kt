package app.banread.app

import app.banread.app.ui.companion.CompanionTaskKey
import app.banread.app.ui.companion.CompanionTaskRegistry
import app.banread.app.ui.companion.CompanionToolSlot
import app.banread.model.AppFailure
import app.banread.model.ToolId
import app.banread.model.ToolScope
import app.banread.model.WorkId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionTaskRegistryIdentityTest {

    private val key = CompanionTaskKey.of(
        WorkId("B0001"),
        ToolScope.FullBook,
        ToolId("relation_graph"),
    )
    private val interrupted = AppFailure.NetworkOrSyncConflict("伴读生成中断，请重试")

    @Test
    fun `stale job cannot clear a task that was restarted after pause`() = runTest {
        val registry = CompanionTaskRegistry()
        val staleJob = startPausedJob()
        assertEquals(CompanionTaskRegistry.Start.Launch, registry.begin(key, forceRefresh = false))
        registry.attachJob(key, staleJob)
        registry.appendThinking(key, "旧任务")

        assertTrue(registry.pause(key))
        val activeJob = startPausedJob()
        assertEquals(CompanionTaskRegistry.Start.Launch, registry.begin(key, forceRefresh = true))
        registry.attachJob(key, activeJob)
        registry.appendThinking(key, "新任务")

        assertFalse(registry.finishOrMarkFailed(key, interrupted, job = staleJob))

        assertTrue(registry.isRunning(key))
        val slot = registry.slot(key)
        assertTrue(slot is CompanionToolSlot.Running)
        assertEquals("新任务", (slot as CompanionToolSlot.Running).thinking)

        assertTrue(registry.finishOrMarkFailed(key, interrupted, job = activeJob))
        assertFalse(registry.isRunning(key))
        assertEquals(CompanionToolSlot.Failed(interrupted), registry.slot(key))

        activeJob.cancel()
        staleJob.cancel()
    }

    @Test
    fun `caller without a job identity still finishes the running slot`() = runTest {
        val registry = CompanionTaskRegistry()
        val job = startPausedJob()
        registry.begin(key, forceRefresh = false)
        registry.attachJob(key, job)

        assertTrue(registry.finishOrMarkFailed(key, interrupted))

        assertFalse(registry.isRunning(key))
        assertEquals(CompanionToolSlot.Failed(interrupted), registry.slot(key))
        job.cancel()
    }

    private fun kotlinx.coroutines.CoroutineScope.startPausedJob(): Job =
        launch(start = CoroutineStart.LAZY) { awaitCancellation() }.also { it.start() }
}
