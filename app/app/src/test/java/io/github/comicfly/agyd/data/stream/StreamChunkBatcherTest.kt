package io.github.comicfly.agyd.data.stream

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StreamChunkBatcherTest {

    @Test
    fun rapidChunksWithinWindowAreCoalescedIntoSingleEmission() = runTest {
        val emitted = mutableListOf<String>()
        val batcher = StreamChunkBatcher(
            scope = this,
            windowMs = 40L,
            onFlush = { emitted.add(it) }
        )

        batcher.append("Hel")
        advanceTimeBy(10L)
        batcher.append("lo ")
        advanceTimeBy(15L)
        batcher.append("agyd!")
        runCurrent()

        // Still inside the 40ms window -> nothing flushed yet
        assertEquals(0, emitted.size)

        advanceTimeBy(20L)
        runCurrent()
        assertEquals(listOf("Hello agyd!"), emitted)

        // Subsequent burst flushes independently
        batcher.append("Next")
        batcher.flushNow()
        assertEquals(listOf("Hello agyd!", "Next"), emitted)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBatchWindowOutside30To50MsBounds() = runTest {
        StreamChunkBatcher(scope = this, windowMs = 10L, onFlush = {})
    }
}
