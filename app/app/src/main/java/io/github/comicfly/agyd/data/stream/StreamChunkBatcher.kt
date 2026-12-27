package io.github.comicfly.agyd.data.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coalesces rapid streaming token deltas per session within a configurable 30–50 ms window
 * before dispatching UI state updates, preventing both frame drops behind live glass blur
 * surfaces and cross-session text leakage when switching sessions mid-stream.
 */
class StreamChunkBatcher(
    private val scope: CoroutineScope,
    private val windowMs: Long = 40L,
    private val onFlush: (sessionId: String?, chunk: String) -> Unit
) {
    init {
        require(windowMs in 30L..50L) { "Batching window must be within 30..50 ms" }
    }

    private val mutex = Mutex()
    // Key "" represents an unbound draft session awaiting its first sessionId; all real sessions
    // are strictly isolated under their own sessionId key.
    private val buffersBySession = LinkedHashMap<String, StringBuilder>()
    private var flushJob: Job? = null

    suspend fun append(sessionId: String?, chunk: String) {
        if (chunk.isEmpty()) return
        val key = sessionId?.trim().orEmpty()
        mutex.withLock {
            buffersBySession.getOrPut(key) { StringBuilder() }.append(chunk)
            if (flushJob == null || flushJob?.isActive != true) {
                flushJob = scope.launch {
                    delay(windowMs)
                    flushNow()
                }
            }
        }
    }

    suspend fun flushNow() {
        val drained: List<Pair<String?, String>> = mutex.withLock {
            flushJob?.cancel()
            flushJob = null
            if (buffersBySession.isEmpty()) {
                emptyList()
            } else {
                val out = buffersBySession.entries.mapNotNull { (key, sb) ->
                    if (sb.isEmpty()) null else (key.ifEmpty { null } to sb.toString())
                }
                buffersBySession.clear()
                out
            }
        }
        for ((sid, text) in drained) {
            onFlush(sid, text)
        }
    }

    suspend fun clear(sessionId: String? = null) {
        mutex.withLock {
            if (sessionId == null) {
                flushJob?.cancel()
                flushJob = null
                buffersBySession.clear()
            } else {
                buffersBySession.remove(sessionId.trim())
                if (buffersBySession.isEmpty()) {
                    flushJob?.cancel()
                    flushJob = null
                }
            }
        }
    }
}
