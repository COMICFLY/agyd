package io.github.comicfly.agyd.data.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

const val EXPECTED_DAEMON_PROTOCOL_VERSION = 1

val AgydJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
}

@Serializable
data class RuntimeJson(
    val port: Int,
    val token: String,
    val pid: Int,
    @SerialName("daemon_protocol_version")
    val daemonProtocolVersion: Int
)

@Serializable
data class ActiveTurnStatus(
    val state: String = "idle",
    @SerialName("session_id")
    val sessionId: String? = null,
    @SerialName("turn_id")
    val turnId: String? = null,
    @SerialName("started_at_ms")
    val startedAtMs: Long? = null,
    @SerialName("step_count")
    val stepCount: Long? = null,
    @SerialName("active_tool")
    val activeTool: String? = null,
    @SerialName("cancel_requested")
    val cancelRequested: Boolean = false
) {
    val isActive: Boolean
        get() = state != "idle"
}

@Serializable
data class ApprovalOption(
    @SerialName("option_id")
    val optionId: String,
    val label: String,
    val kind: String? = null,
    val description: String? = null
)

@Serializable
data class ApprovalPayload(
    @SerialName("approval_id")
    val approvalId: String,
    @SerialName("session_id")
    val sessionId: String? = null,
    @SerialName("turn_id")
    val turnId: String? = null,
    @SerialName("tool_name")
    val toolName: String,
    @SerialName("risk_category")
    val riskCategory: String,
    @SerialName("risk_level")
    val riskLevel: String,
    val summary: String,
    @SerialName("target_package")
    val targetPackage: String? = null,
    val argv: List<String>? = null,
    val options: List<ApprovalOption> = emptyList(),
    @SerialName("is_question")
    val isQuestion: Boolean = false,
    @SerialName("requires_explicit_confirm")
    val requiresExplicitConfirm: Boolean = true,
    @SerialName("created_at_ms")
    val createdAtMs: Long = 0,
    @SerialName("expires_at_ms")
    val expiresAtMs: Long = 0
)

@Serializable
data class InputOverlayEvent(
    val action: String,
    val x: Int? = null,
    val y: Int? = null,
    @SerialName("end_x")
    val endX: Int? = null,
    @SerialName("end_y")
    val endY: Int? = null,
    @SerialName("norm_x")
    val normX: Float? = null,
    @SerialName("norm_y")
    val normY: Float? = null,
    @SerialName("norm_end_x")
    val normEndX: Float? = null,
    @SerialName("norm_end_y")
    val normEndY: Float? = null,
    @SerialName("display_width")
    val displayWidth: Int? = null,
    @SerialName("display_height")
    val displayHeight: Int? = null,
    val keycode: String? = null
)

@Serializable
data class ServerHello(
    @SerialName("daemon_protocol_version")
    val daemonProtocolVersion: Int = 1,
    @SerialName("daemon_version")
    val daemonVersion: String = "",
    @SerialName("agy_version")
    val agyVersion: String? = null,
    val pid: Int = 0,
    @SerialName("active_turn")
    val activeTurn: ActiveTurnStatus = ActiveTurnStatus(),
    @SerialName("latest_seq")
    val latestSeq: Long = 0,
    @SerialName("earliest_replay_seq")
    val earliestReplaySeq: Long = 0,
    @SerialName("pending_approvals")
    val pendingApprovals: List<ApprovalPayload> = emptyList()
)

@Serializable
data class ContextTokenChild(
    val name: String,
    @SerialName("num_tokens")
    val numTokens: Long
)

@Serializable
data class ContextTokenGroup(
    val type: String,
    val name: String,
    @SerialName("num_tokens")
    val numTokens: Long,
    val source: String? = null,
    val children: List<ContextTokenChild> = emptyList()
)

@Serializable
data class ContextWindowUsage(
    @SerialName("used_tokens")
    val usedTokens: Long? = null,
    @SerialName("max_tokens")
    val maxTokens: Long? = null,
    @SerialName("fill_ratio")
    val fillRatio: Double? = null,
    @SerialName("cached_tokens")
    val cachedTokens: Long? = null,
    @SerialName("total_tokens")
    val totalTokens: Long? = null,
    @SerialName("token_groups")
    val tokenGroups: List<ContextTokenGroup> = emptyList(),
    @SerialName("breakdown_total_tokens")
    val breakdownTotalTokens: Long? = null
)

@Serializable
data class TurnUsage(
    @SerialName("turn_index")
    val turnIndex: Long? = null,
    val model: String? = null,
    @SerialName("uncached_input_tokens")
    val uncachedInputTokens: Long? = null,
    @SerialName("cache_read_tokens")
    val cacheReadTokens: Long? = null,
    @SerialName("cache_write_tokens")
    val cacheWriteTokens: Long? = null,
    @SerialName("output_tokens")
    val outputTokens: Long? = null,
    @SerialName("thinking_tokens")
    val thinkingTokens: Long? = null,
    @SerialName("step_count")
    val stepCount: Long? = null,
    @SerialName("duration_ms")
    val durationMs: Long? = null
) {
    val hasAnyMetric: Boolean
        get() = uncachedInputTokens != null ||
            cacheReadTokens != null ||
            cacheWriteTokens != null ||
            outputTokens != null ||
            thinkingTokens != null ||
            stepCount != null ||
            durationMs != null

    val reportedTotalTokens: Long?
        get() {
            val parts = listOfNotNull(
                uncachedInputTokens,
                cacheReadTokens,
                cacheWriteTokens,
                outputTokens,
                thinkingTokens
            )
            return if (parts.isEmpty()) null else parts.sum()
        }

    val cacheHitRatio: Double?
        get() {
            val read = cacheReadTokens ?: return null
            val denom = (uncachedInputTokens ?: 0L) + read
            return if (denom > 0L) (read.toDouble() / denom.toDouble()).coerceIn(0.0, 1.0) else null
        }
}

@Serializable
data class ModelUsageSubtotal(
    val model: String,
    @SerialName("uncached_input_tokens")
    val uncachedInputTokens: Long? = null,
    @SerialName("cache_read_tokens")
    val cacheReadTokens: Long? = null,
    @SerialName("cache_write_tokens")
    val cacheWriteTokens: Long? = null,
    @SerialName("output_tokens")
    val outputTokens: Long? = null,
    @SerialName("thinking_tokens")
    val thinkingTokens: Long? = null
)

@Serializable
data class SessionUsage(
    @SerialName("uncached_input_tokens")
    val uncachedInputTokens: Long? = null,
    @SerialName("cache_read_tokens")
    val cacheReadTokens: Long? = null,
    @SerialName("cache_write_tokens")
    val cacheWriteTokens: Long? = null,
    @SerialName("output_tokens")
    val outputTokens: Long? = null,
    @SerialName("thinking_tokens")
    val thinkingTokens: Long? = null,
    @SerialName("turn_count")
    val turnCount: Long? = null,
    @SerialName("step_count")
    val stepCount: Long? = null,
    @SerialName("cache_hit_ratio")
    val cacheHitRatio: Double? = null,
    @SerialName("by_model")
    val byModel: List<ModelUsageSubtotal> = emptyList(),
    val turns: List<TurnUsage> = emptyList(),
    @SerialName("total_duration_ms")
    val totalDurationMs: Long? = null
) {
    val reportedTotalTokens: Long?
        get() {
            val parts = listOfNotNull(
                uncachedInputTokens,
                cacheReadTokens,
                cacheWriteTokens,
                outputTokens,
                thinkingTokens
            )
            return if (parts.isEmpty()) null else parts.sum()
        }
}

@Serializable
data class ModelChoice(
    val value: String,
    val name: String,
    val group: String? = null
)

@Serializable
data class SessionConfigState(
    val currentModelValue: String? = null,
    val currentModelName: String? = null,
    val availableModels: List<ModelChoice> = emptyList(),
    val currentThoughtLevel: String? = null,
    val availableThoughtLevels: List<ModelChoice> = emptyList()
)

@Serializable
data class SessionSummary(
    val sessionId: String,
    val title: String,
    val workDir: String? = null,
    val updatedAtMs: Long = 0
)

@Serializable
data class TodoStepItem(
    val title: String,
    val status: String = "pending"
)

@Serializable
data class SlashCommandInfo(
    val name: String,
    val description: String = "",
    val source: String = "agy"
)

sealed interface DaemonEvent {
    data class Connected(val hello: ServerHello) : DaemonEvent
    data class Disconnected(val reason: String?) : DaemonEvent
    data class TurnStatusUpdated(val seq: Long, val activeTurn: ActiveTurnStatus) : DaemonEvent
    data class ApprovalRequested(val seq: Long, val approval: ApprovalPayload) : DaemonEvent
    data class ApprovalResolved(val seq: Long, val approvalId: String, val outcome: String) : DaemonEvent
    data class ToolProgress(
        val seq: Long,
        val callId: String,
        val toolName: String,
        val stage: String,
        val overlay: InputOverlayEvent?,
        val sessionId: String? = null
    ) : DaemonEvent
    data class TextDelta(val seq: Long, val sessionId: String?, val delta: String) : DaemonEvent
    data class ThoughtDelta(val seq: Long, val sessionId: String?, val delta: String) : DaemonEvent
    data class AcpToolCall(
        val seq: Long,
        val sessionId: String?,
        val callId: String,
        val title: String,
        val kind: String? = null,
        val status: String = "in_progress",
        val inputSummary: String? = null,
        val outputSummary: String? = null,
        val locations: List<String> = emptyList()
    ) : DaemonEvent
    data class ContextCompaction(
        val seq: Long,
        val sessionId: String?,
        val phase: String,
        val summary: String? = null,
        val beforeTokens: Long? = null,
        val afterTokens: Long? = null
    ) : DaemonEvent
    data class TodoListUpdated(
        val seq: Long,
        val sessionId: String?,
        val callId: String,
        val title: String,
        val steps: List<TodoStepItem>
    ) : DaemonEvent
    data class FocusUpdated(
        val seq: Long,
        val sessionId: String?,
        val focus: String
    ) : DaemonEvent
    data class UserMessageReplay(val seq: Long, val sessionId: String?, val text: String) : DaemonEvent
    data class SessionsLoaded(val sessions: List<SessionSummary>) : DaemonEvent
    data class SessionLoadCompleted(val sessionId: String) : DaemonEvent
    data class SessionInfoUpdated(val seq: Long, val sessionId: String, val title: String) : DaemonEvent
    data class SessionConfigUpdated(
        val config: SessionConfigState,
        val sessionId: String? = null
    ) : DaemonEvent
    data class AvailableCommandsUpdated(
        val sessionId: String?,
        val commands: List<SlashCommandInfo>
    ) : DaemonEvent
    data class McpConfigApplied(val ok: Boolean, val message: String) : DaemonEvent
    data class AccountUsageResult(
        val ok: Boolean,
        val quota: AccountQuotaState? = null,
        val error: String? = null
    ) : DaemonEvent
    data class ToolOutput(
        val seq: Long,
        val callId: String,
        val toolName: String,
        val content: String,
        val imageBase64: String? = null,
        val origWidth: Int? = null,
        val origHeight: Int? = null,
        val scaledWidth: Int? = null,
        val scaledHeight: Int? = null,
        val sessionId: String? = null
    ) : DaemonEvent
    data class UsageUpdated(
        val seq: Long,
        val contextWindow: ContextWindowUsage?,
        val turnUsage: TurnUsage? = null,
        val sessionUsage: SessionUsage? = null,
        val source: String? = null,
        val sessionId: String? = null
    ) : DaemonEvent
    data class EmergencyStopAck(val seq: Long, val stage: String, val settled: Boolean, val message: String?) : DaemonEvent
    data class DiagnosticsReady(val requestId: String, val ok: Boolean, val jsonPayload: String) : DaemonEvent
    data class RawAcpFrame(val seq: Long, val frame: JsonObject) : DaemonEvent
    data class WorkspaceArtifactsLoaded(
        val requestId: String,
        val ok: Boolean,
        val workDir: String? = null,
        val items: List<io.github.comicfly.agyd.data.runtime.WorkspaceArtifactItem> = emptyList(),
        val error: String? = null
    ) : DaemonEvent
    data class WorkspaceArtifactRead(
        val requestId: String,
        val ok: Boolean,
        val path: String = "",
        val isImage: Boolean = false,
        val content: String? = null,
        val imageBase64: String? = null,
        val error: String? = null
    ) : DaemonEvent

    data class WorkspaceDirsLoaded(
        val requestId: String,
        val ok: Boolean,
        val currentPath: String = "",
        val parentPath: String? = null,
        val entries: List<io.github.comicfly.agyd.data.runtime.DirectoryEntry> = emptyList(),
        val error: String? = null
    ) : DaemonEvent

    data class WorkspaceMkdirResult(
        val requestId: String,
        val ok: Boolean,
        val path: String? = null,
        val error: String? = null
    ) : DaemonEvent
    data class ErrorNotice(val code: String, val message: String, val recoverable: Boolean) : DaemonEvent
}

data class AccountQuotaBucket(
    val id: String,
    val name: String,
    val window: String,
    val remainingFraction: Double,
    val resetTimeIso: String? = null,
    val description: String? = null,
    val disabled: Boolean = false
)

data class AccountQuotaGroup(
    val name: String,
    val description: String? = null,
    val buckets: List<AccountQuotaBucket> = emptyList()
)

data class AccountQuotaState(
    val description: String? = null,
    val groups: List<AccountQuotaGroup> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val supported: Boolean = true,
    val authMode: String? = null,
    val cached: Boolean = false,
    val debounced: Boolean = false
)

/**
 * Pure coordinate scaling helper translating between physical device pixels,
 * scaled `screen_capture` image coordinates, and `[0f, 1f]` normalized Canvas preview coordinates.
 */
object CoordinateMapper {

    data class Point2D(val x: Float, val y: Float)

    /** Convert a coordinate in the scaled `screen_capture` image space back to physical device pixels. */
    fun scaledToOriginal(
        scaledX: Float,
        scaledY: Float,
        scaledWidth: Int,
        scaledHeight: Int,
        origWidth: Int,
        origHeight: Int
    ): Pair<Int, Int> {
        require(scaledWidth > 0 && scaledHeight > 0) { "scaled dimensions must be positive" }
        require(origWidth > 0 && origHeight > 0) { "original dimensions must be positive" }
        val px = ((scaledX / scaledWidth.toFloat()) * origWidth.toFloat()).toInt().coerceIn(0, origWidth)
        val py = ((scaledY / scaledHeight.toFloat()) * origHeight.toFloat()).toInt().coerceIn(0, origHeight)
        return px to py
    }

    /** Convert physical device pixels to `[0f, 1f]` normalized coordinates for Canvas overlay drawing. */
    fun originalToNormalized(
        origX: Int,
        origY: Int,
        origWidth: Int,
        origHeight: Int
    ): Point2D {
        if (origWidth <= 0 || origHeight <= 0) return Point2D(0f, 0f)
        return Point2D(
            x = (origX.toFloat() / origWidth.toFloat()).coerceIn(0f, 1f),
            y = (origY.toFloat() / origHeight.toFloat()).coerceIn(0f, 1f)
        )
    }

    /** Project normalized `[0f, 1f]` coordinates onto a Jetpack Compose Canvas size. */
    fun normalizedToCanvas(
        normX: Float,
        normY: Float,
        canvasWidth: Float,
        canvasHeight: Float
    ): Point2D {
        return Point2D(
            x = normX.coerceIn(0f, 1f) * canvasWidth,
            y = normY.coerceIn(0f, 1f) * canvasHeight
        )
    }
}
