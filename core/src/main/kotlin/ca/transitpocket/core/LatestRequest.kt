package ca.transitpocket.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Main-thread owned generation fence also protects against cancellation-uncooperative work. */
class LatestRequest(private val scope: CoroutineScope) {
    private var generation = 0L
    private var job: Job? = null

    fun <T> launch(work: suspend () -> T, publish: (T) -> Unit) {
        val ticket = ++generation
        job?.cancel()
        job =
            scope.launch {
                val result = work()
                if (ticket == generation) publish(result)
            }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
    }
}
