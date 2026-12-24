package io.github.comicfly.agyd.data.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coalesces rapid streaming token deltas within a configurable 30–50 ms window
 * before dispatching UI state updates, preventing frame drops when rendering
 * streaming text behind live glass blur surfaces.
 */
class StreamChunkBatcher(
    private val scope: CoroutineScope,
    private val windowMs: Long = 40L,
    private val onFlush: (String) -> Unit
) {
    init {
        require(windowMs in 30L..50L) { "Batching window must be within 30..50 ms" }
    }

    private val mutex = Mutex()
    private val buffer = StringBuilder()
    private var flushJob: Job? = null

    suspend fun append(chunk: String) {
        if (chunk.isEmpty()) return
        mutex.withLock {
            buffer.append(chunk)
            if (flushJob == null || flushJob?.isActive != true) {
                flushJob = scope.launch {
                    delay(windowMs)
                    flushNow()
                }
            }
        }
    }

    suspend fun flushNow() {
        val text = mutex.withLock {
            flushJob?.cancel()
            flushJob = null
            if (buffer.isEmpty()) {
                null
            } else {
                val out = buffer.toString()
                buffer.clear()
                out
            }
        }
        if (text != null) {
            onFlush(text)
        }
    }

    suspend fun clear() {
        mutex.withLock {
            flushJob?.cancel()
            flushJob = null
            buffer.clear()
        }
    }
}
