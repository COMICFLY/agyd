package io.github.comicfly.agyd.data.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader
import java.time.LocalDate
import java.time.ZoneOffset

class TokenHeatmapAggregatorTest {

    @Test
    fun parseTranscriptJsonlDailyBuckets_aggregatesMultiDayAndPreservesNulls() {
        val jsonl = listOf(
            """{"step_index":0,"source":"USER_EXPLICIT","type":"USER_INPUT","created_at":"2026-12-25T10:00:00Z","content":"hi"}""",
            """{"step_index":1,"source":"MODEL","type":"PLANNER_RESPONSE","created_at":"2026-12-25T10:00:05Z","model":"gemini-4-neon-high","input_tokens":10000,"cache_read_tokens":50000,"output_tokens":500}""",
            """{"step_index":2,"source":"MODEL","type":"PLANNER_RESPONSE","created_at":"2026-12-25T10:01:00Z","model":"gemini-4-neon-high","input_tokens":2000,"cache_read_tokens":60000,"output_tokens":300}""",
            """not valid json line""",
            """{"step_index":3,"source":"USER_EXPLICIT","type":"USER_INPUT","created_at":"2026-12-26T08:30:00Z","content":"next"}""",
            """{"step_index":4,"source":"MODEL","type":"PLANNER_RESPONSE","created_at":"2026-12-26T08:30:10Z","model":"claude-opus-5-high","input_tokens":4000,"cache_read_tokens":20000,"output_tokens":600,"thinking_tokens":200}"""
        ).joinToString("\n")

        val buckets = TokenHeatmapAggregator.parseTranscriptJsonlDailyBuckets(
            reader = BufferedReader(StringReader(jsonl)),
            sessionId = "sess-1",
            zoneId = ZoneOffset.UTC
        )

        assertEquals(2, buckets.size)

        val day25 = buckets["2026-12-25"]!!
        assertEquals(12_000L, day25.uncachedInputTokens)
        assertEquals(110_000L, day25.cacheReadTokens)
        assertNull(day25.cacheWriteTokens)
        assertEquals(800L, day25.outputTokens)
        assertNull(day25.thinkingTokens)
        assertEquals(122_800L, day25.totalTokens)
        assertEquals(1, day25.turnCount)
        assertEquals(2, day25.stepCount)
        assertEquals(1, day25.sessionCount)
        assertEquals(122_800L, day25.byModel["gemini-4-neon-high"]?.totalTokens)

        val day26 = buckets["2026-12-26"]!!
        assertEquals(4_000L, day26.uncachedInputTokens)
        assertEquals(20_000L, day26.cacheReadTokens)
        assertEquals(600L, day26.outputTokens)
        assertEquals(200L, day26.thinkingTokens)
        assertEquals(24_800L, day26.totalTokens)
        assertEquals(1, day26.turnCount)
        assertEquals(1, day26.stepCount)
    }

    @Test
    fun mergeAndBuildSummary_computesStreaksPeakAndQuantileLevelsWithOutlier() {
        val today = LocalDate.of(2026, 12, 27)
        val mkDay = { date: LocalDate, total: Long, sid: String, model: String ->
            val iso = date.toString()
            iso to DailyTokenBucket(
                dateIso = iso,
                epochDay = date.toEpochDay(),
                uncachedInputTokens = total / 5,
                cacheReadTokens = (total * 3) / 5,
                outputTokens = total / 5,
                turnCount = 2,
                stepCount = 4,
                sessionIds = setOf(sid),
                byModel = mapOf(
                    model to DailyModelBreakdown(
                        model = model,
                        uncachedInputTokens = total / 5,
                        cacheReadTokens = (total * 3) / 5,
                        outputTokens = total / 5
                    )
                )
            )
        }

        val mapA = mapOf(
            mkDay(LocalDate.of(2026, 12, 20), 10_000L, "s1", "gemini-4-neon-high"),
            mkDay(LocalDate.of(2026, 12, 21), 25_000L, "s1", "gemini-4-neon-high"),
            mkDay(LocalDate.of(2026, 12, 22), 40_000L, "s2", "gemini-4-neon-high"),
            mkDay(LocalDate.of(2026, 12, 25), 60_000L, "s3", "claude-opus-5-high"),
            mkDay(LocalDate.of(2026, 12, 26), 5_000_000L, "s4", "gemini-4-neon-high")
        )
        val mapB = mapOf(
            mkDay(LocalDate.of(2026, 12, 26), 500_000L, "r1", "claude-opus-5-high")
        )

        val merged = TokenHeatmapAggregator.mergeDailyBucketMaps(listOf(mapA, mapB))
        val summary = TokenHeatmapAggregator.buildSummary(
            mergedDays = merged,
            rangeDays = 90,
            scannedSessions = 5,
            today = today
        )

        assertEquals(5, summary.activeDays)
        assertEquals("2026-12-26", summary.peakDay?.dateIso)
        assertEquals(5_500_000L, summary.peakDay?.totalTokens)
        assertEquals(2, summary.peakDay?.sessionCount)
        // Today (Dec 27) has no usage yet, so current streak anchors on yesterday (Dec 26 -> Dec 25 = 2 days).
        assertEquals(2, summary.currentStreakDays)
        // Dec 20..22 is 3 consecutive days.
        assertEquals(3, summary.longestStreakDays)
        assertNull(summary.totalCacheWriteTokens)
        assertNull(summary.totalThinkingTokens)

        // Outlier day (5.5M) must NOT crush normal days into one identical level.
        assertEquals(1, summary.levelsByIso["2026-12-20"])
        assertTrue((summary.levelsByIso["2026-12-22"] ?: 0) >= 2)
        assertTrue((summary.levelsByIso["2026-12-25"] ?: 0) >= 3)
        assertEquals(4, summary.levelsByIso["2026-12-26"])
    }

    @Test
    fun parseTimestampStringMs_ignoresPre2000Placeholders() {
        assertNull(TokenHeatmapAggregator.parseTimestampStringMs("1970-01-01T00:00:00Z"))
        assertNull(TokenHeatmapAggregator.parseTimestampStringMs("1999-12-31T23:59:59Z"))
        assertTrue((TokenHeatmapAggregator.parseTimestampStringMs("2026-12-27T12:00:00Z") ?: 0L) > 0L)
    }
}
