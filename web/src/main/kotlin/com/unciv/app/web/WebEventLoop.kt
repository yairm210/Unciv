package com.unciv.app.web

import com.unciv.utils.EventLoopDispatcher
import kotlinx.coroutines.Job
import org.teavm.jso.browser.Window
import kotlin.coroutines.CoroutineContext

/** Jobs belong to one browser session. A delayed continuation may arrive after disposal. */
internal class WebEventLoop(
    private val enqueue: (Runnable) -> Unit = { task -> Window.setTimeout({ task.run() }, 0) }
) : EventLoopDispatcher() {
    private val jobs = mutableSetOf<Job>()
    private var closed = false

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val job = context[Job]
        if (job != null) {
            if (closed) job.cancel()
            else if (jobs.add(job)) job.invokeOnCompletion { jobs.remove(job) }
        }
        // Cancelled continuations must still run to release resources and complete their jobs.
        enqueue(block)
    }

    override fun close() {
        closed = true
        jobs.toList().forEach { it.cancel() }
    }
}
