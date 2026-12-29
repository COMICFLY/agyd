package io.github.comicfly.agyd.data.usage

import io.github.comicfly.agyd.data.protocol.AgydJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ln

enum class TokenHeatmapSource(val label: String) {
    LOCAL("本机"),
    REMOTE_PC("远程 PC"),
    REMOTE("官方远程"),
    ALL("全部")
}

enum class TokenHeatmapRange(val days: Int, val label: String) {
    DAYS_90(90, "90 天"),
    DAYS_180(180, "180 天"),
    DAYS_365(365, "全年")
}

@Serializable
data class DailyModelBreakdown(
    val model: String,
    val uncachedInputTokens: Long? = null,
    val cacheReadTokens: Long? = null,
    val cacheWriteTokens: Long? = null,
    val outputTokens: Long? = null,
    val thinkingTokens: Long? = null
) {
    val totalTokens: Long
        get() = (uncachedInputTokens ?: 0L) +
            (cacheReadTokens ?: 0L) +
            (cacheWriteTokens ?: 0L) +
            (outputTokens ?: 0L) +
            (thinkingTokens ?: 0L)
}

/**
 * Aggregated official token consumption for one calendar day (local timezone).
 * Unreported subfields strictly remain `null` (rendered as `—`), never substituted with `0`.
 */
@Serializable
data class DailyTokenBucket(
    val dateIso: String,
    val epochDay: Long,
    val uncachedInputTokens: Long? = null,
    val cacheReadTokens: Long? = null,
    val cacheWriteTokens: Long? = null,
    val outputTokens: Long? = null,
    val thinkingTokens: Long? = null,
    val turnCount: Int = 0,
    val stepCount: Int = 0,
    val sessionIds: Set<String> = emptySet(),
    val byModel: Map<String, DailyModelBreakdown> = emptyMap()
) {
    val totalTokens: Long
        get() = (uncachedInputTokens ?: 0L) +
            (cacheReadTokens ?: 0L) +
            (cacheWriteTokens ?: 0L) +
            (outputTokens ?: 0L) +
            (thinkingTokens ?: 0L)

    val sessionCount: Int
        get() = sessionIds.size

    val cacheHitRatio: Double?
        get() {
            val read = cacheReadTokens ?: return null
            val denom = (uncachedInputTokens ?: 0L) + read
            return if (denom > 0L) (read.toDouble() / denom.toDouble()).coerceIn(0.0, 1.0) else null
        }
}

data class TokenHeatmapSummary(
    val rangeDays: Int,
    val startEpochDay: Long,
    val endEpochDay: Long,
    val daysByIso: Map<String, DailyTokenBucket>,
    val levelsByIso: Map<String, Int>,
    val totalTokens: Long,
    val totalUncachedInputTokens: Long?,
    val totalCacheReadTokens: Long?,
    val totalCacheWriteTokens: Long?,
    val totalOutputTokens: Long?,
    val totalThinkingTokens: Long?,
    val cacheHitRatio: Double?,
    val activeDays: Int,
    val peakDay: DailyTokenBucket?,
    val currentStreakDays: Int,
    val longestStreakDays: Int,
    val totalTurns: Int,
    val totalSteps: Int,
    val scannedSessions: Int,
    val byModel: List<DailyModelBreakdown>,
    val updatedAtMs: Long
)

object TokenHeatmapAggregator {
    private const val MIN_VALID_EPOCH_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    private const val MAX_JSON_LINE_CHARS = 4 * 1024 * 1024

    private data class MutableModelAcc(
        val model: String,
        var uncached: Long? = null,
        var cacheRead: Long? = null,
        var cacheWrite: Long? = null,
        var output: Long? = null,
        var thinking: Long? = null
    ) {
        fun add(
            u: Long?,
            cr: Long?,
            cw: Long?,
            out: Long?,
            th: Long?
        ) {
            uncached = addOptLong(uncached, u)
            cacheRead = addOptLong(cacheRead, cr)
            cacheWrite = addOptLong(cacheWrite, cw)
            output = addOptLong(output, out)
            thinking = addOptLong(thinking, th)
        }

        fun freeze(): DailyModelBreakdown = DailyModelBreakdown(
            model = model,
            uncachedInputTokens = uncached,
            cacheReadTokens = cacheRead,
            cacheWriteTokens = cacheWrite,
            outputTokens = output,
            thinkingTokens = thinking
        )
    }

    private data class MutableDayAcc(
        val dateIso: String,
        val epochDay: Long,
        var uncached: Long? = null,
        var cacheRead: Long? = null,
        var cacheWrite: Long? = null,
        var output: Long? = null,
        var thinking: Long? = null,
        var turnCount: Int = 0,
        var stepCount: Int = 0,
        val sessionIds: LinkedHashSet<String> = linkedSetOf(),
        val byModel: LinkedHashMap<String, MutableModelAcc> = linkedMapOf()
    ) {
        fun addStep(
            sessionId: String,
            model: String?,
            u: Long?,
            cr: Long?,
            cw: Long?,
            out: Long?,
            th: Long?,
            isNewTurn: Boolean
        ) {
            uncached = addOptLong(uncached, u)
            cacheRead = addOptLong(cacheRead, cr)
            cacheWrite = addOptLong(cacheWrite, cw)
            output = addOptLong(output, out)
            thinking = addOptLong(thinking, th)
            stepCount += 1
            if (isNewTurn) turnCount += 1
            if (sessionId.isNotBlank()) sessionIds.add(sessionId)
            val mKey = model?.trim()?.takeIf { it.isNotEmpty() }
            if (mKey != null) {
                byModel.getOrPut(mKey) { MutableModelAcc(mKey) }.add(u, cr, cw, out, th)
            }
        }

        fun freeze(): DailyTokenBucket = DailyTokenBucket(
            dateIso = dateIso,
            epochDay = epochDay,
            uncachedInputTokens = uncached,
            cacheReadTokens = cacheRead,
            cacheWriteTokens = cacheWrite,
            outputTokens = output,
            thinkingTokens = thinking,
            turnCount = turnCount,
            stepCount = stepCount,
            sessionIds = sessionIds.toSet(),
            byModel = byModel.mapValues { it.value.freeze() }
        )
    }

    /**
     * Stream-parses an official `agy` `transcript_full.jsonl` / `transcript.jsonl` into per-day
     * token buckets in [zoneId]. Lines without token metrics or user turn markers are skipped
     * in O(1) before JSON decoding so multi-megabyte transcripts stay fast and low-memory.
     */
    fun parseTranscriptJsonlDailyBuckets(
        reader: BufferedReader,
        sessionId: String,
        fallbackEpochMs: Long? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Map<String, DailyTokenBucket> {
        val days = linkedMapOf<String, MutableDayAcc>()
        var lastKnownEpochMs: Long? = null
        var turnOpenForCounting = false

        while (true) {
            val rawLine = reader.readLine() ?: break
            if (rawLine.isBlank() || rawLine.length > MAX_JSON_LINE_CHARS) continue

            val mayHaveUsage = rawLine.contains("tokens", ignoreCase = true) ||
                rawLine.contains("TokenCount") ||
                rawLine.contains("\"usage\"") ||
                rawLine.contains("\"usageMetadata\"") ||
                rawLine.contains("\"usage_metadata\"")
            val mayBeUserTurn = rawLine.contains("USER_EXPLICIT") ||
                rawLine.contains("USER_INPUT") ||
                rawLine.contains("\"user_message\"") ||
                rawLine.contains("\"user_prompt\"") ||
                rawLine.contains("\"turn_start\"") ||
                rawLine.contains("\"role\":\"user\"") ||
                rawLine.contains("\"role\": \"user\"")

            if (!mayHaveUsage && !mayBeUserTurn) continue

            val obj = runCatching {
                AgydJson.parseToJsonElement(rawLine) as? JsonObject
            }.getOrNull() ?: continue

            val lineTs = extractTimestampMs(obj)
            if (lineTs != null) {
                lastKnownEpochMs = lineTs
            }

            if (mayBeUserTurn && isUserTurnBoundary(obj)) {
                turnOpenForCounting = true
            }

            if (!mayHaveUsage) continue

            val sample = extractStepUsage(obj) ?: continue
            val effectiveTs = lineTs ?: lastKnownEpochMs ?: fallbackEpochMs ?: continue
            if (effectiveTs < MIN_VALID_EPOCH_MS) continue

            val localDate = Instant.ofEpochMilli(effectiveTs).atZone(zoneId).toLocalDate()
            val iso = localDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val acc = days.getOrPut(iso) { MutableDayAcc(iso, localDate.toEpochDay()) }
            val countTurn = turnOpenForCounting || acc.turnCount == 0
            turnOpenForCounting = false
            acc.addStep(
                sessionId = sessionId,
                model = sample.model,
                u = sample.uncachedInputTokens,
                cr = sample.cacheReadTokens,
                cw = sample.cacheWriteTokens,
                out = sample.outputTokens,
                th = sample.thinkingTokens,
                isNewTurn = countTurn
            )
        }

        return days.mapValues { it.value.freeze() }
    }

    /**
     * Merges multiple session or source daily bucket maps into a single per-day map, preserving
     * strict `null` semantics (unreported subfields never turn into `0`).
     */
    fun mergeDailyBucketMaps(
        maps: Iterable<Map<String, DailyTokenBucket>>
    ): Map<String, DailyTokenBucket> {
        val merged = linkedMapOf<String, MutableDayAcc>()
        for (sourceMap in maps) {
            for ((iso, bucket) in sourceMap) {
                if (bucket.totalTokens <= 0L && bucket.stepCount <= 0) continue
                val acc = merged.getOrPut(iso) { MutableDayAcc(iso, bucket.epochDay) }
                acc.uncached = addOptLong(acc.uncached, bucket.uncachedInputTokens)
                acc.cacheRead = addOptLong(acc.cacheRead, bucket.cacheReadTokens)
                acc.cacheWrite = addOptLong(acc.cacheWrite, bucket.cacheWriteTokens)
                acc.output = addOptLong(acc.output, bucket.outputTokens)
                acc.thinking = addOptLong(acc.thinking, bucket.thinkingTokens)
                acc.turnCount += bucket.turnCount
                acc.stepCount += bucket.stepCount
                acc.sessionIds.addAll(bucket.sessionIds)
                for ((modelKey, mBucket) in bucket.byModel) {
                    acc.byModel.getOrPut(modelKey) { MutableModelAcc(modelKey) }.add(
                        mBucket.uncachedInputTokens,
                        mBucket.cacheReadTokens,
                        mBucket.cacheWriteTokens,
                        mBucket.outputTokens,
                        mBucket.thinkingTokens
                    )
                }
            }
        }
        return merged.mapValues { it.value.freeze() }
    }

    /**
     * Produces the full [TokenHeatmapSummary] over `[today - (rangeDays - 1), today]` inclusive.
     */
    /**
     * Merges per-session daily bucket maps across multiple sources (本机 / 远程 PC / 官方远程)
     * with strict cross-source deduplication keyed by `(sessionId, dateIso)`.
     * When the same session appears in multiple sources on the same day, the richer/higher-token
     * bucket wins instead of double-counting.
     *
     * @return Pair of `(mergedDaysByIso, distinctSessionCount)`.
     */
    fun mergeSessionBucketMapsDeduplicated(
        sources: List<Map<String, Map<String, DailyTokenBucket>>>
    ): Pair<Map<String, DailyTokenBucket>, Int> {
        val dedupedBySession = linkedMapOf<String, LinkedHashMap<String, DailyTokenBucket>>()
        for (sourceMap in sources) {
            for ((rawSid, dayMap) in sourceMap) {
                val sid = rawSid.trim()
                if (sid.isEmpty()) continue
                val sessionDays = dedupedBySession.getOrPut(sid) { linkedMapOf() }
                for ((dateIso, bucket) in dayMap) {
                    val normalizedBucket = if (sid in bucket.sessionIds) { 
                        bucket
                    } else {
                        bucket.copy(sessionIds = bucket.sessionIds + sid)
                    }
                    val existing = sessionDays[dateIso]
                    if (existing == null || isRicherBucket(normalizedBucket, existing)) {
                        sessionDays[dateIso] = normalizedBucket
                    }
                }
            }
        }
        val merged = mergeDailyBucketMaps(dedupedBySession.values)
        return merged to dedupedBySession.size
    }

    private fun isRicherBucket(candidate: DailyTokenBucket, current: DailyTokenBucket): Boolean {
        if (candidate.totalTokens != current.totalTokens) return candidate.totalTokens > current.totalTokens
        if (candidate.stepCount != current.stepCount) return candidate.stepCount > current.stepCount
        if (candidate.turnCount != current.turnCount) return candidate.turnCount > current.turnCount
        return candidate.byModel.size > current.byModel.size
    }

    fun buildSummary(
        mergedDays: Map<String, DailyTokenBucket>,
        rangeDays: Int,
        scannedSessions: Int,
        today: LocalDate = LocalDate.now(),
        updatedAtMs: Long = System.currentTimeMillis()
    ): TokenHeatmapSummary {
        val safeDays = rangeDays.coerceAtLeast(7)
        val endDay = today.toEpochDay()
        val startDay = endDay - (safeDays - 1).toLong()

        val filtered = mergedDays
            .filterValues { it.epochDay in startDay..endDay && it.totalTokens > 0L }

        val levels = computeIntensityLevels(filtered.values)

        var totalTokens = 0L
        var totalUncached: Long? = null
        var totalCacheRead: Long? = null
        var totalCacheWrite: Long? = null
        var totalOutput: Long? = null
        var totalThinking: Long? = null
        var totalTurns = 0
        var totalSteps = 0
        var peakDay: DailyTokenBucket? = null
        val modelTotals = linkedMapOf<String, MutableModelAcc>()

        for (day in filtered.values) {
            totalTokens += day.totalTokens
            totalUncached = addOptLong(totalUncached, day.uncachedInputTokens)
            totalCacheRead = addOptLong(totalCacheRead, day.cacheReadTokens)
            totalCacheWrite = addOptLong(totalCacheWrite, day.cacheWriteTokens)
            totalOutput = addOptLong(totalOutput, day.outputTokens)
            totalThinking = addOptLong(totalThinking, day.thinkingTokens)
            totalTurns += day.turnCount
            totalSteps += day.stepCount
            if (peakDay == null || day.totalTokens > peakDay.totalTokens ||
                (day.totalTokens == peakDay.totalTokens && day.epochDay > peakDay.epochDay)
            ) {
                peakDay = day
            }
            for ((mKey, mVal) in day.byModel) {
                modelTotals.getOrPut(mKey) { MutableModelAcc(mKey) }.add(
                    mVal.uncachedInputTokens,
                    mVal.cacheReadTokens,
                    mVal.cacheWriteTokens,
                    mVal.outputTokens,
                    mVal.thinkingTokens
                )
            }
        }

        val activeEpochDays = filtered.values.map { it.epochDay }.toHashSet()
        // Current streak counts back from today, or from yesterday if today has no activity yet.
        val streakAnchor = when {
            endDay in activeEpochDays -> endDay
            (endDay - 1L) in activeEpochDays -> endDay - 1L
            else -> null
        }
        var currentStreak = 0
        if (streakAnchor != null) {
            var cursor = streakAnchor
            while (cursor >= startDay && cursor in activeEpochDays) {
                currentStreak += 1
                cursor -= 1L
            }
        }

        var longestStreak = 0
        var running = 0
        for (d in startDay..endDay) {
            if (d in activeEpochDays) {
                running += 1
                if (running > longestStreak) longestStreak = running
            } else {
                running = 0
            }
        }

        val cacheHitRatio = if (totalCacheRead != null) {
            val denom = (totalUncached ?: 0L) + totalCacheRead
            if (denom > 0L) (totalCacheRead.toDouble() / denom.toDouble()).coerceIn(0.0, 1.0) else null
        } else null

        val sortedModels = modelTotals.values
            .map { it.freeze() }
            .filter { it.totalTokens > 0L }
            .sortedByDescending { it.totalTokens }

        return TokenHeatmapSummary(
            rangeDays = safeDays,
            startEpochDay = startDay,
            endEpochDay = endDay,
            daysByIso = filtered,
            levelsByIso = levels,
            totalTokens = totalTokens,
            totalUncachedInputTokens = totalUncached,
            totalCacheReadTokens = totalCacheRead,
            totalCacheWriteTokens = totalCacheWrite,
            totalOutputTokens = totalOutput,
            totalThinkingTokens = totalThinking,
            cacheHitRatio = cacheHitRatio,
            activeDays = filtered.size,
            peakDay = peakDay,
            currentStreakDays = currentStreak,
            longestStreakDays = longestStreak,
            totalTurns = totalTurns,
            totalSteps = totalSteps,
            scannedSessions = scannedSessions,
            byModel = sortedModels,
            updatedAtMs = updatedAtMs
        )
    }

    /**
     * Maps non-zero daily totals into levels `1..4` using percentile thresholds with log-scale
     * fallback so a single outlier day cannot flatten normal usage days into one shade.
     */
    fun computeIntensityLevels(days: Collection<DailyTokenBucket>): Map<String, Int> {
        val active = days.filter { it.totalTokens > 0L }
        if (active.isEmpty()) return emptyMap()
        if (active.size == 1) return mapOf(active.first().dateIso to 3)

        val sorted = active.map { it.totalTokens }.sorted()
        val minVal = sorted.first()
        val maxVal = sorted.last()
        if (minVal == maxVal) {
            return active.associate { it.dateIso to 3 }
        }

        if (sorted.size < 4) {
            val logMin = ln(minVal.toDouble() + 1.0)
            val logMax = ln(maxVal.toDouble() + 1.0)
            val span = (logMax - logMin).coerceAtLeast(1e-6)
            return active.associate { day ->
                val norm = ((ln(day.totalTokens.toDouble() + 1.0) - logMin) / span).coerceIn(0.0, 1.0)
                val level = when {
                    norm < 0.25 -> 1
                    norm < 0.55 -> 2
                    norm < 0.85 -> 3
                    else -> 4
                }
                day.dateIso to level
            }
        }

        val q1 = sorted[((sorted.size - 1) * 0.25).toInt()]
        val q2 = sorted[((sorted.size - 1) * 0.55).toInt()]
        val q3 = sorted[((sorted.size - 1) * 0.82).toInt()]

        if (q1 == q3) {
            val logMin = ln(minVal.toDouble() + 1.0)
            val logMax = ln(maxVal.toDouble() + 1.0)
            val span = (logMax - logMin).coerceAtLeast(1e-6)
            return active.associate { day ->
                val norm = ((ln(day.totalTokens.toDouble() + 1.0) - logMin) / span).coerceIn(0.0, 1.0)
                val level = when {
                    norm < 0.25 -> 1
                    norm < 0.55 -> 2
                    norm < 0.82 -> 3
                    else -> 4
                }
                day.dateIso to level
            }
        }

        return active.associate { day ->
            val v = day.totalTokens
            val level = when {
                v <= q1 -> 1
                v <= q2 -> 2
                v <= q3 -> 3
                else -> 4
            }
            day.dateIso to level
        }
    }

    fun parseIsoOrEpochTimestampMs(raw: JsonElement?): Long? {
        if (raw == null) return null
        return when (raw) {
            is JsonPrimitive -> {
                if (raw.isString) {
                    parseTimestampStringMs(raw.content)
                } else {
                    val num = raw.longOrNull ?: raw.doubleOrNull?.toLong() ?: return null
                    normalizeEpochUnit(num)
                }
            }
            is JsonObject -> {
                val secs = raw["seconds"]?.let { (it as? JsonPrimitive)?.longOrNull }
                    ?: raw["seconds"]?.let { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() }
                    ?: return null
                val nanos = raw["nanos"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L
                val ms = secs * 1000L + nanos / 1_000_000L
                ms.takeIf { it >= MIN_VALID_EPOCH_MS }
            }
            else -> null
        }
    }

    fun parseTimestampStringMs(raw: String?): Long? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        trimmed.toLongOrNull()?.let { return normalizeEpochUnit(it) }
        val parsed = runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()
            ?: return null
        return parsed.takeIf { it >= MIN_VALID_EPOCH_MS }
    }

    fun formatTokenCount(value: Long?): String {
        val v = value ?: return "—"
        return when {
            v >= 1_000_000_000L -> String.format(Locale.US, "%.2fB", v / 1_000_000_000.0)
            v >= 1_000_000L -> String.format(Locale.US, "%.1fM", v / 1_000_000.0)
            v >= 1_000L -> String.format(Locale.US, "%.1fk", v / 1_000.0)
            else -> v.toString()
        }
    }

    fun addOptLong(acc: Long?, next: Long?): Long? = when {
        acc == null && next == null -> null
        acc == null -> next
        next == null -> acc
        else -> acc + next
    }

    private fun normalizeEpochUnit(num: Long): Long? {
        val ms = when {
            num <= 0L -> return null
            num < 100_000_000_000L -> num * 1000L // seconds -> ms
            num > 100_000_000_000_000L -> num / 1_000L // microseconds -> ms
            else -> num
        }
        return ms.takeIf { it >= MIN_VALID_EPOCH_MS }
    }

    private fun extractTimestampMs(obj: JsonObject): Long? {
        val directKeys = listOf("created_at", "createdAt", "timestamp", "time", "ts", "completed_at")
        for (k in directKeys) {
            parseIsoOrEpochTimestampMs(obj[k])?.let { return it }
        }
        (obj["metadata"] as? JsonObject)?.let { meta ->
            for (k in directKeys) {
                parseIsoOrEpochTimestampMs(meta[k])?.let { return it }
            }
        }
        (obj["chatStartMetadata"] as? JsonObject)?.let { meta ->
            parseIsoOrEpochTimestampMs(meta["createdAt"])?.let { return it }
        }
        return null
    }

    private fun isUserTurnBoundary(obj: JsonObject): Boolean {
        val entryType = listOf("type", "event", "kind")
            .firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.contentOrNull }
            ?.lowercase(Locale.US)
            .orEmpty()
        if (entryType in setOf("user", "user_input", "user_message", "user_prompt", "prompt", "turn_start")) {
            return true
        }
        val source = (obj["source"] as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.US).orEmpty()
        if (source == "user_explicit") return true

        val role = ((obj["role"] as? JsonPrimitive)?.contentOrNull
            ?: ((obj["message"] as? JsonObject)?.get("role") as? JsonPrimitive)?.contentOrNull)
            ?.lowercase(Locale.US)
            .orEmpty()
        if (role == "user") {
            if (obj["tool_call_id"] != null || obj["toolResult"] != null) return false
            val arr = obj["content"] as? JsonArray
            if (arr != null && arr.isNotEmpty() && arr.all { elem ->
                    val c = elem as? JsonObject
                    (c?.get("type") as? JsonPrimitive)?.contentOrNull == "tool_result" ||
                        c?.get("functionResponse") != null
                }
            ) {
                return false
            }
            return true
        }
        return false
    }

    private data class ParsedStep(
        val model: String?,
        val uncachedInputTokens: Long?,
        val cacheReadTokens: Long?,
        val cacheWriteTokens: Long?,
        val outputTokens: Long?,
        val thinkingTokens: Long?
    ) {
        fun hasAnyMetric(): Boolean =
            uncachedInputTokens != null ||
                cacheReadTokens != null ||
                cacheWriteTokens != null ||
                outputTokens != null ||
                thinkingTokens != null
    }

    private fun extractStepUsage(obj: JsonObject): ParsedStep? {
        val usageObj = (obj["usage"] as? JsonObject)
            ?: (obj["usageMetadata"] as? JsonObject)
            ?: (obj["usage_metadata"] as? JsonObject)
            ?: (obj["tokenUsage"] as? JsonObject)
            ?: (obj["token_usage"] as? JsonObject)
            ?: (obj["turn_usage"] as? JsonObject)
            ?: ((obj["response"] as? JsonObject)?.let {
                (it["usageMetadata"] as? JsonObject) ?: (it["usage"] as? JsonObject)
            })
            ?: ((obj["result"] as? JsonObject)?.let {
                (it["usage"] as? JsonObject) ?: (it["usageMetadata"] as? JsonObject)
            })
            ?: ((obj["metrics"] as? JsonObject)?.get("usage") as? JsonObject)
            ?: run {
                val isUsageUpdate = (obj["sessionUpdate"] as? JsonPrimitive)?.contentOrNull == "usage_update"
                val hasTopLevel = obj.containsKey("input_tokens") ||
                    obj.containsKey("uncached_input_tokens") ||
                    obj.containsKey("cache_read_tokens") ||
                    obj.containsKey("cache_write_tokens") ||
                    obj.containsKey("output_tokens") ||
                    obj.containsKey("thinking_tokens") ||
                    obj.containsKey("thought_tokens") ||
                    obj.containsKey("thoughtTokens") ||
                    obj.containsKey("promptTokenCount") ||
                    obj.containsKey("candidatesTokenCount")
                if (isUsageUpdate || hasTopLevel) obj else null
            } ?: return null

        val modelKeys = listOf("model", "modelVersion", "model_version", "modelName", "model_name")
        val model = firstStr(obj, modelKeys)
            ?: (obj["response"] as? JsonObject)?.let { firstStr(it, modelKeys) }
            ?: (obj["metadata"] as? JsonObject)?.let { firstStr(it, modelKeys) }
            ?: firstStr(usageObj, modelKeys)

        val cacheRead = firstLong(
            usageObj,
            listOf(
                "cache_read_tokens", "cacheReadTokens",
                "cached_read_tokens", "cachedReadTokens",
                "cache_read_input_tokens", "cacheReadInputTokens",
                "cachedContentTokenCount", "cached_content_token_count",
                "cached_tokens", "cachedTokens"
            )
        )
        val cacheWrite = firstLong(
            usageObj,
            listOf(
                "cache_write_tokens", "cacheWriteTokens",
                "cached_write_tokens", "cachedWriteTokens",
                "cache_creation_input_tokens", "cacheCreationInputTokens",
                "cache_write_input_tokens"
            )
        )
        val explicitUncached = firstLong(
            usageObj,
            listOf("uncached_input_tokens", "uncachedInputTokens", "input_tokens", "inputTokens")
        )
        val promptTotal = firstLong(
            usageObj,
            listOf("promptTokenCount", "prompt_token_count", "prompt_tokens")
        )
        val uncached = when {
            explicitUncached != null -> explicitUncached
            promptTotal != null && cacheRead != null -> (promptTotal - cacheRead).coerceAtLeast(0L)
            promptTotal != null -> promptTotal
            else -> null
        }
        val output = firstLong(
            usageObj,
            listOf(
                "output_tokens", "outputTokens",
                "responseOutputTokens", "response_output_tokens",
                "candidatesTokenCount", "candidates_token_count",
                "completion_tokens", "completionTokens"
            )
        )
        val thinking = firstLong(
            usageObj,
            listOf(
                "thinking_tokens", "thinkingTokens",
                "thinkingOutputTokens", "thinking_output_tokens",
                "thoughtsTokenCount", "thoughts_token_count",
                "reasoning_tokens", "reasoningTokens",
                "thought_tokens", "thoughtTokens"
            )
        )

        val sample = ParsedStep(
            model = model,
            uncachedInputTokens = uncached,
            cacheReadTokens = cacheRead,
            cacheWriteTokens = cacheWrite,
            outputTokens = output,
            thinkingTokens = thinking
        )
        return sample.takeIf { it.hasAnyMetric() }
    }

    private fun firstLong(obj: JsonObject, keys: List<String>): Long? {
        for (k in keys) {
            val p = obj[k] as? JsonPrimitive ?: continue
            val v = p.longOrNull ?: p.contentOrNull?.toLongOrNull()
            if (v != null && v >= 0L) return v
        }
        return null
    }

    private fun firstStr(obj: JsonObject, keys: List<String>): String? {
        for (k in keys) {
            val s = (obj[k] as? JsonPrimitive)?.contentOrNull?.trim()
            if (!s.isNullOrEmpty()) return s
        }
        return null
    }
}
