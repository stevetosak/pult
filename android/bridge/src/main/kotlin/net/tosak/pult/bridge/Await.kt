package net.tosak.pult.bridge

import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** The threads that wait in WaitResult; each Call holds one while it runs. */
private val waiters: Executor = Executors.newCachedThreadPool { r ->
    Thread(r, "pult-wait").apply { isDaemon = true }
}

/**
 * Waits for a handle of the Bridge without holding a coroutine thread, and
 * cancels the handle when the coroutine is cancelled (ADR 0005). A cancelled
 * handle still ends its wait, so its thread is freed.
 */
internal suspend fun awaitHandle(
    wait: () -> String,
    cancel: () -> Unit,
    executor: Executor = waiters,
): String = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    executor.execute {
        val result = runCatching(wait)
        result.fold(
            onSuccess = { cont.resume(it) },
            onFailure = { cont.resumeWithException(PultError.from(it)) },
        )
    }
}
