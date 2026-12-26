package pl.winyl.core.session

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.suspendCancellableCoroutine

/** Zegar i dyspozytor w jednym: korutyny ruszają się tylko w [advance], w ustalonej kolejności. */
internal class FakeTime : CoroutineDispatcher() {
    var nowMs = 1_000_000L
        private set

    private class Timer(val atMs: Long, val continuation: CancellableContinuation<Unit>)

    private val tasks = ArrayDeque<Runnable>()
    private val timers = mutableListOf<Timer>()
    val pendingTimers: Int get() = timers.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        tasks += block
    }

    suspend fun sleep(ms: Long) = suspendCancellableCoroutine { continuation ->
        val timer = Timer(nowMs + ms, continuation)
        timers += timer
        continuation.invokeOnCancellation { timers -= timer }
    }

    fun advance(ms: Long) {
        val end = nowMs + ms
        runTasks()
        while (true) {
            val timer = timers.filter { it.atMs <= end }.minByOrNull { it.atMs } ?: break
            timers -= timer
            nowMs = timer.atMs
            timer.continuation.resume(Unit)
            runTasks()
        }
        nowMs = end
    }

    private fun runTasks() {
        while (true) (tasks.removeFirstOrNull() ?: return).run()
    }
}
