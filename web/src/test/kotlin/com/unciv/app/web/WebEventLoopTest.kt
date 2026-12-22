package com.unciv.app.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebEventLoopTest {
    private val timers = ArrayDeque<Runnable>()
    private val loop = WebEventLoop { timers.addLast(it) }

    private fun drainTimers() {
        while (timers.isNotEmpty()) timers.removeFirst().run()
    }

    @Test
    fun `closing rejects queued and late work but allows a fresh session`() {
        val calls = mutableListOf<String>()
        val scope = CoroutineScope(loop)
        val queued = scope.launch { calls.add("stale") }
        loop.close()
        val late = scope.launch { calls.add("late") }
        val fresh = WebEventLoop { timers.addLast(it) }
        CoroutineScope(fresh).launch { calls.add("fresh") }
        drainTimers()
        assertTrue(queued.isCancelled && queued.isCompleted)
        assertTrue(late.isCancelled && late.isCompleted)
        assertEquals(listOf("fresh"), calls)
    }

    @Test
    fun `suspended work finishes cleanup exactly once on disposal`() {
        val calls = mutableListOf<String>()
        val job = CoroutineScope(loop).launch {
            try {
                calls.add("started")
                awaitCancellation()
            } finally {
                calls.add("cleanup")
            }
        }
        drainTimers()
        loop.close()
        loop.close()
        drainTimers()
        assertTrue(job.isCompleted && job.isCancelled)
        assertEquals(listOf("started", "cleanup"), calls)
    }
}
