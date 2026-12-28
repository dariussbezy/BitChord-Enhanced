package com.bitchord.app.player

import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line to the engine: what was asked for a song that is no longer wanted never reaches it. */
class Gate {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "engine") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    @Volatile private var generation = 0L
    @Volatile var revision = 0L

    /** Everything asked before this is void, and [stop] is done next. */
    fun advance(to: Long, stop: () -> Unit) {
        generation = to
        scope.launch { runCatching(stop) }
    }

    fun invalidate(to: Long) { generation = to }
    fun current(generation: Long, revision: Long? = null) = this.generation == generation && (revision == null || this.revision == revision)

    suspend fun <T> perform(generation: Long, revision: Long? = null, work: () -> T): T? =
        withContext(thread) { if (current(generation, revision)) work() else null }

    fun submit(generation: Long, revision: Long? = null, work: () -> Unit) {
        scope.launch { if (current(generation, revision)) runCatching(work) }
    }
}
