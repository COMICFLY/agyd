package io.github.comicfly.agyd.state

import io.github.comicfly.agyd.data.protocol.AccountQuotaBucket
import io.github.comicfly.agyd.data.protocol.ActiveTurnStatus
import io.github.comicfly.agyd.data.protocol.ApprovalOption
import io.github.comicfly.agyd.data.protocol.ApprovalPayload
import io.github.comicfly.agyd.data.protocol.ContextTokenGroup
import io.github.comicfly.agyd.data.protocol.ContextWindowUsage
import io.github.comicfly.agyd.data.protocol.DaemonEvent
import io.github.comicfly.agyd.data.protocol.InputOverlayEvent
import io.github.comicfly.agyd.data.protocol.ModelChoice
import io.github.comicfly.agyd.data.protocol.ModelUsageSubtotal
import io.github.comicfly.agyd.data.protocol.ServerHello
import io.github.comicfly.agyd.data.protocol.SessionConfigState
import io.github.comicfly.agyd.data.protocol.SessionSummary
import io.github.comicfly.agyd.data.protocol.SessionUsage
import io.github.comicfly.agyd.data.protocol.SlashCommandInfo
import io.github.comicfly.agyd.data.protocol.TodoStepItem
import io.github.comicfly.agyd.data.protocol.TurnUsage
import io.github.comicfly.agyd.data.remote.AntigravityRemoteClient
import io.github.comicfly.agyd.data.remote.RemoteBackgroundTask
import io.github.comicfly.agyd.data.remote.RemoteBackgroundTaskCompletion
import io.github.comicfly.agyd.data.remote.RemoteDiffLine
import io.github.comicfly.agyd.data.remote.RemoteInstance
import io.github.comicfly.agyd.data.remote.RemoteMessageStep
import io.github.comicfly.agyd.data.remote.RemoteSession
import io.github.comicfly.agyd.data.remote.RemoteStepRole
import io.github.comicfly.agyd.data.remote.RemoteStepsBatch
import io.github.comicfly.agyd.data.runtime.RootRuntimeManager
import io.github.comicfly.agyd.runtime.LiveNotificationCapabilities
import io.github.comicfly.agyd.runtime.LiveNotificationModel
import io.github.comicfly.agyd.runtime.LiveNotificationTracker
import io.github.comicfly.agyd.runtime.LiveProgressStage
import io.github.comicfly.agyd.runtime.compressCommandSnippet
import io.github.comicfly.agyd.runtime.formatKeepAliveSummary
import io.github.comicfly.agyd.ui.glass.CalloutKind
import io.github.comicfly.agyd.ui.glass.MarkdownBlock
import io.github.comicfly.agyd.ui.glass.TaskItemStatus
import io.github.comicfly.agyd.ui.glass.parseMarkdownBlocks
import io.github.comicfly.agyd.ui.screens.ArtifactPreviewKind
import io.github.comicfly.agyd.ui.screens.ComposerTrigger
import io.github.comicfly.agyd.ui.screens.DEFAULT_WORK_DIR_GROUP_KEY
import io.github.comicfly.agyd.ui.screens.DisplayTimelineEntry
import io.github.comicfly.agyd.ui.screens.applyComposerSuggestion
import io.github.comicfly.agyd.ui.screens.artifactKindShortBadge
import io.github.comicfly.agyd.ui.screens.buildDisplayTimelineEntries
import io.github.comicfly.agyd.ui.screens.detectArtifactPreviewKind
import io.github.comicfly.agyd.ui.screens.detectComposerTrigger
import io.github.comicfly.agyd.ui.screens.extractTaskLogPath
import io.github.comicfly.agyd.ui.screens.formatInteractiveQuestionSubmission
import io.github.comicfly.agyd.ui.screens.formatProcessGroupSummary
import io.github.comicfly.agyd.ui.screens.groupSessionsByWorkDir
import io.github.comicfly.agyd.ui.screens.highlightCodeLines
import io.github.comicfly.agyd.ui.screens.parseAskQuestionItems
import io.github.comicfly.agyd.ui.screens.summarizeSystemNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgydReducerTest {

    @Test
    fun connectedAndApprovalLifecycleTransitionsWorkCleanly() {
        var st = AgydUiState()
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.Connected(
                ServerHello(
                    daemonProtocolVersion = 1,
                    daemonVersion = "0.1.0",
                    agyVersion = "1.5.25",
                    pid = 999,
                    activeTurn = ActiveTurnStatus(state = "running", activeTool = "root_shell")
                )
            )
        )
        assertEquals(DaemonConnectionState.CONNECTED, st.connectionState)
        assertEquals("1.5.25", st.agyVersion)
        assertTrue(st.activeTurn.isActive)

        val apr = ApprovalPayload(
            approvalId = "apr-1",
            toolName = "root_shell",
            riskCategory = "dangerous_shell",
            riskLevel = "critical",
            summary = "pm uninstall",
            requiresExplicitConfirm = true
        )
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.ApprovalRequested(2, apr))
        assertEquals(1, st.pendingApprovals.size)

        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.ApprovalResolved(3, "apr-1", "denied"))
        assertTrue(st.pendingApprovals.isEmpty())
    }

    @Test
    fun toolCardsDefaultCollapseUiTreeAndAttachOverlayOntoLastScreenCapture() {
        var st = AgydUiState()

        // 1. ui_tree defaults to collapsed
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.ToolProgress(1, "c1", "ui_tree", "completed", null)
        )
        val uiCard = st.timeline.single() as ChatTimelineItem.ToolCard
        assertTrue(uiCard.defaultCollapsed)
        assertFalse(uiCard.expanded)
        st = AgydReducer.toggleToolCard(st, uiCard.id)
        assertTrue((st.timeline.single() as ChatTimelineItem.ToolCard).expanded)

        // 2. screen_capture followed by input_action tap attaches overlay onto screenshot card
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.ToolOutput(
                seq = 2,
                callId = "c2",
                toolName = "screen_capture",
                content = "1440x3200 -> 486x1080",
                imageBase64 = "AAAA",
                origWidth = 1440,
                origHeight = 3200,
                scaledWidth = 486,
                scaledHeight = 1080
            )
        )
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.ToolProgress(
                seq = 3,
                callId = "c3",
                toolName = "input_action",
                stage = "completed",
                overlay = InputOverlayEvent(action = "tap", x = 720, y = 1600, normX = 0.5f, normY = 0.5f)
            )
        )
        val shotCard = st.timeline.first { it is ChatTimelineItem.ToolCard && it.toolName == "screen_capture" } as ChatTimelineItem.ToolCard
        assertEquals(1, shotCard.overlays.size)
        assertEquals(0.5f, shotCard.overlays[0].normX)
    }

    @Test
    fun streamingTextMergesIntoSingleCohesiveAssistantMessage() {
        var st = AgydUiState()
        st = AgydReducer.appendStreamedParagraphs(st, "\n\nFirst paragraph.\n\nSecond ")
        st = AgydReducer.appendStreamedParagraphs(st, "paragraph continues.")
        assertEquals(1, st.timeline.size)
        val msg = st.timeline.single() as ChatTimelineItem.AssistantParagraph
        assertEquals("First paragraph.\n\nSecond paragraph continues.", msg.text)
        assertTrue(msg.isStreaming)
    }

    @Test
    fun thinkingToolCallAndCompactionStatesReduceCleanly() {
        var st = AgydUiState(activeTurn = ActiveTurnStatus(state = "running", sessionId = "s1"), currentSessionId = "s1")

        // 1. Streaming thought chunks accumulate and switch modelPhase to THINKING
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.ThoughtDelta(1, "s1", "先分析需求，"))
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.ThoughtDelta(2, "s1", "再调用工具。"))
        assertEquals(ModelActivityPhase.THINKING, st.modelPhase)
        val think = st.timeline.single() as ChatTimelineItem.ThinkingBlock
        assertEquals("先分析需求，再调用工具。", think.text)
        assertTrue(think.isThinking)

        // 2. ACP tool_call finalizes ThinkingBlock and adds collapsed ToolCard
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 3,
                sessionId = "s1",
                callId = "tc-1",
                title = "Read MainActivity.kt",
                kind = "read",
                status = "in_progress",
                inputSummary = "{\"path\":\"MainActivity.kt\"}",
                locations = listOf("app/MainActivity.kt:10")
            )
        )
        assertEquals(ModelActivityPhase.TOOL_CALLING, st.modelPhase)
        assertFalse((st.timeline[0] as ChatTimelineItem.ThinkingBlock).isThinking)
        val tc = st.timeline[1] as ChatTimelineItem.ToolCard
        assertEquals("Read MainActivity.kt", tc.title)
        assertEquals("in_progress", tc.stage)
        assertFalse(tc.expanded)

        // 3. ACP tool_call_update updates the same ToolCard in-place
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 4,
                sessionId = "s1",
                callId = "tc-1",
                title = "",
                status = "completed",
                outputSummary = "package io.github.comicfly.agyd"
            )
        )
        val tcDone = st.timeline[1] as ChatTimelineItem.ToolCard
        assertEquals("completed", tcDone.stage)
        assertEquals("package io.github.comicfly.agyd", tcDone.outputText)
        assertEquals(ModelActivityPhase.WAITING, st.modelPhase)

        // 4. Auto-compaction detection on large context token drop
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.UsageUpdated(5, ContextWindowUsage(80_000, 200_000, 0.40)))
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.UsageUpdated(6, ContextWindowUsage(22_000, 200_000, 0.11)))
        val compact = st.timeline.last() as ChatTimelineItem.CompactionNotice
        assertEquals(80_000L, compact.beforeTokens)
        assertEquals(22_000L, compact.afterTokens)
    }

    @Test
    fun markdownSplitterPreservesFencedCodeBlocksAndParserHandlesRichElements() {
        val md = """
            ### 标题

            ```kotlin
            fun a() = 1

            fun b() = 2
            ```

            | 项 | 状态 |
            | --- | --- |
            | Markdown | 已适配 |

            > 引用说明

            - 列表 1
            - 列表 2
        """.trimIndent()

        val parts = AgydReducer.splitMarkdownSafeParagraphs(md)
        // The fenced code block with an internal blank line must stay intact as one paragraph!
        assertTrue(parts.any { it.contains("fun a() = 1\n\nfun b() = 2") })

        val blocks = parseMarkdownBlocks(md)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 3 })
        assertTrue(blocks.any { it is MarkdownBlock.CodeBlock && it.language == "kotlin" })
        assertTrue(blocks.any { it is MarkdownBlock.Table && it.headers == listOf("项", "状态") })
        assertTrue(blocks.any { it is MarkdownBlock.Blockquote })
        assertTrue(blocks.any { it is MarkdownBlock.BulletList && it.items.size == 2 })
    }

    @Test
    fun usageUpdateSeparatesContextWindowTurnUsageAndSessionUsageWithoutZeroFilling() {
        var st = AgydUiState(currentSessionId = "s1")
        val ctx = ContextWindowUsage(usedTokens = 12_000, maxTokens = 200_000, fillRatio = 0.06)
        val turn = TurnUsage(
            uncachedInputTokens = 1_500,
            cacheReadTokens = 4_500,
            cacheWriteTokens = null,
            outputTokens = 600,
            thinkingTokens = null,
            stepCount = 2
        )
        val sess = SessionUsage(
            uncachedInputTokens = 5_000,
            cacheReadTokens = 15_000,
            cacheWriteTokens = null,
            outputTokens = 2_400,
            thinkingTokens = 800,
            turnCount = 3,
            stepCount = 7,
            cacheHitRatio = 0.75,
            byModel = listOf(
                ModelUsageSubtotal(
                    model = "gemini-2.5-pro",
                    uncachedInputTokens = 5_000,
                    cacheReadTokens = 15_000,
                    outputTokens = 2_400,
                    thinkingTokens = 800
                )
            ),
            turns = listOf(turn)
        )

        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.UsageUpdated(
                seq = 10,
                contextWindow = ctx,
                turnUsage = turn,
                sessionUsage = sess,
                source = "transcript_reconciled"
            )
        )
        assertEquals(12_000L, st.contextWindow?.usedTokens)
        assertEquals(1_500L, st.turnUsage?.uncachedInputTokens)
        assertEquals(6_600L, st.turnUsage?.reportedTotalTokens)
        assertEquals(0.75, st.turnUsage?.cacheHitRatio ?: 0.0, 1e-6)
        assertEquals(null, st.turnUsage?.cacheWriteTokens)
        assertEquals(null, st.turnUsage?.thinkingTokens)
        assertEquals(5_000L, st.sessionUsage?.uncachedInputTokens)
        assertEquals(7L, st.sessionUsage?.stepCount)
        assertEquals(23_200L, st.sessionUsage?.reportedTotalTokens)
        assertEquals(0.75, st.sessionUsage?.cacheHitRatio ?: 0.0, 1e-6)
        assertEquals(1, st.sessionUsage?.byModel?.size)
        assertEquals(1, st.sessionUsage?.turns?.size)
    }

    @Test
    fun markdownSpecialBlocksAndTodoChecklistEventsParseAndUpdateInPlace() {
        val md = """
            - [x] 已完成任务
            - [/] 进行中任务
            - [ ] 待处理任务
            - [-] 已跳过任务

            > [!WARNING]
            > 请先备份配置文件

            <details>
            <summary>查看日志片段</summary>
            正文内容
            </details>
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md)
        val tasks = blocks.filterIsInstance<MarkdownBlock.TaskList>().single()
        assertEquals(4, tasks.items.size)
        assertEquals(TaskItemStatus.DONE, tasks.items[0].status)
        assertEquals(TaskItemStatus.IN_PROGRESS, tasks.items[1].status)
        assertEquals(TaskItemStatus.PENDING, tasks.items[2].status)
        assertEquals(TaskItemStatus.CANCELLED, tasks.items[3].status)

        val callout = blocks.filterIsInstance<MarkdownBlock.Callout>().single()
        assertEquals(CalloutKind.WARNING, callout.kind)
        assertTrue(callout.body.contains("请先备份配置文件"))

        val details = blocks.filterIsInstance<MarkdownBlock.DetailsBlock>().single()
        assertEquals("查看日志片段", details.summary)
        assertEquals("正文内容", details.body)

        // Native update_steps TodoChecklistCard updates in-place within the same turn
        var st = AgydUiState(
            currentSessionId = "s1",
            activeTurn = ActiveTurnStatus(state = "running", sessionId = "s1"),
            timeline = listOf(ChatTimelineItem.UserParagraph("u1", "列出 todo"))
        )
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.TodoListUpdated(
                seq = 1,
                sessionId = "s1",
                callId = "tc-1",
                title = "任务清单",
                steps = listOf(TodoStepItem("步骤一", "in_progress"), TodoStepItem("步骤二", "pending"))
            )
        )
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.TodoListUpdated(
                seq = 2,
                sessionId = "s1",
                callId = "tc-2",
                title = "任务清单",
                steps = listOf(TodoStepItem("步骤一", "done"), TodoStepItem("步骤二", "in_progress"))
            )
        )
        val cards = st.timeline.filterIsInstance<ChatTimelineItem.TodoChecklistCard>()
        assertEquals(1, cards.size)
        assertEquals("done", cards.single().steps[0].status)
        assertEquals("in_progress", cards.single().steps[1].status)
    }

    @Test
    fun usageAndTurnStatusAreIsolatedPerSessionAndNeverWipeNewSessionTimeline() {
        val turnA = TurnUsage(turnIndex = 1, model = "gemini-4-neon-high", uncachedInputTokens = 10_000, cacheReadTokens = 20_000, outputTokens = 1_500, stepCount = 3)
        val sessA = SessionUsage(uncachedInputTokens = 10_000, cacheReadTokens = 20_000, outputTokens = 1_500, turnCount = 1, stepCount = 3, turns = listOf(turnA))
        val turnB = TurnUsage(turnIndex = 1, model = "claude-opus-5-5-high", uncachedInputTokens = 5_000, cacheReadTokens = 40_000, outputTokens = 800, stepCount = 2)
        val sessB = SessionUsage(uncachedInputTokens = 5_000, cacheReadTokens = 40_000, outputTokens = 800, turnCount = 1, stepCount = 2, turns = listOf(turnB))

        // 1. User is viewing session A; background usage_update for session B must NOT overwrite A's active usage.
        var st = AgydUiState(
            currentSessionId = "sess-A",
            contextWindow = ContextWindowUsage(usedTokens = 48_000, maxTokens = 1_048_576, fillRatio = 0.045),
            turnUsage = turnA,
            sessionUsage = sessA,
            sessionTimelines = mapOf("sess-A" to listOf(ChatTimelineItem.UserParagraph("uA", "hello A")))
        )
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.UsageUpdated(
                seq = 20,
                contextWindow = ContextWindowUsage(usedTokens = 13_000, maxTokens = 1_048_576, fillRatio = 0.012),
                turnUsage = turnB,
                sessionUsage = sessB,
                source = "transcript_reconciled",
                sessionId = "sess-B"
            )
        )
        assertEquals(48_000L, st.contextWindow?.usedTokens)
        assertEquals(10_000L, st.sessionUsage?.uncachedInputTokens)
        assertEquals(13_000L, st.sessionContextWindows["sess-B"]?.usedTokens)
        assertEquals(5_000L, st.sessionUsages["sess-B"]?.uncachedInputTokens)

        // 2. Background TurnStatusUpdated must NOT hijack an empty NewSession or wipe sess-A's cached timeline.
        var newSessState = AgydUiState(
            currentSessionId = null,
            timeline = emptyList(),
            sessionTimelines = mapOf("sess-A" to listOf(ChatTimelineItem.UserParagraph("uA", "hello A")))
        )
        newSessState = AgydReducer.reduceDaemonEvent(
            newSessState,
            DaemonEvent.TurnStatusUpdated(
                seq = 21,
                activeTurn = ActiveTurnStatus(state = "running", sessionId = "sess-A")
            )
        )
        assertEquals(null, newSessState.currentSessionId)
        assertTrue(newSessState.timeline.isEmpty())
        assertEquals(1, newSessState.sessionTimelines["sess-A"]?.size)

        // 3. When user sends a prompt in a brand-new session (currentSessionId == null && timeline has UserParagraph),
        //    TurnStatusUpdated binds the new session ID and keeps the UserParagraph intact.
        var freshPromptState = AgydUiState(
            currentSessionId = null,
            timeline = listOf(ChatTimelineItem.UserParagraph("uNew", "分析屏幕"))
        )
        freshPromptState = AgydReducer.reduceDaemonEvent(
            freshPromptState,
            DaemonEvent.TurnStatusUpdated(
                seq = 22,
                activeTurn = ActiveTurnStatus(state = "running", sessionId = "sess-NEW")
            )
        )
        assertEquals("sess-NEW", freshPromptState.currentSessionId)
        assertEquals(1, freshPromptState.timeline.count { it is ChatTimelineItem.UserParagraph })
        assertEquals(1, freshPromptState.sessionTimelines["sess-NEW"]?.count { it is ChatTimelineItem.UserParagraph })
    }

    @Test
    fun buildDisplayTimelineEntriesEmitsTurnUsageFooterForSingleTurnAndHeadlessTimelines() {
        val turn1 = TurnUsage(
            turnIndex = 1,
            model = "gemini-4-neon-high",
            uncachedInputTokens = 17_502,
            cacheReadTokens = 25_179,
            outputTokens = 2_353,
            stepCount = 4
        )
        val sessUsage = SessionUsage(
            uncachedInputTokens = 17_502,
            cacheReadTokens = 25_179,
            outputTokens = 2_353,
            turnCount = 1,
            stepCount = 4,
            cacheHitRatio = 0.59,
            turns = listOf(turn1)
        )

        // Case 1: Normal brand-new 1-turn conversation
        val normalTimeline = listOf(
            ChatTimelineItem.UserParagraph("u1", "截取当前屏幕"),
            ChatTimelineItem.ToolCard("t1", "c1", "screen_capture", "completed"),
            ChatTimelineItem.AssistantParagraph("a1", "界面包含 4 个区域。", isStreaming = false)
        )
        val normalEntries = buildDisplayTimelineEntries(
            timeline = normalTimeline,
            sessionUsage = sessUsage,
            latestTurnUsage = turn1,
            isTurnActive = false
        )
        val normalFooter = normalEntries.last() as DisplayTimelineEntry.TurnUsageFooter
        assertEquals(1, normalFooter.turnNumber)
        assertEquals(45_034L, normalFooter.usage.reportedTotalTokens)

        // Case 2: Headless timeline (no UserParagraph in memory, e.g. reattached mid-turn) still renders tail footer
        val headlessTimeline = listOf(
            ChatTimelineItem.ToolCard("t1", "c1", "screen_capture", "completed"),
            ChatTimelineItem.AssistantParagraph("a1", "界面包含 4 个区域。", isStreaming = false)
        )
        val headlessEntries = buildDisplayTimelineEntries(
            timeline = headlessTimeline,
            sessionUsage = sessUsage,
            latestTurnUsage = turn1,
            isTurnActive = false
        )
        val headlessFooter = headlessEntries.last() as DisplayTimelineEntry.TurnUsageFooter
        assertEquals(1, headlessFooter.turnNumber)
        assertEquals(45_034L, headlessFooter.usage.reportedTotalTokens)

        // Case 3: While turn is still active, tail footer stays hidden until turn finishes
        val activeEntries = buildDisplayTimelineEntries(
            timeline = normalTimeline,
            sessionUsage = sessUsage,
            latestTurnUsage = turn1,
            isTurnActive = true
        )
        assertTrue(activeEntries.none { it is DisplayTimelineEntry.TurnUsageFooter })
    }

    @Test
    fun composerSlashAndMentionTriggersParseAndReplaceCleanly() {
        val slash = detectComposerTrigger("/pl") as ComposerTrigger.Slash
        assertEquals(0, slash.startIndex)
        assertEquals("pl", slash.query)
        assertEquals("/plan ", applyComposerSuggestion("/pl", slash, "plan"))

        // Mid-sentence slash (e.g. file path) must NOT trigger slash command picker
        assertEquals(null, detectComposerTrigger("查看 /sdcard/Download"))

        // @ mention triggers anywhere after whitespace or at start
        val mention = detectComposerTrigger("请分析 @src/Main") as ComposerTrigger.Mention
        assertEquals(4, mention.startIndex)
        assertEquals("src/Main", mention.query)
        assertEquals("请分析 @src/MainActivity.kt ", applyComposerSuggestion("请分析 @src/Main", mention, "src/MainActivity.kt"))

        // AvailableCommandsUpdated updates state commands cleanly
        val st = AgydReducer.reduceDaemonEvent(
            AgydUiState(),
            DaemonEvent.AvailableCommandsUpdated(
                sessionId = "s1",
                commands = listOf(SlashCommandInfo("compact", "压缩上下文"))
            )
        )
        assertEquals(1, st.availableCommands.size)
        assertEquals("compact", st.availableCommands.single().name)
    }

    @Test
    fun sessionsGroupByWorkDirWithDefaultAndNullMergedAndActiveFirst() {
        val sessions = listOf(
            SessionSummary("s1", "默认 1", null),
            SessionSummary("s2", "默认 2", "/data/local/tmp/agyd/workspace/"),
            SessionSummary("s3", "下载目录会话", "/sdcard/Download"),
            SessionSummary("s4", "项目会话", "/data/local/tmp/agyd/projects")
        )
        val groups = groupSessionsByWorkDir(
            sessions = sessions,
            activeWorkDir = "/sdcard/Download"
        )
        assertEquals(3, groups.size)
        // Active workspace appears first
        assertEquals("/sdcard/Download", groups[0].groupKey)
        assertEquals("Download", groups[0].displayName)
        assertEquals(1, groups[0].sessions.size)

        // Default & null/blank workDir merged into one "默认工作区" group
        val defGroup = groups.first { it.groupKey == DEFAULT_WORK_DIR_GROUP_KEY }
        assertEquals("默认工作区", defGroup.displayName)
        assertEquals(2, defGroup.sessions.size)
        assertTrue(defGroup.isDefault)
    }

    @Test
    fun treeDocumentIdResolvesCommonAndroidStorageVolumes() {
        assertEquals("/storage/emulated/0", RootRuntimeManager.resolveTreeDocumentIdToPath("primary:"))
        assertEquals(
            "/storage/emulated/0/Download/agyd-proj",
            RootRuntimeManager.resolveTreeDocumentIdToPath("primary:Download/agyd-proj")
        )
        assertEquals(
            "/storage/emulated/0/Documents/notes",
            RootRuntimeManager.resolveTreeDocumentIdToPath("home:notes")
        )
        assertEquals(
            "/data/local/tmp/agyd/workspace",
            RootRuntimeManager.resolveTreeDocumentIdToPath("raw:/data/local/tmp/agyd/workspace")
        )
        assertEquals(
            "/storage/1A2B-3C4D/code",
            RootRuntimeManager.resolveTreeDocumentIdToPath("1A2B-3C4D:code")
        )
    }

    @Test
    fun backgroundModelProbePopulatesCatalogWithoutPollutingEmptyScreenOrPreferredModel() {
        var st = AgydUiState(
            currentSessionId = null,
            backgroundModelProbeSessionId = "probe-sess-1",
            sessionConfig = SessionConfigState(
                currentModelValue = "claude-opus-4-6",
                currentModelName = "claude-opus-4-6",
                currentThoughtLevel = "high"
            )
        )

        // Replay events from the background probe stay strictly isolated in sessionTimelines.
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.UserMessageReplay(1, "probe-sess-1", "old prompt"))
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.TextDelta(2, "probe-sess-1", "old reply"))
        assertTrue(st.timeline.isEmpty())
        assertEquals(null, st.currentSessionId)
        assertEquals(2, st.sessionTimelines["probe-sess-1"]?.size)

        // SessionConfigUpdated during background probe populates availableModels while preserving preferred model.
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.SessionConfigUpdated(
                config = SessionConfigState(
                    currentModelValue = "gemini-3-flash",
                    currentModelName = "Gemini 3 Flash",
                    availableModels = listOf(
                        ModelChoice("gemini-3-flash", "Gemini 3 Flash"),
                        ModelChoice("claude-opus-4-6", "Claude Opus 4.6")
                    ),
                    currentThoughtLevel = "low",
                    availableThoughtLevels = listOf(
                        ModelChoice("low", "Low"),
                        ModelChoice("high", "High")
                    )
                ),
                sessionId = null
            )
        )
        assertEquals(2, st.sessionConfig.availableModels.size)
        assertEquals(2, st.sessionConfig.availableThoughtLevels.size)
        assertEquals("claude-opus-4-6", st.sessionConfig.currentModelValue)
        assertEquals("Claude Opus 4.6", st.sessionConfig.currentModelName)
        assertEquals("high", st.sessionConfig.currentThoughtLevel)

        // SessionLoadCompleted clears the probe marker cleanly.
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.SessionLoadCompleted("probe-sess-1"))
        assertEquals(null, st.backgroundModelProbeSessionId)
        assertTrue(st.timeline.isEmpty())
    }

    @Test
    fun buildDisplayTimelineEntriesMarksOnlyTrailingActiveProcessGroupAsActive() {
        val activeSteps = listOf(
            ChatTimelineItem.UserParagraph("u1", "检查设置页"),
            ChatTimelineItem.ThinkingBlock("th1", "先读取文件", isThinking = false),
            ChatTimelineItem.ToolCard("t1", "c1", "read_file", "in_progress")
        )
        val runningEntries = buildDisplayTimelineEntries(
            timeline = activeSteps,
            isTurnActive = true
        )
        val activeGroup = runningEntries.last() as DisplayTimelineEntry.ProcessGroup
        assertTrue(activeGroup.isActiveGroup)
        assertEquals(2, activeGroup.items.size)

        // Once the final assistant reply arrives or the turn finishes, the process group auto-folds (isActiveGroup = false).
        val finishedEntries = buildDisplayTimelineEntries(
            timeline = activeSteps + ChatTimelineItem.AssistantParagraph("a1", "已检查完毕。", isStreaming = false),
            isTurnActive = false
        )
        val foldedGroup = finishedEntries.filterIsInstance<DisplayTimelineEntry.ProcessGroup>().single()
        assertFalse(foldedGroup.isActiveGroup)
    }

    @Test
    fun localWriteFileAcpToolCallPopulatesCreateMetadataAndLineCount() {
        var st = AgydUiState(
            currentSessionId = "s-write",
            activeTurn = ActiveTurnStatus(state = "running", sessionId = "s-write"),
            timeline = listOf(ChatTimelineItem.UserParagraph("u1", "新建 ExtensionsScreen.kt"))
        )
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 1,
                sessionId = "s-write",
                callId = "wf-1",
                title = "write_file",
                kind = "write",
                status = "completed",
                inputSummary = """{"Path":"d:/agyd/app/ExtensionsScreen.kt","ContentLineCount":240,"Content":"package demo\nfun ExtensionsScreen() {}"}""",
                outputSummary = "Created file.",
                locations = listOf("d:/agyd/app/ExtensionsScreen.kt")
            )
        )
        val card = st.timeline.filterIsInstance<ChatTimelineItem.ToolCard>().single()
        assertEquals("d:/agyd/app/ExtensionsScreen.kt", card.fileEditPath)
        assertTrue(card.fileEditIsCreate)
        assertEquals(240, card.fileEditAddedLines)
        assertEquals(0, card.fileEditRemovedLines)
        assertTrue(card.fileEditDiffLines.isNotEmpty())
    }

    @Test
    fun buildDisplayTimelineEntriesEmitsTurnFileChangesSummaryBeforeUsageFooter() {
        val turn1 = TurnUsage(
            turnIndex = 1,
            model = "gemini-4-neon-high",
            uncachedInputTokens = 1_000,
            cacheReadTokens = 5_000,
            outputTokens = 500,
            stepCount = 4
        )
        val timeline = listOf(
            ChatTimelineItem.UserParagraph("u1", "新建并接入扩展页"),
            ChatTimelineItem.ToolCard(
                id = "t-create",
                callId = "c1",
                toolName = "新建 ExtensionsScreen.kt",
                stage = "completed",
                fileEditPath = "d:/agyd/app/ui/screens/ExtensionsScreen.kt",
                fileEditIsCreate = true,
                fileEditAddedLines = 320,
                fileEditRemovedLines = 0
            ),
            ChatTimelineItem.ToolCard(
                id = "t-edit-1",
                callId = "c2",
                toolName = "编辑 ChatScreen.kt",
                stage = "completed",
                fileEditPath = "d:/agyd/app/ui/screens/ChatScreen.kt",
                fileEditIsCreate = false,
                fileEditAddedLines = 15,
                fileEditRemovedLines = 4
            ),
            ChatTimelineItem.ToolCard(
                id = "t-edit-2",
                callId = "c3",
                toolName = "编辑 ChatScreen.kt",
                stage = "completed",
                fileEditPath = "d:/agyd/app/ui/screens/ChatScreen.kt",
                fileEditIsCreate = false,
                fileEditAddedLines = 10,
                fileEditRemovedLines = 2
            ),
            ChatTimelineItem.AssistantParagraph("a1", "已完成新建和接入。", isStreaming = false)
        )

        val entries = buildDisplayTimelineEntries(
            timeline = timeline,
            latestTurnUsage = turn1,
            isTurnActive = false
        )
        // File edit cards stay visible directly (never swallowed into ProcessGroup)
        assertTrue(entries.none { it is DisplayTimelineEntry.ProcessGroup })
        val summaryIdx = entries.indexOfLast { it is DisplayTimelineEntry.TurnFileChangesSummary }
        val usageIdx = entries.indexOfLast { it is DisplayTimelineEntry.TurnUsageFooter }
        assertTrue(summaryIdx >= 0)
        assertTrue(usageIdx > summaryIdx)

        val summary = entries[summaryIdx] as DisplayTimelineEntry.TurnFileChangesSummary
        assertEquals(2, summary.files.size)
        assertEquals("ExtensionsScreen.kt", summary.files[0].fileName)
        assertTrue(summary.files[0].isCreate)
        assertEquals(320, summary.files[0].addedLines)
        assertEquals("ChatScreen.kt", summary.files[1].fileName)
        assertFalse(summary.files[1].isCreate)
        assertEquals(25, summary.files[1].addedLines)
        assertEquals(6, summary.files[1].removedLines)
        assertEquals(2, summary.files[1].editCount)

        // Even without usage metrics, TurnFileChangesSummary is still emitted at end of turn
        val noUsageEntries = buildDisplayTimelineEntries(
            timeline = timeline,
            sessionUsage = null,
            latestTurnUsage = null,
            isTurnActive = false
        )
        assertTrue(noUsageEntries.last() is DisplayTimelineEntry.TurnFileChangesSummary)
    }

    @Test
    fun shellRunCommandFileCreateAndModifyAreDetectedAsFileEditCards() {
        var st = AgydUiState(
            currentSessionId = "s-shell",
            activeTurn = ActiveTurnStatus(state = "running", sessionId = "s-shell"),
            timeline = listOf(ChatTimelineItem.UserParagraph("u1", "创建 numbers.txt"))
        )
        // Turn 4 style: seq 1 100 > /data/local/tmp/agyd/workspace/numbers.txt && wc -l ...
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 1,
                sessionId = "s-shell",
                callId = "sh-1",
                title = "Create numbers.txt with 1 to 100",
                kind = "execute",
                status = "completed",
                inputSummary = """{"CommandLine":"seq 1 100 > /data/local/tmp/agyd/workspace/numbers.txt && wc -l /data/local/tmp/agyd/workspace/numbers.txt","toolSummary":"Create numbers.txt with 1 to 100"}""",
                outputSummary = "Command exited with code 0.\n\nCommand output:\n100 /data/local/tmp/agyd/workspace/numbers.txt\n"
            )
        )
        // Turn 5 style: tac ... > ...tmp && mv ...tmp .../numbers.txt
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 2,
                sessionId = "s-shell",
                callId = "sh-2",
                title = "Reverse numbers in numbers.txt",
                kind = "execute",
                status = "completed",
                inputSummary = """{"CommandLine":"tac /data/local/tmp/agyd/workspace/numbers.txt > /data/local/tmp/agyd/workspace/numbers.txt.tmp && mv /data/local/tmp/agyd/workspace/numbers.txt.tmp /data/local/tmp/agyd/workspace/numbers.txt","toolSummary":"Reverse numbers in numbers.txt"}""",
                outputSummary = "Command exited with code 0."
            )
        )

        val cards = st.timeline.filterIsInstance<ChatTimelineItem.ToolCard>()
        assertEquals(2, cards.size)
        assertEquals("/data/local/tmp/agyd/workspace/numbers.txt", cards[0].fileEditPath)
        assertTrue(cards[0].fileEditIsCreate)
        assertEquals(100, cards[0].fileEditAddedLines)
        assertEquals("/data/local/tmp/agyd/workspace/numbers.txt", cards[1].fileEditPath)
        assertFalse(cards[1].fileEditIsCreate)
    }

    @Test
    fun assistantFileLinkMentionFallbackPopulatesTurnFileChangesSummary() {
        val timeline = listOf(
            ChatTimelineItem.UserParagraph("u1", "创建 numbers.txt"),
            ChatTimelineItem.ToolCard("t1", "c1", "run_command", "completed"),
            ChatTimelineItem.AssistantParagraph(
                id = "a1",
                text = "已创建文件 [numbers.txt](file:///data/local/tmp/agyd/workspace/numbers.txt)，其中包含 100 行。",
                isStreaming = false
            )
        )
        val entries = buildDisplayTimelineEntries(timeline = timeline, isTurnActive = false)
        val summary = entries.filterIsInstance<DisplayTimelineEntry.TurnFileChangesSummary>().single()
        assertEquals(1, summary.files.size)
        assertEquals("/data/local/tmp/agyd/workspace/numbers.txt", summary.files[0].path)
        assertEquals("numbers.txt", summary.files[0].fileName)
        assertTrue(summary.files[0].isCreate)
    }

    @Test
    fun remoteStepWindowMergesIncrementalTailAndPrependsOlderPagesWithoutDroppingSteps() {
        val initialBatch = RemoteStepsBatch(
            steps = listOf(
                RemoteMessageStep(125, "USER_INPUT", "DONE", RemoteStepRole.USER, "older question"),
                RemoteMessageStep(198, "PLANNER_RESPONSE", "RUNNING", RemoteStepRole.ASSISTANT, "partial...")
            ),
            pendingInteractions = emptyList(),
            windowStartIndex = 120,
            windowEndIndex = 200,
            rawCount = 80
        )
        val afterInit = AgydReducer.mergeRemoteStepWindow(
            existing = emptyMap(),
            batch = initialBatch,
            prevWindowStart = 0,
            prevWindowEnd = 0
        )
        assertEquals(120, afterInit.windowStartIndex)
        assertEquals(200, afterInit.windowEndIndex)
        assertEquals(listOf(125, 198), afterInit.stepsByIndex.keys.toList())

        // Incremental tail poll [197, 205) updates step 198 and appends 202 without losing 125
        val tailBatch = RemoteStepsBatch(
            steps = listOf(
                RemoteMessageStep(198, "PLANNER_RESPONSE", "DONE", RemoteStepRole.ASSISTANT, "final answer"),
                RemoteMessageStep(202, "USER_INPUT", "DONE", RemoteStepRole.USER, "follow-up")
            ),
            pendingInteractions = emptyList(),
            windowStartIndex = 197,
            windowEndIndex = 205,
            rawCount = 8
        )
        val afterTail = AgydReducer.mergeRemoteStepWindow(
            existing = afterInit.stepsByIndex,
            batch = tailBatch,
            prevWindowStart = afterInit.windowStartIndex,
            prevWindowEnd = afterInit.windowEndIndex
        )
        assertTrue(afterTail.changed)
        assertEquals(120, afterTail.windowStartIndex)
        assertEquals(205, afterTail.windowEndIndex)
        assertEquals("final answer", afterTail.stepsByIndex[198]?.text)
        assertEquals(listOf(125, 198, 202), afterTail.stepsByIndex.keys.toList())

        // Prepending older page [60, 120) lowers windowStartIndex to 60 and keeps tail intact
        val olderBatch = RemoteStepsBatch(
            steps = listOf(
                RemoteMessageStep(70, "USER_INPUT", "DONE", RemoteStepRole.USER, "very first msg")
            ),
            pendingInteractions = emptyList(),
            windowStartIndex = 60,
            windowEndIndex = 120,
            rawCount = 60
        )
        val afterOlder = AgydReducer.mergeRemoteStepWindow(
            existing = afterTail.stepsByIndex,
            batch = olderBatch,
            prevWindowStart = afterTail.windowStartIndex,
            prevWindowEnd = afterTail.windowEndIndex
        )
        assertEquals(60, afterOlder.windowStartIndex)
        assertEquals(205, afterOlder.windowEndIndex)
        assertEquals(listOf(70, 125, 198, 202), afterOlder.stepsByIndex.keys.toList())
    }

    @Test
    fun processGroupSummaryFormatsOfficialSevenFamilyGrammar() {
        val pureThink = formatProcessGroupSummary(
            thinkingBlocks = listOf(ChatTimelineItem.ThinkingBlock("th1", "abc", isThinking = false, durationMs = 3_500L)),
            toolCards = emptyList(),
            runningThinking = null,
            runningTool = null,
            hasFailedTool = false,
            hasWaitingTool = false,
            totalDurationMs = 3_500L,
            totalStepCount = 1
        )
        assertEquals("已思考 3.5s", pureThink)

        val readCards = listOf(
            ChatTimelineItem.ToolCard("t1", "c1", "read_file", "completed", kind = "read"),
            ChatTimelineItem.ToolCard("t2", "c2", "read_file", "completed", kind = "read"),
            ChatTimelineItem.ToolCard("t3", "c3", "read_file", "completed", kind = "read")
        )
        val singleFamily = formatProcessGroupSummary(
            thinkingBlocks = emptyList(),
            toolCards = readCards,
            runningThinking = null,
            runningTool = null,
            hasFailedTool = false,
            hasWaitingTool = false,
            totalDurationMs = 2_400L,
            totalStepCount = 3
        )
        assertEquals("读取文件等 3 项 · 2.4s", singleFamily)

        val mixedCards = listOf(
            ChatTimelineItem.ToolCard("t1", "c1", "read_file", "completed", kind = "read"),
            ChatTimelineItem.ToolCard("t2", "c2", "run_command", "failed", kind = "execute"),
            ChatTimelineItem.ToolCard("t3", "c3", "search_web", "completed", kind = "search")
        )
        val multiFamily = formatProcessGroupSummary(
            thinkingBlocks = emptyList(),
            toolCards = mixedCards,
            runningThinking = null,
            runningTool = null,
            hasFailedTool = true,
            hasWaitingTool = false,
            totalDurationMs = 5_000L,
            totalStepCount = 3
        )
        assertTrue(multiFamily.contains("读取文件"))
        assertTrue(multiFamily.contains("执行命令"))
        assertTrue(multiFamily.endsWith("· 含失败"))
    }

    @Test
    fun artifactKindAndPythonMultilineSyntaxHighlighterHandlePyAndMarkdown() {
        assertEquals(ArtifactPreviewKind.CODE, detectArtifactPreviewKind("/data/local/tmp/script.py:42"))
        assertEquals("PY", artifactKindShortBadge("/data/local/tmp/script.py:42"))
        assertEquals(ArtifactPreviewKind.MARKDOWN, detectArtifactPreviewKind("README.md#L10-L20"))
        assertEquals(ArtifactPreviewKind.HTML, detectArtifactPreviewKind("index.html"))
        assertEquals(ArtifactPreviewKind.IMAGE, detectArtifactPreviewKind("shot.png"))

        val pyLines = listOf(
            "@dataclass",
            "def greet(name: str) -> str:",
            "    \"\"\"Multi-line",
            "    docstring with def keyword inside\"\"\"",
            "    return f\"hello {name}\"  # comment"
        )
        val highlighted = highlightCodeLines(pyLines, "demo.py", isDark = true, searchQuery = "hello")
        assertEquals(5, highlighted.size)
        // Line 0: decorator @dataclass highlighted
        assertTrue(highlighted[0].spanStyles.isNotEmpty())
        // Line 3: inside triple-quoted docstring, styled as string/italic (not keyword)
        assertTrue(highlighted[3].spanStyles.isNotEmpty())
        // Line 4: keyword + f-string + comment + search highlight
        assertTrue(highlighted[4].spanStyles.size >= 3)
    }

    @Test
    fun remoteReadFileDecodesProto3Base64PythonContentAndPreservesPlainText() {
        val pySource = "#!/usr/bin/env python3\ndef main():\n    print(\"你好 agyd\")\n"
        val b64 = java.util.Base64.getEncoder().encodeToString(pySource.toByteArray(Charsets.UTF_8))
        val decoded = AntigravityRemoteClient.decodeRemoteFilePayload(rawContent = b64)
        assertFalse(decoded.isBinary)
        assertEquals(pySource, decoded.text)

        // Plain unencoded text (including 4-char word "pass") must remain untouched
        val plain = AntigravityRemoteClient.decodeRemoteFilePayload(rawContent = "pass")
        assertFalse(plain.isBinary)
        assertEquals("pass", plain.text)

        // Binary PNG bytes encoded as base64 must decode to image bytes
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00)
        val pngB64 = java.util.Base64.getEncoder().encodeToString(pngHeader)
        val imgRes = AntigravityRemoteClient.decodeRemoteFilePayload(rawContent = pngB64, isImage = true)
        assertTrue(imgRes.isBinary)
        assertEquals(pngHeader.size, imgRes.bytes?.size)
    }

    @Test
    fun localEditFilePreservesAddedAndRemovedLineCountsAcrossToolCallUpdates() {
        var st = AgydUiState(
            currentSessionId = "s-edit",
            activeTurn = ActiveTurnStatus(state = "running", sessionId = "s-edit"),
            timeline = listOf(ChatTimelineItem.UserParagraph("u1", "修改代码"))
        )
        // Initial tool_call with precomputed AddedLines/RemovedLines (simulating large truncated edit)
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 1,
                sessionId = "s-edit",
                callId = "ef-1",
                title = "edit_file",
                kind = "edit",
                status = "in_progress",
                inputSummary = """{"Path":"/data/local/tmp/agyd/workspace/app.py","AddedLines":18,"RemovedLines":5}""",
                locations = listOf("/data/local/tmp/agyd/workspace/app.py")
            )
        )
        // Completion update without repeating inputSummary must NOT wipe out +18/-5
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.AcpToolCall(
                seq = 2,
                sessionId = "s-edit",
                callId = "ef-1",
                title = "edit_file",
                kind = "edit",
                status = "completed",
                outputSummary = "Applied 2 edits."
            )
        )
        val card = st.timeline.filterIsInstance<ChatTimelineItem.ToolCard>().single()
        assertEquals("/data/local/tmp/agyd/workspace/app.py", card.fileEditPath)
        assertEquals(18, card.fileEditAddedLines)
        assertEquals(5, card.fileEditRemovedLines)
    }

    @Test
    fun remoteDiffParsersExtractAddedAndRemovedLinesFromUnifiedAndOldNewDiffs() {
        val unified = """
            --- a/src/demo.py
            +++ b/src/demo.py
            @@ -1,3 +1,4 @@
             def main():
            -    print("old")
            +    print("new1")
            +    print("new2")
        """.trimIndent()
        val out1 = mutableListOf<RemoteDiffLine>()
        val (a1, r1) = AntigravityRemoteClient.parseUnifiedDiffText(unified, out1)
        assertEquals(2, a1)
        assertEquals(1, r1)
        assertEquals(listOf("hunk", "context", "removed", "added", "added"), out1.map { it.kind })
        assertEquals("    print(\"old\")", out1[2].text)
        assertEquals("    print(\"new1\")", out1[3].text)

        val out2 = mutableListOf<RemoteDiffLine>()
        val (a2, r2) = AntigravityRemoteClient.computeLineDiff(
            oldText = "line1\noldA\noldB\nline4",
            newText = "line1\nnewA\nline4",
            outLines = out2
        )
        assertEquals(1, a2)
        assertEquals(2, r2)
        assertEquals(2, out2.count { it.kind == "removed" })
        assertEquals(1, out2.count { it.kind == "added" })

        val multiGit = """
            diff --git a/a.kt b/a.kt
            --- a/a.kt
            +++ b/a.kt
            @@ -1 +1 @@
            -val x = 1
            +val x = 2
            diff --git a/b.py b/b.py
            new file mode 100644
            --- /dev/null
            +++ b/b.py
            @@ -0,0 +1,2 @@
            +print("hi")
            +print("bye")
        """.trimIndent()
        val parsedFiles = AntigravityRemoteClient.parseMultiFileGitDiff(multiGit)
        assertEquals(2, parsedFiles.size)
        assertEquals("a.kt", parsedFiles[0].path)
        assertEquals(1, parsedFiles[0].addedLines)
        assertEquals(1, parsedFiles[0].removedLines)
        assertEquals("b.py", parsedFiles[1].path)
        assertTrue(parsedFiles[1].isCreate)
        assertEquals(2, parsedFiles[1].addedLines)
    }

    @Test
    fun consecutiveErrorNoticesGroupTogetherAndSummarizeCleanly() {
        val timeline = listOf(
            ChatTimelineItem.UserParagraph("u1", "继续"),
            ChatTimelineItem.SystemNotice("e1", "断线重连中（第 1/3 次）：upstream timeout", isError = true),
            ChatTimelineItem.SystemNotice("e2", "断线重连中（第 2/3 次）：{\"error\":{\"message\":\"connection reset\"}}", isError = true),
            ChatTimelineItem.AssistantParagraph("a1", "已恢复", isStreaming = false)
        )
        val entries = buildDisplayTimelineEntries(timeline = timeline, isTurnActive = false)
        val errGroups = entries.filterIsInstance<DisplayTimelineEntry.SystemNoticeGroup>()
        assertEquals(1, errGroups.size)
        assertEquals(2, errGroups.single().items.size)
        assertTrue(errGroups.single().isError)

        val (badge1, summary1) = summarizeSystemNotice("断线重连中（第 2/3 次）：upstream EOF\nstack line 2", isError = true)
        assertEquals("断线重连", badge1)
        assertTrue(summary1.contains("第 2/3 次"))
        assertFalse(summary1.contains("stack line 2"))

        val (badge2, summary2) = summarizeSystemNotice("""{"error":{"code":500,"message":"Internal upstream failure"}}""", isError = true)
        assertEquals("错误", badge2)
        assertEquals("Internal upstream failure", summary2)
    }

    @Test
    fun semVerComparisonAndSha256SumsParsingHandleReleaseUpdates() {
        assertTrue(RootRuntimeManager.isVersionNewer("v0.2.0", "0.1.0-debug"))
        assertTrue(RootRuntimeManager.isVersionNewer("1.5.30", "1.5.29"))
        assertFalse(RootRuntimeManager.isVersionNewer("v0.1.0", "0.1.0-debug"))
        assertFalse(RootRuntimeManager.isVersionNewer("1.5.25", "1.5.29"))
        assertTrue(RootRuntimeManager.isVersionNewer("1.5.29", null))
        assertTrue(RootRuntimeManager.isVersionNewer("v0.1.0-ci.1", "0.1.0-debug"))
        assertTrue(RootRuntimeManager.isVersionNewer("v0.1.0-ci.2", "v0.1.0-ci.1"))
        assertTrue(RootRuntimeManager.isVersionNewer("v0.1.0", "v0.1.0-ci.2"))
        assertFalse(RootRuntimeManager.isVersionNewer("v0.1.0-ci.1", "v0.1.0"))

        val sums = """
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  agyd-v0.2.0-aarch64-linux-musl
            bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb *agyd-v0.2.0-arm64-v8a.apk
        """.trimIndent()
        assertEquals(
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            RootRuntimeManager.parseSha256Sums(sums, "agyd-v0.2.0-arm64-v8a.apk")
        )
        assertEquals(null, RootRuntimeManager.parseSha256Sums(sums, "other.apk"))

        // Official Android Bionic agy trusted URL check
        assertTrue(
            RootRuntimeManager.isTrustedOfficialAgyUrl(
                "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.4-4620199824064512/android-arm/cli_android_arm64.tar.gz"
            )
        )
        assertFalse(
            RootRuntimeManager.isTrustedOfficialAgyUrl(
                "https://github.com/google-antigravity/antigravity-cli/releases/download/1.6.4/agy_cli_linux_arm64.tar.gz"
            )
        )
        assertFalse(RootRuntimeManager.isTrustedOfficialAgyUrl("https://evil.example.com/agy.tar.gz"))

        // Official agy 1.6.x+ asset name selection (dropped _musl suffix)
        assertEquals(
            "agy_cli_linux_arm64.tar.gz",
            RootRuntimeManager.selectOfficialLinuxArm64AssetName(
                listOf("agy_cli_linux_x64.tar.gz", "agy_cli_linux_arm64.tar.gz", "agy_cli_mac_arm64.tar.gz")
            )
        )
        assertEquals(
            "agy_cli_linux_arm64_musl.tar.gz",
            RootRuntimeManager.selectOfficialLinuxArm64AssetName(
                listOf("agy_cli_linux_arm64.tar.gz", "agy_cli_linux_arm64_musl.tar.gz")
            )
        )
    }

    @Test
    fun remoteQuotaPoolConsolidationCollapsesSharedModelsIntoPoolBars() {
        val reset5h = "2026-12-24T23:00:00Z"
        val resetWeekly = "2026-12-30T10:00:00Z"
        val raw = listOf(
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Gemini 模型",
                baseName = "Gemini 4 Neon",
                bucket = AccountQuotaBucket("neon", "Gemini 4 Neon", "5h", 0.80, reset5h)
            ),
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Gemini 模型",
                baseName = "Gemini 4 Helium",
                bucket = AccountQuotaBucket("helium", "Gemini 4 Helium", "5h", 0.80, reset5h)
            ),
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Gemini 模型",
                baseName = "Gemini 4 Carbon",
                bucket = AccountQuotaBucket("carbon", "Gemini 4 Carbon", "5h", 0.80, reset5h)
            ),
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Gemini 模型",
                baseName = "Gemini 4 Helium",
                bucket = AccountQuotaBucket("helium-w", "每周额度", "weekly", 0.65, resetWeekly)
            ),
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Gemini 模型",
                baseName = "Gemini 4 Neon",
                bucket = AccountQuotaBucket("neon-w", "每周额度", "weekly", 0.65, resetWeekly)
            ),
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Claude & GPT 模型",
                baseName = "Claude Opus 4.6",
                bucket = AccountQuotaBucket("opus", "Claude Opus 4.6", "5h", 1.0, reset5h)
            ),
            AntigravityRemoteClient.RawQuotaPoolEntry(
                poolFamily = "Claude & GPT 模型",
                baseName = "Claude Sonnet 4.6",
                bucket = AccountQuotaBucket("sonnet", "Claude Sonnet 4.6", "5h", 1.0, reset5h)
            )
        )
        val groups = AntigravityRemoteClient.consolidateModelQuotaPools(raw)
        assertEquals(2, groups.size)
        val gemini = groups[0]
        assertEquals("Gemini 模型", gemini.name)
        assertTrue(gemini.description.orEmpty().contains("Gemini 4 Helium"))
        assertTrue(gemini.description.orEmpty().contains("Gemini 4 Neon"))
        // Should be ONLY 2 bars (5h + weekly), NOT 5 individual model bars!
        assertEquals(2, gemini.buckets.size)
        assertEquals("5h", gemini.buckets[0].window)
        assertEquals("weekly", gemini.buckets[1].window)

        val thirdParty = groups[1]
        assertEquals("Claude & GPT 模型", thirdParty.name)
        assertEquals(1, thirdParty.buckets.size)
    }

    @Test
    fun retrieveUserQuotaSummaryResponseWrapperAndRemoteMediaJsonParseCorrectly() {
        val respJsonStr = """
            {
              "response": {
                "groups": [
                  {
                    "displayName": "Gemini models",
                    "description": "Models within this group: Gemini 4 Neon, Gemini 4 Helium",
                    "buckets": [
                      {
                        "bucketId": "gemini_5h",
                        "displayName": "5-hour limit",
                        "window": "5h",
                        "remainingFraction": 0.72,
                        "resetTime": "2026-12-25T03:00:00Z"
                      },
                      {
                        "bucketId": "gemini_weekly",
                        "displayName": "Weekly limit",
                        "window": "weekly",
                        "remainingFraction": 0.55,
                        "resetTime": "2026-12-30T10:00:00Z"
                      }
                    ]
                  },
                  {
                    "displayName": "Claude & 3P models",
                    "buckets": [
                      {
                        "bucketId": "claude_5h",
                        "window": "5h",
                        "remainingFraction": 0.0,
                        "disabled": true,
                        "resetTime": "1970-01-01T00:00:00Z"
                      }
                    ]
                  }
                ],
                "description": "Official remote quota summary"
              },
              "overageInfo": { "enabled": false }
            }
        """.trimIndent()
        val parsed = AntigravityRemoteClient.parseOfficialQuotaSummaryJsonString(respJsonStr)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.groups.size)
        val gemini = parsed.groups[0]
        assertEquals("Gemini 模型", gemini.name)
        assertEquals(2, gemini.buckets.size)
        assertEquals("5h", gemini.buckets[0].window)
        assertEquals(0.72, gemini.buckets[0].remainingFraction, 0.001)
        assertEquals("weekly", gemini.buckets[1].window)
        assertEquals(0.55, gemini.buckets[1].remainingFraction, 0.001)
        val claude = parsed.groups[1]
        assertEquals("Claude & GPT 模型", claude.name)
        assertTrue(claude.buckets[0].disabled)
        assertEquals(null, claude.buckets[0].resetTimeIso)

        val wrappedStr = """{"summary": $respJsonStr}"""
        val parsedWrapped = AntigravityRemoteClient.parseOfficialQuotaSummaryJsonString(wrappedStr)
        assertNotNull(parsedWrapped)
        assertEquals(2, parsedWrapped!!.groups.size)

        val media = io.github.comicfly.agyd.data.remote.RemoteMediaAttachment(
            displayName = "report.pdf",
            mimeType = "application/pdf",
            bytes = "PDFDATA".toByteArray(),
            thumbnailBytes = null
        )
        val withUri = AntigravityRemoteClient.buildMediaPayloadMap(media, uploadedUri = "file:///tmp/report.pdf")
        assertEquals("application/pdf", withUri["mimeType"])
        assertEquals("report.pdf", withUri["description"])
        assertEquals("report", withUri["displayName"])
        assertEquals("file:///tmp/report.pdf", withUri["uri"])
        assertFalse(withUri.containsKey("inlineData"))

        val withInline = AntigravityRemoteClient.buildMediaPayloadMap(media, uploadedUri = null)
        assertFalse(withInline.containsKey("uri"))
        assertEquals("UERGREFUQQ==", withInline["inlineData"])
    }

    @Test
    fun contextWindowTokenBreakdownParsesGroupsAndChildren() {
        val cwMetaJson = """
            {
              "estimatedTokensUsed": 160000,
              "maxContextTokens": 1000000,
              "tokenBreakdown": {
                "totalTokens": 160000,
                "groups": [
                  {
                    "name": "Chat Messages",
                    "type": "TOKEN_TYPE_CHAT_MESSAGES",
                    "numTokens": 120000
                  },
                  {
                    "name": "System Prompt",
                    "type": "TOKEN_TYPE_SYSTEM_PROMPT",
                    "numTokens": 18000
                  },
                  {
                    "name": "MCP Tools",
                    "type": 4,
                    "numTokens": 14000,
                    "children": [
                      {"name": "github", "numTokens": 9000},
                      {"name": "playwright", "numTokens": 5000}
                    ]
                  },
                  {
                    "name": "Rules",
                    "type": "TOKEN_TYPE_RULES",
                    "numTokens": 8000,
                    "children": [
                      {"name": "AGENTS.md", "numTokens": 8000}
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val (groups, total) = AntigravityRemoteClient.parseTokenBreakdownJsonString(cwMetaJson)
        assertEquals(160000L, total)
        assertEquals(4, groups.size)
        assertEquals("CHAT_MESSAGES", groups[0].type)
        assertEquals("对话消息", groups[0].name)
        assertEquals(120000L, groups[0].numTokens)
        val mcp = groups.first { it.type == "MCP_TOOLS" }
        assertEquals("MCP 工具", mcp.name)
        assertEquals(2, mcp.children.size)
        assertEquals("github", mcp.children[0].name)
        assertEquals(9000L, mcp.children[0].numTokens)

        // Also test GetTokenBaseResponse merging tokenBase + customizationTokenBase
        val tokenBaseJson = """
            {
              "tokenBase": {
                "totalTokens": 25000,
                "groups": [
                  {"name": "System", "type": "TOKEN_TYPE_SYSTEM_PROMPT", "numTokens": 15000},
                  {"name": "Built-in Tools", "type": "TOKEN_TYPE_TOOLS", "numTokens": 10000}
                ]
              },
              "customizationTokenBase": {
                "groups": [
                  {"name": "Skills", "type": "TOKEN_TYPE_SKILLS", "numTokens": 4500}
                ]
              }
            }
        """.trimIndent()
        val (baseGroups, _) = AntigravityRemoteClient.parseTokenBreakdownJsonString(tokenBaseJson)
        assertEquals(3, baseGroups.size)
        assertEquals("系统提示词", baseGroups[0].name)
        assertEquals("内置工具", baseGroups[1].name)
        assertEquals("技能", baseGroups[2].name)
    }

    @Test
    fun usageUpdatedPreservesTokenGroupsAndGuardsCompactedCachedTokens() {
        val initial = AgydUiState(
            currentSessionId = "s-local",
            contextWindow = ContextWindowUsage(
                usedTokens = 434_449L,
                maxTokens = 1_048_576L,
                fillRatio = 434_449.0 / 1_048_576.0,
                cachedTokens = 429_286L,
                tokenGroups = listOf(
                    ContextTokenGroup(type = "CHAT_MESSAGES", name = "对话消息", numTokens = 400_000L)
                ),
                breakdownTotalTokens = 434_449L
            )
        )

        // Subsequent live usage_update without tokenGroups keeps previous groups when window grows.
        val grown = AgydReducer.reduceDaemonEvent(
            initial,
            DaemonEvent.UsageUpdated(
                seq = 10L,
                contextWindow = ContextWindowUsage(
                    usedTokens = 440_000L,
                    maxTokens = 1_048_576L,
                    fillRatio = 440_000.0 / 1_048_576.0
                ),
                source = "acp_live",
                sessionId = "s-local"
            )
        )
        assertEquals(440_000L, grown.contextWindow?.usedTokens)
        assertEquals(429_286L, grown.contextWindow?.cachedTokens)
        assertEquals(1, grown.contextWindow?.tokenGroups?.size)

        // Compaction shrinks window below previous cachedTokens -> stale cachedTokens must clear.
        val compacted = AgydReducer.reduceDaemonEvent(
            grown,
            DaemonEvent.UsageUpdated(
                seq = 11L,
                contextWindow = ContextWindowUsage(
                    usedTokens = 120_000L,
                    maxTokens = 1_048_576L,
                    fillRatio = 120_000.0 / 1_048_576.0
                ),
                source = "acp_live",
                sessionId = "s-local"
            )
        )
        assertEquals(120_000L, compacted.contextWindow?.usedTokens)
        assertNull(compacted.contextWindow?.cachedTokens)
    }

    @Test
    fun appUpdaterSelectsMatchingApkForReleaseAndDebugPackages() {
        val assets = listOf(
            "SHA256SUMS.txt",
            "agyd-v1.0.1-aarch64-linux-musl",
            "agyd-v1.0.1-arm64-v8a-debug.apk",
            "agyd-v1.0.1-arm64-v8a.apk"
        )
        assertEquals(
            "agyd-v1.0.1-arm64-v8a.apk",
            RootRuntimeManager.selectMatchingApkAssetName(assets, isDebugPackage = false)
        )
        assertEquals(
            "agyd-v1.0.1-arm64-v8a-debug.apk",
            RootRuntimeManager.selectMatchingApkAssetName(assets, isDebugPackage = true)
        )
        // Legacy CI-only release fallback
        val legacyCi = listOf("agyd-v0.1.0-ci.1-arm64-v8a-ci.apk", "SHA256SUMS.txt")
        assertEquals(
            "agyd-v0.1.0-ci.1-arm64-v8a-ci.apk",
            RootRuntimeManager.selectMatchingApkAssetName(legacyCi, isDebugPackage = true)
        )
    }

    @Test
    fun liveNotificationTrackerAnchorsStartTimeAndExtractsRichExpandedDetails() {
        val tracker = LiveNotificationTracker()
        val base = AgydUiState(
            currentSessionId = "s-1",
            activeTurn = ActiveTurnStatus(
                state = "running",
                sessionId = "s-1",
                turnId = "t-1",
                startedAtMs = null,
                stepCount = 3L
            ),
            modelPhase = ModelActivityPhase.THINKING,
            sessionConfig = SessionConfigState(currentModelName = "Gemini 4 Neon"),
            timeline = listOf(
                ChatTimelineItem.UserParagraph(id = "u1", text = "优化实时通知"),
                ChatTimelineItem.ToolCard(
                    id = "edit-1",
                    callId = "c-edit-1",
                    toolName = "edit_file",
                    stage = "completed",
                    title = "edit_file",
                    kind = "edit",
                    fileEditPath = "d:\\agyd\\app\\runtime\\LiveStatusNotificationManager.kt",
                    fileEditAddedLines = 42,
                    fileEditRemovedLines = 18
                ),
                ChatTimelineItem.ThinkingBlock(
                    id = "th-1",
                    text = "## 分析\n- 移除难看的进度条\n**展开后显示思考预览与编辑文件名**",
                    isThinking = true
                )
            )
        )

        val first = tracker.project(base, isAppInForeground = true, nowMs = 10_000L)
            as LiveNotificationModel.Running
        assertEquals(ControlMode.LOCAL, first.mode)
        assertEquals(LiveProgressStage.THINKING, first.stage)
        assertEquals(10_000L, first.startedAtMs)
        assertTrue(first.chipText.length <= 6)
        assertTrue(first.expandedText.contains("展开后显示思考预览与编辑文件名"))
        assertFalse(first.expandedText.contains("**"))
        assertTrue(first.expandedText.contains("LiveStatusNotificationManager.kt"))

        // Streaming thinking update 500ms later MUST preserve anchored startedAtMs while refreshing preview.
        val streamed = base.copy(
            timeline = base.timeline.dropLast(1) + ChatTimelineItem.ThinkingBlock(
                id = "th-1",
                text = "正在检查命令小标题和文件编辑详情展示",
                isThinking = true
            )
        )
        val second = tracker.project(streamed, isAppInForeground = true, nowMs = 10_500L)
            as LiveNotificationModel.Running
        assertEquals(10_000L, second.startedAtMs)
        assertTrue(second.expandedText.contains("正在检查命令小标题"))

        // Active file edit tool card shows filename + diff stats cleanly.
        val editing = base.copy(
            modelPhase = ModelActivityPhase.TOOL_CALLING,
            timeline = listOf(
                ChatTimelineItem.UserParagraph(id = "u1", text = "优化实时通知"),
                ChatTimelineItem.ToolCard(
                    id = "edit-2",
                    callId = "c-edit-2",
                    toolName = "edit_file",
                    stage = "running",
                    title = "edit_file",
                    kind = "edit",
                    fileEditPath = "/workspace/app/SettingsScreen.kt",
                    fileEditAddedLines = 12,
                    fileEditRemovedLines = 4
                )
            )
        )
        val editModel = tracker.project(editing, isAppInForeground = true, nowMs = 11_000L)
            as LiveNotificationModel.Running
        assertEquals(LiveProgressStage.FILE_EDITING, editModel.stage)
        assertEquals("编辑文件 · SettingsScreen.kt", editModel.title)
        assertEquals("编辑中", editModel.chipText)
        assertTrue(editModel.expandedText.contains("SettingsScreen.kt (+12 / -4)"))
        assertTrue(editModel.detailLines.any { it.addedLines == 12 && it.removedLines == 4 })

        // Finishing in foreground must NOT emit a completion alert.
        val finishedFg = tracker.project(
            streamed.copy(activeTurn = ActiveTurnStatus(), modelPhase = ModelActivityPhase.IDLE),
            isAppInForeground = true,
            nowMs = 12_000L
        )
        assertEquals(LiveNotificationModel.Idle, finishedFg)
    }

    @Test
    fun liveNotificationTrackerCoversRemoteModeCommandSubtitlesApprovalsAndCompletion() {
        val tracker = LiveNotificationTracker()
        val remoteState = AgydUiState(
            controlMode = ControlMode.REMOTE,
            remoteHasCredentials = true,
            remoteInstances = listOf(
                RemoteInstance(
                    uuid = "host-1",
                    name = "COMICFLY",
                    version = "1.23.2",
                    statusCode = 1,
                    isOnline = true,
                    lastUpdatedSec = 100L
                )
            ),
            remoteSelectedInstanceUuid = "host-1",
            remoteSelectedCascadeId = "casc-1",
            remoteSessions = listOf(
                RemoteSession(
                    cascadeId = "casc-1",
                    title = "重构通知系统",
                    stepCount = 12,
                    status = "CASCADE_RUN_STATUS_RUNNING",
                    workspaceUri = "file:///d:/agyd",
                    lastModifiedTime = "2026-12-25T15:00:00Z"
                )
            ),
            remoteTimeline = listOf(
                ChatTimelineItem.UserParagraph(id = "ru-1", text = "修改通知并测试"),
                ChatTimelineItem.ToolCard(
                    id = "tc-edit",
                    callId = "c-edit",
                    toolName = "edit_file",
                    stage = "completed",
                    title = "edit_file",
                    kind = "edit",
                    fileEditPath = "d:\\agyd\\app\\LiveNotificationState.kt"
                ),
                ChatTimelineItem.ToolCard(
                    id = "tc-1",
                    callId = "c-1",
                    toolName = "run_command",
                    stage = "running",
                    title = "运行单元测试与构建",
                    kind = "execute",
                    outputText = "./gradlew :app:testDebugUnitTest --no-daemon"
                )
            ),
            remoteBackgroundTasks = listOf(
                RemoteBackgroundTask(taskId = "bg-1", label = "Gradle Build")
            )
        )

        val running = tracker.project(remoteState, isAppInForeground = false, nowMs = 20_000L)
            as LiveNotificationModel.Running
        assertEquals(ControlMode.REMOTE, running.mode)
        assertEquals(LiveProgressStage.TOOL_CALLING, running.stage)
        assertEquals("远程 · COMICFLY", running.subText)
        assertEquals("执行命令 · 运行单元测试与构建", running.title)
        assertTrue(running.expandedText.contains("./gradlew :app:testDebugUnitTest --no-daemon"))
        assertTrue(running.expandedText.contains("LiveNotificationState.kt"))

        // Suspended / background waiting task must display as WAITING ("等待中"), NOT TOOL_CALLING ("执行中").
        val waitingState = remoteState.copy(
            remoteTimeline = listOf(
                ChatTimelineItem.UserParagraph(id = "ru-1", text = "修改通知并测试"),
                ChatTimelineItem.ToolCard(
                    id = "tc-edit",
                    callId = "c-edit",
                    toolName = "edit_file",
                    stage = "completed",
                    title = "edit_file",
                    kind = "edit",
                    fileEditPath = "d:\\agyd\\app\\LiveNotificationState.kt"
                ),
                ChatTimelineItem.ToolCard(
                    id = "tc-bg",
                    callId = "c-bg",
                    toolName = "run_command",
                    stage = "completed",
                    title = "Gradle Build",
                    kind = "execute",
                    outputText = "Tool is running as a background task with task id: task-1"
                )
            ),
            remoteBackgroundTasks = listOf(
                RemoteBackgroundTask(taskId = "task-1", label = "Gradle Build")
            )
        )
        val waitingModel = tracker.project(waitingState, isAppInForeground = false, nowMs = 20_500L)
            as LiveNotificationModel.Running
        assertEquals(LiveProgressStage.WAITING, waitingModel.stage)
        assertEquals("等待中", waitingModel.chipText)
        assertTrue(waitingModel.title.startsWith("等待中"))
        assertTrue(waitingModel.expandedText.contains("Gradle Build"))

        // Pending approval syncs exact in-app options and includes command detail.
        val withApproval = remoteState.copy(
            remotePendingApprovals = listOf(
                ApprovalPayload(
                    approvalId = "remote:casc-1:5",
                    toolName = "run_command",
                    riskCategory = "shell",
                    riskLevel = "high",
                    summary = "安装测试包到手机",
                    argv = listOf("adb", "install", "-r", "app-coexist.apk"),
                    options = listOf(
                        ApprovalOption("opt-allow", "Allow once", kind = "allow_once"),
                        ApprovalOption("opt-session", "Allow for session", kind = "allow_session"),
                        ApprovalOption("opt-reject", "Reject", kind = "reject_once")
                    ),
                    isQuestion = false
                )
            )
        )
        val approvalModel = tracker.project(withApproval, isAppInForeground = false, nowMs = 21_000L)
            as LiveNotificationModel.Approval
        assertFalse(approvalModel.isQuestion)
        assertEquals("待批准", approvalModel.chipText)
        assertEquals("opt-reject", approvalModel.rejectOptionId)
        assertEquals(listOf("允许一次", "本会话允许", "拒绝"), approvalModel.choices.map { it.label })
        assertTrue(approvalModel.expandedText.contains("adb install -r app-coexist.apk"))

        // Returning to idle while backgrounded emits Completed summary including edited files & reply preview.
        val doneState = remoteState.copy(
            remoteSessions = listOf(
                remoteState.remoteSessions.first().copy(status = "CASCADE_RUN_STATUS_IDLE")
            ),
            remoteTimeline = remoteState.remoteTimeline + ChatTimelineItem.AssistantParagraph(
                id = "ra-1",
                text = "已完成实时通知展开详情改造并安装验证。"
            ),
            remoteBackgroundTasks = emptyList(),
            remotePendingApprovals = emptyList()
        )
        val completed = tracker.project(doneState, isAppInForeground = false, nowMs = 25_000L)
            as LiveNotificationModel.Completed
        assertFalse(completed.isError)
        assertEquals("任务已完成", completed.title)
        assertEquals("远程 · COMICFLY", completed.subText)
        assertTrue(completed.expandedText.contains("已完成实时通知展开详情改造"))
        assertTrue(completed.expandedText.contains("LiveNotificationState.kt"))

        // Subsequent idle poll stays Idle (completion is one-shot).
        assertEquals(
            LiveNotificationModel.Idle,
            tracker.project(doneState, isAppInForeground = false, nowMs = 26_000L)
        )
    }

    @Test
    fun liveNotificationDisabledAndKeepAliveSummaryHaveCleanCopy() {
        val tracker = LiveNotificationTracker()
        val disabledState = AgydUiState(
            preferences = AgydUiState().preferences.copy(liveNotificationEnabled = false),
            activeTurn = ActiveTurnStatus(state = "running", sessionId = "s-1")
        )
        assertEquals(
            LiveNotificationModel.Idle,
            tracker.project(disabledState, isAppInForeground = false, nowMs = 1_000L)
        )

        // Verify all stages keep compact shortCriticalText suitable for Android 16 status pills.
        LiveProgressStage.entries.forEach { stage ->
            assertTrue(stage.chipText.length <= 6)
        }

        val keepAliveText = formatKeepAliveSummary(
            AgydUiState(connectionState = DaemonConnectionState.CONNECTED)
        )
        assertFalse(keepAliveText.contains("Root"))
        assertFalse(keepAliveText.contains("守护"))

        val capsA16 = LiveNotificationCapabilities(
            sdkInt = 36,
            notificationsEnabled = true,
            postNotificationsGranted = true,
            android16Supported = true,
            canPostPromotedNotifications = true
        )
        assertTrue(capsA16.statusSummary().contains("Android 16"))
    }

    @Test
    fun askQuestionParsingAndTurnEndToolFinalizationWorkCleanly() {
        val raw = """{"questions":[{"is_multi_select":false,"options":["(Recommended) 标准模式","紧凑模式"],"question":"请选择你希望测试的界面模式?"},{"is_multi_select":true,"options":["(Recommended) 单选交互","多选交互"],"question":"你想验证哪些功能?"}]}"""
        val parsed = parseAskQuestionItems(raw)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.size)
        assertFalse(parsed[0].isMultiSelect)
        assertTrue(parsed[0].options[0].isRecommended)
        assertEquals("标准模式", parsed[0].options[0].displayLabel)
        assertTrue(parsed[1].isMultiSelect)

        val submitted = formatInteractiveQuestionSubmission(
            questions = parsed,
            selectedByIndex = mapOf(0 to listOf("标准模式"), 1 to listOf("单选交互", "多选交互")),
            customByIndex = mapOf(1 to "额外备注")
        )
        assertTrue(submitted.contains("标准模式"))
        assertTrue(submitted.contains("单选交互、多选交互、额外备注"))

        // Hanging ask_question ToolCard must be finalized to completed when turn ends.
        val timeline = listOf(
            ChatTimelineItem.ToolCard(
                id = "t-ask",
                callId = "c-ask",
                toolName = "Run ask_question",
                stage = "in_progress",
                title = "Run ask_question",
                inputText = raw
            )
        )
        val midTurn = AgydReducer.finalizeActiveTimelineItems(timeline, finalizeTools = false)
        assertEquals("in_progress", (midTurn.single() as ChatTimelineItem.ToolCard).stage)
        val endTurn = AgydReducer.finalizeActiveTimelineItems(timeline, finalizeTools = true)
        assertEquals("completed", (endTurn.single() as ChatTimelineItem.ToolCard).stage)

        // Snake-case old_string/new_string edit tool input must produce red/green diff lines.
        val st = AgydReducer.reduceDaemonEvent(
            AgydUiState(currentSessionId = "s-1"),
            DaemonEvent.AcpToolCall(
                seq = 50L,
                sessionId = "s-1",
                callId = "c-diff",
                title = "edit_file",
                kind = "edit",
                status = "completed",
                inputSummary = """{"file_path":"/workspace/Foo.kt","old_string":"val a = 1","new_string":"val a = 2\nval b = 3"}""",
                outputSummary = "Applied 1 edit",
                locations = listOf("/workspace/Foo.kt")
            )
        )
        val card = st.timeline.single() as ChatTimelineItem.ToolCard
        assertEquals("/workspace/Foo.kt", card.fileEditPath)
        assertEquals(2, card.fileEditAddedLines)
        assertEquals(1, card.fileEditRemovedLines)
        assertEquals(3, card.fileEditDiffLines.size)
    }

    @Test
    fun liveMonitorCompressesMiddleTelemetryAndSurfacesFooterQueueStats() {
        // Boilerplate PowerShell directory/adb setup prefixes must be stripped to core command.
        assertEquals(
            "gradlew :app:testDebugUnitTest",
            compressCommandSnippet("Set-Location d:\\agyd\\app; gradlew :app:testDebugUnitTest")
        )
        assertEquals(
            "install -r app-coexist.apk",
            compressCommandSnippet("\$adb = 'C:\\Sdk\\adb.exe'; & \$adb -s dev-1 install -r app-coexist.apk")
        )

        val tracker = LiveNotificationTracker()
        val state = AgydUiState(
            currentSessionId = "s-1",
            activeTurn = ActiveTurnStatus(
                state = "running",
                sessionId = "s-1",
                turnId = "t-2",
                stepCount = 6L
            ),
            modelPhase = ModelActivityPhase.THINKING,
            sessionConfig = SessionConfigState(currentModelName = "Gemini 4 Neon"),
            contextWindow = ContextWindowUsage(usedTokens = 48_000L, maxTokens = 100_000L, fillRatio = 0.48),
            queuedPrompts = listOf(
                QueuedFollowUpPrompt(
                    id = "q-1",
                    text = "编译完顺便跑一下实机测试",
                    mode = ControlMode.LOCAL,
                    sessionId = "s-1"
                )
            ),
            timeline = listOf(
                ChatTimelineItem.UserParagraph(id = "u1", text = "重构监视面板"),
                ChatTimelineItem.ToolCard(
                    id = "e1",
                    callId = "ce1",
                    toolName = "edit_file",
                    stage = "completed",
                    title = "edit_file",
                    kind = "edit",
                    fileEditPath = "d:\\agyd\\app\\LiveNotificationState.kt",
                    fileEditAddedLines = 30,
                    fileEditRemovedLines = 10
                ),
                ChatTimelineItem.ToolCard(
                    id = "e2",
                    callId = "ce2",
                    toolName = "edit_file",
                    stage = "completed",
                    title = "edit_file",
                    kind = "edit",
                    fileEditPath = "d:\\agyd\\app\\LiveStatusNotificationManager.kt",
                    fileEditAddedLines = 40,
                    fileEditRemovedLines = 20
                ),
                ChatTimelineItem.ThinkingBlock(
                    id = "th-long",
                    text = "First old paragraph that should be dropped.\nSecond old paragraph also dropped.\n压缩中部信息并展示底部状态栏与快捷操作",
                    isThinking = true
                )
            )
        )

        val model = tracker.project(state, isAppInForeground = false, nowMs = 50_000L)
            as LiveNotificationModel.Running
        // Middle must be tightly compressed (single latest thought line, compact multi-file summary).
        assertFalse(model.primaryContent.contains("First old paragraph"))
        assertTrue(model.primaryContent.contains("压缩中部信息并展示底部状态栏与快捷操作"))
        val secondary = requireNotNull(model.secondaryContent)
        assertTrue(secondary.contains("LiveStatusNotificationManager.kt 等 2 文件"))
        assertTrue(secondary.contains("+70 / -30"))
        // Bottom telemetry footer must include step, context %, and queued follow-up count.
        assertTrue(model.footerStatus.contains("第 6 步"))
        assertTrue(model.footerStatus.contains("上下文 48%"))
        assertTrue(model.footerStatus.contains("待发 1 条"))
        assertEquals(1, model.queuedPromptCount)
        assertEquals("q-1", model.firstQueuedPromptId)
        assertEquals("待发 1 条", model.islandRightText)
        // Strict vertical budget: max 3 detail lines (primary + secondary + footer).
        assertTrue(model.detailLines.size <= 3)
    }

    @Test
    fun backgroundTaskCompletionBackfillDiffCountsPathMatchAndTodoIsolationWork() {
        // 1. Incremental window must backfill SYSTEM_MESSAGE background completion onto earlier launch step.
        val launchStep = RemoteMessageStep(
            index = 10,
            type = "CORTEX_STEP_TYPE_RUN_COMMAND",
            status = "CORTEX_STEP_STATUS_RUNNING",
            role = RemoteStepRole.TOOL,
            text = "",
            toolTitle = "Gradle Build",
            toolDetail = "$ ./gradlew assembleDebug\n\nTool is running as a background task with task id: conv/task-42",
            backgroundTaskId = "conv/task-42"
        )
        val merged = AgydReducer.mergeRemoteStepWindow(
            existing = mapOf(10 to launchStep),
            batch = RemoteStepsBatch(
                steps = emptyList(),
                pendingInteractions = emptyList(),
                windowStartIndex = 12,
                windowEndIndex = 15,
                rawCount = 3,
                completedBackgroundTasks = listOf(
                    RemoteBackgroundTaskCompletion(
                        taskId = "conv/task-42",
                        succeeded = true,
                        outputText = "Command exited with code 0.\nBUILD SUCCESSFUL",
                        logPath = "C:/logs/task-42.log"
                    )
                )
            ),
            prevWindowStart = 0,
            prevWindowEnd = 12
        )
        val backfilled = merged.stepsByIndex[10]!!
        assertEquals("CORTEX_STEP_STATUS_DONE", backfilled.status)
        assertTrue(backfilled.toolDetail.contains("BUILD SUCCESSFUL"))
        assertEquals("C:/logs/task-42.log", backfilled.backgroundLogPath)

        // Log path extraction works on local ToolCard output too.
        val localBgCard = ChatTimelineItem.ToolCard(
            id = "bg-local",
            callId = "c-bg",
            toolName = "run_command",
            stage = "running",
            title = "Build",
            outputText = "Task logs are available at: file:///data/local/tmp/task-1.log"
        )
        assertEquals("/data/local/tmp/task-1.log", extractTaskLogPath(localBgCard))

        // 2. Local diff counting trims unchanged context lines instead of counting whole Target/Replacement.
        val localEdit = AgydReducer.reduceDaemonEvent(
            AgydUiState(currentSessionId = "s-1"),
            DaemonEvent.AcpToolCall(
                seq = 60L,
                sessionId = "s-1",
                callId = "c-ctx-diff",
                title = "edit_file",
                kind = "edit",
                status = "completed",
                inputSummary = """{"Path":"/workspace/A.kt","Target":"line1\nline2\nold3\nline4","Replacement":"line1\nline2\nnew3a\nnew3b\nline4"}""",
                outputSummary = "Applied 1 edit",
                locations = listOf("/workspace/A.kt")
            )
        ).timeline.single() as ChatTimelineItem.ToolCard
        assertEquals(2, localEdit.fileEditAddedLines)
        assertEquals(1, localEdit.fileEditRemovedLines)

        // 3. Cumulative trajectory diffs attached to multiple edits in the same turn must NOT multiply!
        val timelineWithCumulative = listOf(
            ChatTimelineItem.UserParagraph(id = "u1", text = "edit twice"),
            ChatTimelineItem.ToolCard(
                id = "tc-1",
                callId = "1",
                toolName = "edit",
                stage = "completed",
                title = "编辑 A.kt",
                fileEditPath = "file:///d%3A/agyd/A.kt",
                fileEditAddedLines = 300,
                fileEditRemovedLines = 50,
                fileEditDiffIsCumulative = true
            ),
            ChatTimelineItem.ToolCard(
                id = "tc-2",
                callId = "2",
                toolName = "edit",
                stage = "completed",
                title = "编辑 A.kt",
                fileEditPath = "D:\\agyd\\A.kt",
                fileEditAddedLines = 300,
                fileEditRemovedLines = 50,
                fileEditDiffIsCumulative = true
            ),
            ChatTimelineItem.AssistantParagraph(id = "a1", text = "done")
        )
        val entries = buildDisplayTimelineEntries(timelineWithCumulative, isTurnActive = false)
        val summary = entries.filterIsInstance<DisplayTimelineEntry.TurnFileChangesSummary>().single()
        assertEquals(1, summary.files.size)
        assertEquals(300, summary.files.single().addedLines)
        assertEquals(50, summary.files.single().removedLines)
        assertEquals(2, summary.files.single().editCount)

        // 4. Cross-turn TodoListUpdated with the same plan callId MUST create a new card in Turn 2.
        var todoState = AgydUiState(
            currentSessionId = "s-1",
            timeline = listOf(ChatTimelineItem.UserParagraph(id = "u1", text = "turn 1"))
        )
        todoState = AgydReducer.reduceDaemonEvent(
            todoState,
            DaemonEvent.TodoListUpdated(
                seq = 1L,
                sessionId = "s-1",
                callId = "plan-s-1",
                title = "任务清单",
                steps = listOf(TodoStepItem("Step A", "done"))
            )
        )
        todoState = todoState.copy(
            timeline = todoState.timeline + ChatTimelineItem.UserParagraph(id = "u2", text = "turn 2")
        )
        todoState = AgydReducer.reduceDaemonEvent(
            todoState,
            DaemonEvent.TodoListUpdated(
                seq = 2L,
                sessionId = "s-1",
                callId = "plan-s-1",
                title = "任务清单",
                steps = listOf(TodoStepItem("Step B", "in_progress"))
            )
        )
        val todoCards = todoState.timeline.filterIsInstance<ChatTimelineItem.TodoChecklistCard>()
        assertEquals(2, todoCards.size)
        assertEquals("Step A", todoCards[0].steps.single().title)
        assertEquals("Step B", todoCards[1].steps.single().title)

        // 5. Remote Todo status normalization handles Protobuf enum variants & path normalization decodes URIs.
        assertEquals("done", AntigravityRemoteClient.normalizeTodoStatus("TODO_STATUS_COMPLETED"))
        assertEquals("in_progress", AntigravityRemoteClient.normalizeTodoStatus("STEP_STATUS_IN_PROGRESS"))
        assertEquals(
            AntigravityRemoteClient.normalizePathForMatch("file:///d%3A/agyd/Foo.kt"),
            AntigravityRemoteClient.normalizePathForMatch("D:\\agyd\\Foo.kt")
        )
    }

    @Test
    fun todoListParsesMarkdownStepsLocalTwoPhaseAcpFrontierOrderingAndUnifiedProcessGroups() {
        // 1. Remote PROD_UI StepRenderInfo markdown checklist parsing (all status markers)
        val mdSteps = AntigravityRemoteClient.parseTodoStepsFromMarkdown(
            """
            - [x] 定位原因
            - [/] 修复实现
            - [•] 进行中变体
            - [-] 已跳过步骤
            - [!] 失败步骤
            - [ ] 编译验证
            """.trimIndent()
        )
        assertEquals(6, mdSteps.size)
        assertEquals("done", mdSteps[0].status)
        assertEquals("in_progress", mdSteps[1].status)
        assertEquals("in_progress", mdSteps[2].status)
        assertEquals("skipped", mdSteps[3].status)
        assertEquals("failed", mdSteps[4].status)
        assertEquals("pending", mdSteps[5].status)

        // 2. Local DaemonWsClient two-phase ACP tool_call (empty rawInput) -> tool_call_update (omits title/name, string-encoded steps)
        val wsClient = io.github.comicfly.agyd.data.runtime.DaemonWsClient(java.io.File("nonexistent-runtime.json"))
        val phase1 = io.github.comicfly.agyd.data.protocol.AgydJson.parseToJsonElement(
            """{"sessionUpdate":"tool_call","toolCallId":"tc-steps-1","title":"Update steps","status":"pending"}"""
        ) as kotlinx.serialization.json.JsonObject
        val (ev1, sup1) = wsClient.parseAcpTodoOrFocusForTest(1L, "s-local", "tool_call", phase1)
        assertNull(ev1)
        assertTrue(sup1)

        val phase2 = io.github.comicfly.agyd.data.protocol.AgydJson.parseToJsonElement(
            """{"sessionUpdate":"tool_call_update","toolCallId":"tc-steps-1","status":"in_progress","rawInput":{"steps":"[{\"title\":\"第一步\",\"status\":\"done\"},{\"title\":\"第二步\",\"status\":\"in_progress\"}]"}}"""
        ) as kotlinx.serialization.json.JsonObject
        val (ev2, sup2) = wsClient.parseAcpTodoOrFocusForTest(2L, "s-local", "tool_call_update", phase2)
        assertTrue(sup2)
        assertTrue(ev2 is DaemonEvent.TodoListUpdated)
        val todoEv = ev2 as DaemonEvent.TodoListUpdated
        assertEquals(2, todoEv.steps.size)
        assertEquals("第一步", todoEv.steps[0].title)
        assertEquals("done", todoEv.steps[0].status)
        assertEquals("in_progress", todoEv.steps[1].status)

        // Subsequent completion update without title/rawInput stays suppressed and never leaks a raw ToolCard
        val phase3 = io.github.comicfly.agyd.data.protocol.AgydJson.parseToJsonElement(
            """{"sessionUpdate":"tool_call_update","toolCallId":"tc-steps-1","status":"completed","rawOutput":"OK"}"""
        ) as kotlinx.serialization.json.JsonObject
        val (ev3, sup3) = wsClient.parseAcpTodoOrFocusForTest(3L, "s-local", "tool_call_update", phase3)
        assertNull(ev3)
        assertTrue(sup3)

        // Prefixed default_api:update_steps & ACP plan update with string-encoded entries
        val prefixed = io.github.comicfly.agyd.data.protocol.AgydJson.parseToJsonElement(
            """{"sessionUpdate":"tool_call","toolCallId":"tc-steps-2","name":"default_api:update_steps","args":{"steps":"[{\"title\":\"A\",\"status\":\"done\"}]"}}"""
        ) as kotlinx.serialization.json.JsonObject
        val (evPref, supPref) = wsClient.parseAcpTodoOrFocusForTest(4L, "s-local", "tool_call", prefixed)
        assertTrue(supPref)
        assertEquals("A", (evPref as DaemonEvent.TodoListUpdated).steps.single().title)

        // 3. AgydReducer moves updated TodoChecklistCard to turn frontier while preserving stable id
        var st = AgydUiState(
            currentSessionId = "s-local",
            timeline = listOf(
                ChatTimelineItem.UserParagraph("u1", "work"),
                ChatTimelineItem.TodoChecklistCard("todo-stable", "tc-1", "任务清单", listOf(TodoStepItem("A", "in_progress"))),
                ChatTimelineItem.ToolCard("tool-1", "c1", "run_command", "completed", "Run")
            )
        )
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.TodoListUpdated(
                seq = 5L,
                sessionId = "s-local",
                callId = "tc-2",
                title = "任务清单",
                steps = listOf(TodoStepItem("A", "done"))
            )
        )
        assertTrue(st.timeline.last() is ChatTimelineItem.TodoChecklistCard)
        assertEquals("todo-stable", (st.timeline.last() as ChatTimelineItem.TodoChecklistCard).id)

        // 4. buildDisplayTimelineEntries keeps ProcessGroup unified when TodoChecklistCard appears mid-turn
        val timeline = listOf(
            ChatTimelineItem.UserParagraph("u1", "do work"),
            ChatTimelineItem.ThinkingBlock("th1", "thinking", isThinking = false),
            ChatTimelineItem.TodoChecklistCard(
                id = "todo-1",
                callId = "tc-1",
                title = "任务清单",
                steps = listOf(TodoStepItem("A", "done"), TodoStepItem("B", "in_progress"))
            ),
            ChatTimelineItem.ToolCard("t1", "c1", "run_command", "completed", "Run tests"),
            ChatTimelineItem.AssistantParagraph("a1", "all good")
        )
        val entries = buildDisplayTimelineEntries(timeline, isTurnActive = false)
        val procGroups = entries.filterIsInstance<DisplayTimelineEntry.ProcessGroup>()
        assertEquals(1, procGroups.size)
        assertEquals(2, procGroups.single().items.size)
        val todoIdx = entries.indexOfFirst { it is DisplayTimelineEntry.Single && it.item is ChatTimelineItem.TodoChecklistCard }
        val procIdx = entries.indexOfFirst { it is DisplayTimelineEntry.ProcessGroup }
        val replyIdx = entries.indexOfFirst { it is DisplayTimelineEntry.Single && it.item is ChatTimelineItem.AssistantParagraph }
        assertTrue(procIdx in 0 until todoIdx && todoIdx < replyIdx)

        // 5. Extended Markdown task markers parse cleanly
        val mdBlocks = io.github.comicfly.agyd.ui.glass.parseMarkdownBlocks(
            "- [✓] 完成项\n- [•] 进行项\n- [✗] 失败项\n- [ ] 待办项"
        )
        val taskList = mdBlocks.filterIsInstance<io.github.comicfly.agyd.ui.glass.MarkdownBlock.TaskList>().single()
        assertEquals(4, taskList.items.size)
        assertEquals(io.github.comicfly.agyd.ui.glass.TaskItemStatus.DONE, taskList.items[0].status)
        assertEquals(io.github.comicfly.agyd.ui.glass.TaskItemStatus.IN_PROGRESS, taskList.items[1].status)
        assertEquals(io.github.comicfly.agyd.ui.glass.TaskItemStatus.FAILED, taskList.items[2].status)
        assertEquals(io.github.comicfly.agyd.ui.glass.TaskItemStatus.PENDING, taskList.items[3].status)
    }

    @Test
    fun localLoadingStatesTransitionCleanlyAcrossConnectSessionsAndReplay() {
        // Initial cold-start state assumes local sessions are still loading until daemon responds
        var st = AgydUiState()
        assertTrue(st.isLoadingLocalSessions)
        assertNull(st.loadingLocalSessionId)

        // Connected with no sessions yet keeps isLoadingLocalSessions = true while session/list is in flight
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.Connected(
                hello = io.github.comicfly.agyd.data.protocol.ServerHello(
                    daemonVersion = "0.2.0",
                    agyVersion = "1.6.4",
                    activeTurn = ActiveTurnStatus(),
                    pendingApprovals = emptyList()
                )
            )
        )
        assertTrue(st.isLoadingLocalSessions)

        // SessionsLoaded clears isLoadingLocalSessions
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.SessionsLoaded(
                sessions = listOf(
                    io.github.comicfly.agyd.data.protocol.SessionSummary(
                        sessionId = "s-1",
                        title = "示例会话"
                    )
                )
            )
        )
        assertFalse(st.isLoadingLocalSessions)
        assertEquals(1, st.sessions.size)

        // Selecting an uncached session marks loadingLocalSessionId, which clears on first replay or SessionLoadCompleted
        st = st.copy(currentSessionId = "s-1", loadingLocalSessionId = "s-1")
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.UserMessageReplay(seq = 1L, sessionId = "s-1", text = "你好")
        )
        assertNull(st.loadingLocalSessionId)

        // SessionLoadCompleted also clears loadingLocalSessionId for empty sessions
        st = st.copy(currentSessionId = "s-2", loadingLocalSessionId = "s-2")
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.SessionLoadCompleted(sessionId = "s-2")
        )
        assertNull(st.loadingLocalSessionId)

        // Disconnected clears both loading flags so sidebar does not spin forever
        st = st.copy(isLoadingLocalSessions = true, loadingLocalSessionId = "s-3")
        st = AgydReducer.reduceDaemonEvent(
            st,
            DaemonEvent.Disconnected(reason = "EOF")
        )
        assertFalse(st.isLoadingLocalSessions)
        assertNull(st.loadingLocalSessionId)
    }

    @Test
    fun strictLocalSessionIsolationPreventsCrossSessionAndNewSessionBleed() {
        // 1. Background session A must NEVER hijack an empty NewSession (currentSessionId == null)
        var st = AgydUiState(
            currentSessionId = null,
            awaitingNewSessionId = false,
            sessions = listOf(io.github.comicfly.agyd.data.protocol.SessionSummary("sess-A", "旧会话 A")),
            sessionTimelines = mapOf("sess-A" to listOf(ChatTimelineItem.UserParagraph("uA", "A问题"))),
            timeline = emptyList()
        )
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.TextDelta(1L, "sess-A", "A的回复"))
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.SessionInfoUpdated(2L, "sess-A", "旧会话 A"))
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.ThoughtDelta(3L, "sess-A", "A的思考"))
        assertNull(st.currentSessionId)
        assertTrue(st.timeline.isEmpty())
        assertTrue(st.sessionTimelines["sess-A"].orEmpty().any { it is ChatTimelineItem.AssistantParagraph && it.text == "A的回复" })

        // 2. When awaitingNewSessionId == true, an EXISTING session A still cannot hijack the draft;
        //    only a genuinely brand-new session C binds.
        st = st.copy(
            currentSessionId = null,
            awaitingNewSessionId = true,
            timeline = listOf(ChatTimelineItem.UserParagraph("uNew", "新问题"))
        )
        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.TextDelta(4L, "sess-A", "更多A回复"))
        assertNull(st.currentSessionId)
        assertEquals(1, st.timeline.size)

        st = AgydReducer.reduceDaemonEvent(st, DaemonEvent.TextDelta(5L, "sess-C", "新会话C回复"))
        assertEquals("sess-C", st.currentSessionId)
        assertFalse(st.awaitingNewSessionId)
        assertEquals(2, st.timeline.size)

        // 3. Events with sessionId == null while activeTurn belongs to sess-A must route to sess-A,
        //    NEVER into sess-B that the user switched to.
        var switched = AgydUiState(
            currentSessionId = "sess-B",
            activeTurn = ActiveTurnStatus(state = "running", sessionId = "sess-A"),
            timeline = listOf(ChatTimelineItem.UserParagraph("uB", "B问题")),
            sessionTimelines = mapOf(
                "sess-A" to listOf(ChatTimelineItem.UserParagraph("uA", "A问题")),
                "sess-B" to listOf(ChatTimelineItem.UserParagraph("uB", "B问题"))
            )
        )
        switched = AgydReducer.reduceDaemonEvent(switched, DaemonEvent.TextDelta(6L, null, "属于A的流式文本"))
        switched = AgydReducer.reduceDaemonEvent(switched, DaemonEvent.ErrorNotice(code = "ERR", message = "属于A的错误", recoverable = true))
        assertEquals(1, switched.timeline.size)
        assertEquals("B问题", (switched.timeline.single() as ChatTimelineItem.UserParagraph).text)
        assertTrue(switched.sessionTimelines["sess-A"].orEmpty().any { it is ChatTimelineItem.AssistantParagraph && it.text == "属于A的流式文本" })
        assertTrue(switched.sessionTimelines["sess-A"].orEmpty().any { it is ChatTimelineItem.SystemNotice })
    }

    @Test
    fun reconcilePendingRemoteUserMessages_preventsSwallowAndPreservesFailures() {
        val baseServer = listOf<ChatTimelineItem>(
            ChatTimelineItem.UserParagraph("remote-u-0", "继续"),
            ChatTimelineItem.AssistantParagraph("remote-a-1", "好的")
        )
        val pendingSecond = PendingRemoteUserMessage(
            id = "remote-opt-1",
            rawText = "继续",
            displayText = "继续",
            createdAtMs = 10_000L,
            serverUserCountBeforeSend = 1,
            deliveryState = UserMessageDeliveryState.SENDING,
            awaitingServerEcho = false
        )

        // 1. Stale poll returning pre-send timeline (containing an earlier identical "继续")
        //    must NOT swallow or falsely match the new pending message.
        val stalePoll = AgydReducer.reconcilePendingRemoteUserMessages(
            serverTimeline = baseServer,
            pending = listOf(pendingSecond),
            nowMs = 12_000L
        )
        assertEquals(3, stalePoll.timeline.size)
        val preserved = stalePoll.timeline.last() as ChatTimelineItem.UserParagraph
        assertEquals("remote-opt-1", preserved.id)
        assertEquals(UserMessageDeliveryState.SENDING, preserved.deliveryState)
        assertEquals(1, stalePoll.remainingPending.size)

        // 2. Once sendMessage succeeds (awaitingServerEcho = true), lagging poll still preserves it
        //    rendered cleanly as SENT until the server echoes the real step.
        val awaiting = pendingSecond.copy(
            deliveryState = UserMessageDeliveryState.SENT,
            awaitingServerEcho = true
        )
        val laggingAfterAck = AgydReducer.reconcilePendingRemoteUserMessages(
            serverTimeline = baseServer,
            pending = listOf(awaiting),
            nowMs = 15_000L
        )
        assertEquals(3, laggingAfterAck.timeline.size)
        assertEquals(UserMessageDeliveryState.SENT, (laggingAfterAck.timeline.last() as ChatTimelineItem.UserParagraph).deliveryState)
        assertEquals(1, laggingAfterAck.remainingPending.size)

        // 3. When the server echoes the new USER_INPUT step, optimistic bubble deduplicates cleanly.
        val echoedServer = baseServer + ChatTimelineItem.UserParagraph("remote-u-2", "继续")
        val synced = AgydReducer.reconcilePendingRemoteUserMessages(
            serverTimeline = echoedServer,
            pending = listOf(awaiting),
            nowMs = 16_000L
        )
        assertEquals(3, synced.timeline.size)
        assertEquals("remote-u-2", synced.timeline.last().id)
        assertTrue(synced.remainingPending.isEmpty())

        // 4. Failed message survives polls indefinitely (never swallowed), yet auto-clears if the
        //    server actually committed the request before the response dropped.
        val failed = pendingSecond.copy(
            id = "remote-opt-fail",
            rawText = "修复弱网丢消息",
            displayText = "修复弱网丢消息",
            deliveryState = UserMessageDeliveryState.FAILED,
            awaitingServerEcho = false,
            deliveryError = "连接超时"
        )
        val afterFailPoll = AgydReducer.reconcilePendingRemoteUserMessages(
            serverTimeline = baseServer,
            pending = listOf(failed),
            nowMs = 500_000L
        )
        assertEquals(3, afterFailPoll.timeline.size)
        val failedBubble = afterFailPoll.timeline.last() as ChatTimelineItem.UserParagraph
        assertEquals(UserMessageDeliveryState.FAILED, failedBubble.deliveryState)
        assertEquals("连接超时", failedBubble.deliveryError)

        val serverActuallyGotIt = AgydReducer.reconcilePendingRemoteUserMessages(
            serverTimeline = baseServer + ChatTimelineItem.UserParagraph("remote-u-2", "修复弱网丢消息"),
            pending = listOf(failed),
            nowMs = 505_000L
        )
        assertEquals(3, serverActuallyGotIt.timeline.size)
        assertEquals("remote-u-2", serverActuallyGotIt.timeline.last().id)
        assertTrue(serverActuallyGotIt.remainingPending.isEmpty())
    }

    @Test
    fun extractShellFileMutation_rejectsQuotedArrowsUrlsTmpAndEscapedJson() {
        // 1. Quoted regex `grep -E '^(< |> )'` and `curl` verbose output must NOT create fake files.
        assertNull(
            AgydReducer.extractShellFileMutation(
                toolName = "root_shell",
                kindLower = "execute",
                inputText = """{"Arguments":"{\"args\":[\"-c\",\"curl -sS -v https://s.comicfly.top/login 2>&1 | grep -E '^(< |\\\\* |> )'\"]}","ToolName":"root_shell"}""",
                outputText = ""
            )
        )
        // 2. Arrows (`-> /login`, `-> s.comicfly.top:443`) and numeric comparisons (`awk '$3 > 10.5'`) rejected.
        assertNull(
            AgydReducer.extractShellFileMutation(
                toolName = "run_command",
                kindLower = "execute",
                inputText = """{"CommandLine":"echo 'redirect -> /login -> s.comicfly.top:443'; awk '${'$'}3 > 10.5' data.txt"}""",
                outputText = ""
            )
        )
        // 3. Ephemeral `/tmp/` scratch files and nested JSON escaped `\n` must NOT create bogus files.
        assertNull(
            AgydReducer.extractShellFileMutation(
                toolName = "run_command",
                kindLower = "execute",
                inputText = """{"CommandLine":"curl -s https://example.com > /tmp/ADD.txt\ncat /tmp/ADD.txt"}""",
                outputText = ""
            )
        )
        // 4. Real config overwrite via shell redirection marks as edit (`isCreate = false`), not fake create.
        val realEdit = AgydReducer.extractShellFileMutation(
            toolName = "root_shell",
            kindLower = "execute",
            inputText = """{"Arguments":"{\"args\":[\"-c\",\"cat <<'EOF' > /data/adb/modules/netproxy/config/singbox/config.json\n{}\nEOF\"]}","ToolName":"root_shell"}""",
            outputText = ""
        )
        assertNotNull(realEdit)
        assertEquals("/data/adb/modules/netproxy/config/singbox/config.json", realEdit!!.path)
        assertFalse(realEdit.isCreate)
    }

    @Test
    fun appendStreamedParagraphsToList_deduplicatesIdenticalReplyInSameTurn() {
        val reply = "已经筛选并实测了 3 个候选节点，全部端到端验证通过并已写入配置文件。"
        val base = listOf<ChatTimelineItem>(
            ChatTimelineItem.UserParagraph("u1", "帮我筛选节点"),
            ChatTimelineItem.AssistantParagraph("a1", reply, isStreaming = false)
        )
        val afterDup = AgydReducer.appendStreamedParagraphsToList(base, reply)
        assertEquals(2, afterDup.size)

        // A genuinely different follow-up paragraph still appends cleanly.
        val afterNew = AgydReducer.appendStreamedParagraphsToList(base, "另外已同步刷新订阅分组。")
        assertEquals(3, afterNew.size)
    }

    @Test
    fun buildDisplayTimelineEntriesMarksMidTurnCommentaryAndExtractsRealCommandSummary() {
        val timeline = listOf<ChatTimelineItem>(
            ChatTimelineItem.UserParagraph("u1", "发布 v1.0.4"),
            ChatTimelineItem.ToolCard(
                id = "t1",
                callId = "c1",
                toolName = "run_command",
                stage = "completed",
                title = "终端命令",
                kind = "execute",
                inputText = """{"CommandLine":"git push origin main v1.0.4"}""",
                durationMs = 44_000L
            ),
            ChatTimelineItem.AssistantParagraph("a1", "已提交并推送 main 分支，正在核对标签。", isStreaming = false),
            ChatTimelineItem.ToolCard(
                id = "t2",
                callId = "c2",
                toolName = "run_command",
                stage = "completed",
                title = "终端命令",
                kind = "execute",
                inputText = "",
                durationMs = 11_000L
            ),
            ChatTimelineItem.AssistantParagraph("a2", "v1.0.4 已发布完成。", isStreaming = false)
        )
        val entries = buildDisplayTimelineEntries(timeline = timeline, isTurnActive = false)
        val assistantEntries = entries
            .filterIsInstance<DisplayTimelineEntry.Single>()
            .filter { it.item is ChatTimelineItem.AssistantParagraph }
        assertEquals(2, assistantEntries.size)
        assertTrue(assistantEntries[0].isIntermediateCommentary)
        assertFalse(assistantEntries[1].isIntermediateCommentary)

        val cmdWithInput = formatProcessGroupSummary(
            thinkingBlocks = emptyList(),
            toolCards = listOf(timeline[1] as ChatTimelineItem.ToolCard),
            runningThinking = null,
            runningTool = null,
            hasFailedTool = false,
            hasWaitingTool = false,
            totalDurationMs = 44_000L,
            totalStepCount = 1
        )
        assertEquals("执行命令 · git push origin main v1.0.4 · 44s", cmdWithInput)

        val cmdWithoutInput = formatProcessGroupSummary(
            thinkingBlocks = emptyList(),
            toolCards = listOf(timeline[3] as ChatTimelineItem.ToolCard),
            runningThinking = null,
            runningTool = null,
            hasFailedTool = false,
            hasWaitingTool = false,
            totalDurationMs = 11_000L,
            totalStepCount = 1
        )
        assertEquals("执行命令 · 11s", cmdWithoutInput)
    }
}
