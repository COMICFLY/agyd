package io.github.comicfly.agyd.runtime

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.comicfly.agyd.AgydApplication
import io.github.comicfly.agyd.state.AgydIntent
import io.github.comicfly.agyd.state.ControlMode

/**
 * Decoupled BroadcastReceiver handling quick monitor panel actions from Live Status Notifications
 * & HyperOS Super Island:
 * - Inline follow-up / continue prompt via `RemoteInput` (queues cleanly while busy, sends when idle)
 * - Immediate dispatch of the next queued prompt (`ACTION_SEND_QUEUED_NOW`)
 * - On-demand remote sync refresh (`ACTION_REFRESH_REMOTE`)
 * - Emergency stop scoped to the active mode (`ACTION_EMERGENCY_STOP`)
 * - Synced in-app approval option selection + direct inline text reply
 */
class LiveNotificationActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_EMERGENCY_STOP = "io.github.comicfly.agyd.live.ACTION_EMERGENCY_STOP"
        const val ACTION_APPROVE = "io.github.comicfly.agyd.live.ACTION_APPROVE"
        const val ACTION_DENY = "io.github.comicfly.agyd.live.ACTION_DENY"
        const val ACTION_SELECT_OPTION = "io.github.comicfly.agyd.live.ACTION_SELECT_OPTION"
        const val ACTION_INLINE_REPLY = "io.github.comicfly.agyd.live.ACTION_INLINE_REPLY"
        const val ACTION_QUICK_PROMPT = "io.github.comicfly.agyd.live.ACTION_QUICK_PROMPT"
        const val ACTION_SEND_QUEUED_NOW = "io.github.comicfly.agyd.live.ACTION_SEND_QUEUED_NOW"
        const val ACTION_REFRESH_REMOTE = "io.github.comicfly.agyd.live.ACTION_REFRESH_REMOTE"
        const val ACTION_CANCEL_DEMO = "io.github.comicfly.agyd.live.ACTION_CANCEL_DEMO"

        const val KEY_INLINE_REPLY_TEXT = "agyd_inline_reply_text"

        const val EXTRA_APPROVAL_ID = "approval_id"
        const val EXTRA_CONTROL_MODE = "control_mode"
        const val EXTRA_OPTION_ID = "option_id"
        const val EXTRA_OPTION_LABEL = "option_label"
        const val EXTRA_APPROVE = "approve"
        const val EXTRA_IS_QUESTION = "is_question"
        const val EXTRA_REJECT_OPTION_ID = "reject_option_id"
        const val EXTRA_QUEUED_PROMPT_ID = "queued_prompt_id"
        const val EXTRA_QUEUE_IF_BUSY = "queue_if_busy"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? AgydApplication ?: return
        val container = app.container

        when (action) {
            ACTION_CANCEL_DEMO -> {
                container.liveNotificationManager.cancelTestDemo()
            }

            ACTION_EMERGENCY_STOP -> {
                val modeName = intent.getStringExtra(EXTRA_CONTROL_MODE)
                val mode = modeName?.let { runCatching { ControlMode.valueOf(it) }.getOrNull() }
                if (mode != null) {
                    container.viewModel.dispatch(AgydIntent.StopTaskForMode(mode))
                } else {
                    container.viewModel.dispatch(AgydIntent.EmergencyStop)
                }
            }

            ACTION_REFRESH_REMOTE -> {
                container.viewModel.dispatch(AgydIntent.RefreshRemoteNow)
            }

            ACTION_SEND_QUEUED_NOW -> {
                val qid = intent.getStringExtra(EXTRA_QUEUED_PROMPT_ID) ?: return
                container.viewModel.dispatch(AgydIntent.SendQueuedPromptNow(qid))
            }

            ACTION_QUICK_PROMPT -> {
                val remoteResults = RemoteInput.getResultsFromIntent(intent)
                val typed = remoteResults?.getCharSequence(KEY_INLINE_REPLY_TEXT)?.toString()?.trim()
                if (typed.isNullOrBlank()) return
                val modeName = intent.getStringExtra(EXTRA_CONTROL_MODE)
                val mode = modeName?.let { runCatching { ControlMode.valueOf(it) }.getOrNull() }
                    ?: container.viewModel.state.value.controlMode
                val queueIfBusy = intent.getBooleanExtra(EXTRA_QUEUE_IF_BUSY, true)
                container.viewModel.dispatch(
                    AgydIntent.SendPromptForMode(
                        mode = mode,
                        text = typed,
                        queueIfBusy = queueIfBusy
                    )
                )
            }

            ACTION_APPROVE -> {
                val id = intent.getStringExtra(EXTRA_APPROVAL_ID) ?: return
                if (id.startsWith("demo:")) {
                    container.liveNotificationManager.completeDemoApproval("已批准：允许一次")
                    return
                }
                container.viewModel.dispatch(AgydIntent.ResolveApproval(id, approve = true))
            }

            ACTION_DENY -> {
                val id = intent.getStringExtra(EXTRA_APPROVAL_ID) ?: return
                if (id.startsWith("demo:")) {
                    container.liveNotificationManager.completeDemoApproval("已拒绝该操作")
                    return
                }
                container.viewModel.dispatch(AgydIntent.ResolveApproval(id, approve = false))
            }

            ACTION_SELECT_OPTION -> {
                val id = intent.getStringExtra(EXTRA_APPROVAL_ID) ?: return
                val optionId = intent.getStringExtra(EXTRA_OPTION_ID)
                val optionLabel = intent.getStringExtra(EXTRA_OPTION_LABEL)
                val approve = intent.getBooleanExtra(EXTRA_APPROVE, true)
                val isQuestion = intent.getBooleanExtra(EXTRA_IS_QUESTION, false)
                if (id.startsWith("demo:")) {
                    val desc = optionLabel?.takeIf { it.isNotBlank() } ?: if (approve) "已允许" else "已拒绝"
                    container.liveNotificationManager.completeDemoApproval("已选择：$desc")
                    return
                }
                container.viewModel.dispatch(
                    AgydIntent.ResolveApproval(
                        approvalId = id,
                        approve = approve,
                        selectedOptionId = optionId,
                        reason = if (isQuestion) optionLabel else null
                    )
                )
            }

            ACTION_INLINE_REPLY -> {
                val id = intent.getStringExtra(EXTRA_APPROVAL_ID) ?: return
                val remoteResults = RemoteInput.getResultsFromIntent(intent)
                val typed = remoteResults?.getCharSequence(KEY_INLINE_REPLY_TEXT)?.toString()?.trim()
                if (typed.isNullOrBlank()) return
                val isQuestion = intent.getBooleanExtra(EXTRA_IS_QUESTION, false)
                val rejectOptionId = intent.getStringExtra(EXTRA_REJECT_OPTION_ID)

                if (id.startsWith("demo:")) {
                    container.liveNotificationManager.completeDemoApproval("已回复：$typed")
                    return
                }

                val matchedChoice = container.liveNotificationManager.findCurrentApprovalChoiceByLabel(id, typed)
                if (matchedChoice != null) {
                    container.viewModel.dispatch(
                        AgydIntent.ResolveApproval(
                            approvalId = id,
                            approve = !matchedChoice.isReject,
                            selectedOptionId = matchedChoice.optionId,
                            reason = if (isQuestion) matchedChoice.label else null
                        )
                    )
                } else {
                    container.viewModel.dispatch(
                        AgydIntent.ResolveApproval(
                            approvalId = id,
                            approve = isQuestion,
                            selectedOptionId = if (isQuestion) null else rejectOptionId,
                            reason = typed
                        )
                    )
                }
            }
        }
    }
}
