package app.banread.model.observability

import kotlinx.coroutines.CancellationException

inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

fun <T> Result<T>.logFailure(
    tag: String,
    action: String,
    level: LogLevel = LogLevel.WARN,
    extraSecrets: Collection<String> = emptyList(),
): Result<T> {
    exceptionOrNull()?.let { err ->
        when (level) {
            LogLevel.DEBUG -> BanReadLog.d(tag, "$action failed", err, extraSecrets)
            LogLevel.INFO -> BanReadLog.i(tag, "$action failed", err, extraSecrets)
            LogLevel.WARN -> BanReadLog.w(tag, "$action failed", err, extraSecrets)
            LogLevel.ERROR -> BanReadLog.e(tag, "$action failed", err, extraSecrets)
        }
    }
    return this
}
