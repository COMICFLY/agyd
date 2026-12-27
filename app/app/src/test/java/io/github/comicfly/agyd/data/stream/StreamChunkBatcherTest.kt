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
    fun rapidChunksWithinWindowAreCoalescedPerSessionWithoutBleeding() = runTest {
        val emitted = mutableListOf<Pair<String?, String>>()
        val batcher = StreamChunkBatcher(
            scope = this,
            windowMs = 40L,
            onFlush = { sid, chunk -> emitted.add(sid to chunk) }
        )

        batcher.append("sess-A", "Hel")
        advanceTimeBy(10L)
        batcher.append("sess-B", "Foo")
        batcher.append("sess-A", "lo ")
        advanceTimeBy(15L)
        batcher.append("sess-B", "Bar")
        batcher.append("sess-A", "agyd!")
        runCurrent()

        // Still inside the 40ms window -> nothing flushed yet
        assertEquals(0, emitted.size)

        advanceTimeBy(20L)
        runCurrent()
        assertEquals(
            listOf("sess-A" to "Hello agyd!", "sess-B" to "FooBar"),
            emitted
        )

        // Subsequent burst flushes independently
        batcher.append("sess-A", "Next")
        batcher.flushNow()
        assertEquals(
            listOf("sess-A" to "Hello agyd!", "sess-B" to "FooBar", "sess-A" to "Next"),
            emitted
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBatchWindowOutside30To50MsBounds() = runTest {
        StreamChunkBatcher(scope = this, windowMs = 10L, onFlush = { _, _ -> })
    }
}
