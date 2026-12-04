package app.banread.app.ui.companion

import app.banread.model.AppFailure
import app.banread.model.AuditedArtifact
import app.banread.model.ReadingAnchor
import app.banread.model.ToolId
import app.banread.model.ToolScope
import app.banread.model.WorkId
import kotlinx.coroutines.Job

internal data class CompanionTaskKey(
    val workId: WorkId,
    val scopeKey: String,
    val toolId: ToolId,
) {
    companion object {
        fun of(workId: WorkId, scope: ToolScope, toolId: ToolId): CompanionTaskKey =
            CompanionTaskKey(workId, scopeIdentity(scope), toolId)

        fun scopeIdentity(scope: ToolScope): String = when (scope) {
            is ToolScope.Chapter -> "chapter:${scope.ordinal.twoDigit()}"
            is ToolScope.Selection -> buildString {
                append("selection:")
                append(scope.anchor.ordinal.twoDigit())
                append(':')
                append(anchorIdentity(scope.anchor))
                append(':')
                append(scope.selectedText.take(SELECTION_TEXT_KEY_LIMIT))
            }
        }

        private fun anchorIdentity(anchor: ReadingAnchor): String = when (anchor) {
            is ReadingAnchor.BlockOffset -> anchor.blockId.value
            is ReadingAnchor.ReflowCfi -> anchor.cfi.ifBlank { anchor.href }
            is ReadingAnchor.PdfPage -> "p${anchor.pageIndex}"
        }

        private const val SELECTION_TEXT_KEY_LIMIT = 64
    }
}

internal sealed interface CompanionToolSlot {
    data class Running(
        val thinking: String = "",
        val markdown: String = "",
        val startedAtMs: Long = System.currentTimeMillis(),
    ) : CompanionToolSlot

    data class Paused(
        val thinking: String = "",
        val markdown: String = "",
    ) : CompanionToolSlot

    data class Ready(
        val artifact: AuditedArtifact,
        val isStale: Boolean = false,
        val isPinned: Boolean = false,
        val tokenCost: Long = 0L,
    ) : CompanionToolSlot

    data class Failed(val failure: AppFailure) : CompanionToolSlot
}

internal class CompanionTaskRegistry(private val maxSlots: Int = DEFAULT_MAX_SLOTS) {

    sealed interface Start {
        data object Launch : Start
        data object AlreadyRunning : Start
        data class Reuse(val slot: CompanionToolSlot) : Start
    }

    private val slots = LinkedHashMap<CompanionTaskKey, CompanionToolSlot>()
    private val running = HashSet<CompanionTaskKey>()
    private val jobs = HashMap<CompanionTaskKey, Job>()

    @Synchronized
    fun begin(key: CompanionTaskKey, forceRefresh: Boolean): Start {
        if (!forceRefresh) {
            when (val existing = slots[key]) {
                is CompanionToolSlot.Running -> return Start.AlreadyRunning
                is CompanionToolSlot.Ready -> return Start.Reuse(existing)
                is CompanionToolSlot.Failed -> return Start.Reuse(existing)
                is CompanionToolSlot.Paused, null -> Unit
            }
        }
        if (!running.add(key)) return Start.AlreadyRunning
        slots[key] = CompanionToolSlot.Running()
        trim()
        return Start.Launch
    }

    @Synchronized
    fun attachJob(key: CompanionTaskKey, job: Job) {
        if (key in running) {
            jobs[key] = job
        }
    }

    @Synchronized
    fun pause(key: CompanionTaskKey): Boolean {
        val current = slots[key] as? CompanionToolSlot.Running ?: return false
        running.remove(key)
        val job = jobs.remove(key)
        slots[key] = CompanionToolSlot.Paused(
            thinking = current.thinking,
            markdown = current.markdown,
        )
        job?.cancel()
        return true
    }

    @Synchronized
    fun slot(key: CompanionTaskKey): CompanionToolSlot? = slots[key]

    @Synchronized
    fun isRunning(key: CompanionTaskKey): Boolean = key in running

    @Synchronized
    fun appendThinking(key: CompanionTaskKey, delta: String, job: Job? = null) {
        if (job != null && jobs[key] !== job) return
        val runningSlot = slots[key] as? CompanionToolSlot.Running ?: return
        slots[key] = runningSlot.copy(thinking = runningSlot.thinking + delta)
    }

    @Synchronized
    fun appendMarkdown(key: CompanionTaskKey, delta: String, job: Job? = null) {
        if (job != null && jobs[key] !== job) return
        val runningSlot = slots[key] as? CompanionToolSlot.Running ?: return
        slots[key] = runningSlot.copy(markdown = runningSlot.markdown + delta)
    }

    @Synchronized
    fun ready(
        key: CompanionTaskKey,
        artifact: AuditedArtifact,
        isStale: Boolean = false,
        isPinned: Boolean = false,
        tokenCost: Long = 0L,
        job: Job? = null,
    ): Boolean {
        if (job != null && jobs[key] !== job) return false
        slots[key] = CompanionToolSlot.Ready(artifact, isStale, isPinned, tokenCost)
        return true
    }

    @Synchronized
    fun updateReadyArtifact(key: CompanionTaskKey, artifact: AuditedArtifact): Boolean {
        val current = slots[key] as? CompanionToolSlot.Ready ?: return false
        slots[key] = current.copy(artifact = artifact)
        return true
    }

    @Synchronized
    fun updateReadyPinned(key: CompanionTaskKey, isPinned: Boolean): Boolean {
        val current = slots[key] as? CompanionToolSlot.Ready ?: return false
        slots[key] = current.copy(isPinned = isPinned)
        return true
    }

    @Synchronized
    fun failed(key: CompanionTaskKey, failure: AppFailure, job: Job? = null): Boolean {
        if (job != null && jobs[key] !== job) return false
        slots[key] = CompanionToolSlot.Failed(failure)
        return true
    }

    @Synchronized
    fun finishOrMarkFailed(
        key: CompanionTaskKey,
        fallbackFailure: AppFailure,
        job: Job? = null,
    ): Boolean {
        if (job != null && jobs[key] !== job) return false
        running.remove(key)
        jobs.remove(key)
        if (slots[key] is CompanionToolSlot.Running) {
            slots[key] = CompanionToolSlot.Failed(fallbackFailure)
            return true
        }
        return false
    }

    @Synchronized
    fun pendingCount(): Int = running.size

    private fun trim() {
        if (slots.size <= maxSlots) return
        val iterator = slots.keys.iterator()
        while (slots.size > maxSlots && iterator.hasNext()) {
            val candidate = iterator.next()
            if (candidate !in running) iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_SLOTS = 48
    }
}
