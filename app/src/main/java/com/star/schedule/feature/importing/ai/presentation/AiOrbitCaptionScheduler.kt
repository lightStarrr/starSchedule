package com.star.schedule.feature.importing.ai.presentation

import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 环绕态底部轻语与工具进度非阻塞播报调度器：
 * - 后台工具执行不受阻塞，前台按最短停留节奏依次滚过各条进度；
 * - 遇到 AI 说话、用户回复、提问挂起或会话结束时立即抢占并清空过时工具队列。
 */
internal class AiOrbitCaptionScheduler(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val onEmit: (AiOrbitCaption?) -> Unit,
) {
    var current: AiOrbitCaption? = null
        private set

    private val toolQueue = ArrayDeque<AiImportToolActivity>()
    private var shownAtMs = 0L
    private var currentMinHoldMs = 0L
    private var drainJob: Job? = null

    fun reset() {
        drainJob?.cancel()
        drainJob = null
        toolQueue.clear()
        current = null
        shownAtMs = 0L
        currentMinHoldMs = 0L
    }

    fun showAssistantSpeech(text: String) {
        drainJob?.cancel()
        drainJob = null
        toolQueue.clear()
        val caption = AiOrbitCaption.AssistantSpeech(text)
        current = caption
        shownAtMs = nowMs()
        currentMinHoldMs = SPEECH_MIN_DISPLAY_MS
        onEmit(caption)
    }

    fun showUserReply(text: String) {
        drainJob?.cancel()
        drainJob = null
        toolQueue.clear()
        val caption = AiOrbitCaption.UserReply(text)
        current = caption
        shownAtMs = nowMs()
        currentMinHoldMs = USER_REPLY_MIN_DISPLAY_MS
        onEmit(caption)
    }

    fun enqueueTool(activity: AiImportToolActivity) {
        if (activity is AiImportToolActivity.AskingUser) return
        if (toolQueue.isNotEmpty() && toolQueue.last() == activity) return
        if (toolQueue.isEmpty() && current == AiOrbitCaption.Tool(activity)) return

        val elapsed = (nowMs() - shownAtMs).coerceAtLeast(0L)
        if (toolQueue.isEmpty() && (current == null || elapsed >= currentMinHoldMs)) {
            emitToolNow(activity)
            return
        }

        if (toolQueue.size >= MAX_QUEUED_TOOL_ACTIVITIES) {
            toolQueue.removeFirst()
        }
        toolQueue.addLast(activity)
        ensureDrainRunning()
    }

    fun preemptForQuestion() {
        drainJob?.cancel()
        drainJob = null
        toolQueue.clear()
    }

    fun finishWithSpeech(text: String?): AiOrbitCaption? {
        drainJob?.cancel()
        drainJob = null
        toolQueue.clear()
        if (text != null) {
            current = AiOrbitCaption.AssistantSpeech(text)
        }
        return current
    }

    private fun emitToolNow(activity: AiImportToolActivity) {
        val caption = AiOrbitCaption.Tool(activity)
        current = caption
        shownAtMs = nowMs()
        currentMinHoldMs = TOOL_MIN_DISPLAY_MS
        onEmit(caption)
    }

    private fun ensureDrainRunning() {
        if (drainJob?.isActive == true) return
        drainJob = scope.launch {
            try {
                while (toolQueue.isNotEmpty()) {
                    val elapsed = (nowMs() - shownAtMs).coerceAtLeast(0L)
                    val remainingMs = (currentMinHoldMs - elapsed).coerceAtLeast(0L)
                    if (remainingMs > 0L) {
                        delay(remainingMs)
                    }
                    val next = toolQueue.removeFirstOrNull() ?: break
                    emitToolNow(next)
                }
            } finally {
                drainJob = null
            }
        }
    }

    internal companion object {
        const val TOOL_MIN_DISPLAY_MS = 1_050L
        const val SPEECH_MIN_DISPLAY_MS = 950L
        const val USER_REPLY_MIN_DISPLAY_MS = 650L
        const val MAX_QUEUED_TOOL_ACTIVITIES = 6
    }
}
