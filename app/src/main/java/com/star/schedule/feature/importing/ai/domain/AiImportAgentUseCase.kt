package com.star.schedule.feature.importing.ai.domain

import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiContentPart
import com.star.schedule.feature.ai.domain.AiImageDetail
import com.star.schedule.feature.ai.domain.AiToolChoice
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentMeta
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentSourceKind
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolDefinitions
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolExecutor
import com.star.schedule.feature.importing.ai.domain.tool.resolveAiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiRecognizedTimetable
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderVisualResult
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderedVisualImage
import com.star.schedule.feature.importing.ai.domain.tool.AiUserQuestionPrompter

sealed interface AiImportRunResult {
    data class Replied(
        val reply: String,
        val reasoning: String?,
        val rounds: Int,
    ) : AiImportRunResult

    data class Submitted(
        val timetable: AiRecognizedTimetable,
        val reply: String,
        val rounds: Int,
        val sessionHistory: List<AiChatMessage> = emptyList(),
    ) : AiImportRunResult

    data class StoppedByUser(
        val rounds: Int,
    ) : AiImportRunResult

    data class Failed(
        val error: AiChatError,
    ) : AiImportRunResult
}

/**
 * 串联多轮 Tool-Calling 对话的纯 Kotlin 编排器：
 * 负责首轮附件清单/图片装配、流式事件收集、工具分发与上下文图片数量配额裁剪。
 */
class AiImportAgentUseCase(
    private val chatClient: AiChatClient,
) {

    suspend fun run(
        userInput: String,
        toolbox: AiAttachmentToolbox,
        templateReader: AiLessonTimeTemplateReader? = null,
        userQuestionPrompter: AiUserQuestionPrompter? = null,
        systemPrompt: String? = null,
        includeVisualTool: Boolean = true,
        includeTemplateTool: Boolean = true,
        includeAskUserTool: Boolean = userQuestionPrompter != null,
        includeSubmitTool: Boolean = false,
        maxRounds: Int = DEFAULT_MAX_ROUNDS,
        roundLimitExtensionStep: Int = DEFAULT_ROUND_EXTENSION_STEP,
        onRoundLimitReached: (suspend (completedRounds: Int, extensionStep: Int) -> Boolean)? = null,
        maxImagesPerRequest: Int = AiChatRequestValidator.DEFAULT_MAX_IMAGES,
        existingHistory: List<AiChatMessage>? = null,
        onAssistantSpeech: (String) -> Unit = {},
        onToolActivity: (AiImportToolActivity) -> Unit = {},
        log: (isError: Boolean, message: String) -> Unit = { _, _ -> },
    ): AiImportRunResult {
        val attachments = toolbox.listAttachments()
        val attachmentsById = attachments.associateBy { it.attachmentId }

        val history = ArrayList<AiChatMessage>()
        if (existingHistory != null && existingHistory.isNotEmpty()) {
            history.addAll(existingHistory)
            val revisionPrompt = buildRevisionUserPrompt(userInput)
            log(false, "[USER][REVISION] $revisionPrompt")
            history += AiChatMessage(
                role = AiChatRole.User,
                content = revisionPrompt,
            )
        } else {
            logAttachmentSummary(attachments, log)

            val initialImages = if (includeVisualTool) {
                collectInitialPhotoImages(
                    attachments = attachments,
                    toolbox = toolbox,
                    maxImages = maxImagesPerRequest,
                    log = log,
                )
            } else {
                emptyList()
            }

            val initialUserText = buildInitialUserPrompt(userInput, attachments)
            log(false, "[USER] $initialUserText")
            if (initialImages.isNotEmpty()) {
                log(
                    false,
                    "[USER][INITIAL_IMAGES] count=${initialImages.size}: " +
                        initialImages.joinToString("; ") {
                            "${it.label} (${it.widthPx}x${it.heightPx}, ${it.jpegBytes.size}B)"
                        },
                )
            }

            val firstUserMessage = if (initialImages.isNotEmpty()) {
                AiChatMessage(
                    role = AiChatRole.User,
                    parts = listOf(AiContentPart.Text(initialUserText)) + initialImages.map { img ->
                        AiContentPart.ImageUrl.fromBytes(
                            mimeType = img.mimeType,
                            bytes = img.jpegBytes,
                            detail = AiImageDetail.High,
                        )
                    },
                )
            } else {
                AiChatMessage(
                    role = AiChatRole.User,
                    content = initialUserText,
                )
            }

            systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
                history += AiChatMessage(role = AiChatRole.System, content = sys)
            }
            history += firstUserMessage
        }

        val tools = AiImportToolDefinitions.buildTools(
            includeVisualTool = includeVisualTool,
            includeTemplateTool = includeTemplateTool,
            includeAskUserTool = includeAskUserTool,
            includeSubmitTool = includeSubmitTool,
        )
        val executor = AiImportToolExecutor(
            toolbox = toolbox,
            templateReader = templateReader,
            userQuestionPrompter = userQuestionPrompter,
        )

        var round = 0
        var roundLimit = maxRounds.coerceAtLeast(1)
        val extensionStep = roundLimitExtensionStep.coerceAtLeast(1)
        while (true) {
            if (round >= roundLimit) {
                if (onRoundLimitReached != null) {
                    log(false, "[ROUND_LIMIT] 已达当前轮次上限（$roundLimit），等待用户确认是否增加 $extensionStep 轮")
                    if (onRoundLimitReached(round, extensionStep)) {
                        roundLimit += extensionStep
                        log(false, "[ROUND_LIMIT] 用户选择继续，轮次上限提升至 $roundLimit")
                    } else {
                        log(false, "[ROUND_LIMIT] 用户选择停止识别（已完成 $round 轮）")
                        return AiImportRunResult.StoppedByUser(rounds = round)
                    }
                } else {
                    val maxRoundError = AiChatError.InvalidRequest("已达到最大工具调用轮次（$roundLimit），请重试")
                    log(true, "[ERROR] ${maxRoundError.message}")
                    return AiImportRunResult.Failed(maxRoundError)
                }
            }
            round++
            val request = AiChatRequest(
                messages = history.toList(),
                tools = tools,
                toolChoice = if (tools.isNotEmpty()) AiToolChoice.Auto else null,
            )

            val replyBuffer = StringBuilder()
            val reasoningBuffer = StringBuilder()
            var completed: AiChatStreamEvent.Completed? = null
            var failedError: AiChatError? = null

            chatClient.stream(request).collect { event ->
                when (event) {
                    is AiChatStreamEvent.Meta -> {
                        log(
                            false,
                            "[AI][round=$round][meta] model=${event.meta.model}, alias=${event.meta.alias}, requestId=${event.meta.requestId}",
                        )
                    }

                    is AiChatStreamEvent.ReasoningDelta -> {
                        reasoningBuffer.append(event.text)
                    }

                    is AiChatStreamEvent.ContentDelta -> {
                        replyBuffer.append(event.text)
                    }

                    is AiChatStreamEvent.ToolCallDelta -> Unit

                    is AiChatStreamEvent.Usage -> {
                        log(
                            false,
                            "[AI][round=$round][usage] prompt=${event.usage.promptTokens}, " +
                                "completion=${event.usage.completionTokens}, " +
                                "cached=${event.usage.cachedTokens}, " +
                                "total=${event.usage.totalTokens}, estimated=${event.usage.estimated}",
                        )
                    }

                    is AiChatStreamEvent.Completed -> {
                        completed = event
                    }

                    is AiChatStreamEvent.Retrying -> {
                        replyBuffer.setLength(0)
                        reasoningBuffer.setLength(0)
                        completed = null
                        log(
                            false,
                            "[AI][round=$round][retry] attempt=${event.attempt}/${event.maxRetries}, " +
                                "delay=${event.delayMillis}ms, reason=${event.error.message}",
                        )
                        onToolActivity(
                            AiImportToolActivity.RetryingModel(
                                attempt = event.attempt,
                                maxRetries = event.maxRetries,
                                delayMillis = event.delayMillis,
                            ),
                        )
                    }

                    is AiChatStreamEvent.Failed -> {
                        failedError = event.error
                    }
                }
            }

            failedError?.let { error ->
                log(
                    true,
                    "[ERROR][round=$round] type=${error::class.simpleName ?: "Unknown"}, " +
                        "requestId=${error.requestId ?: "none"}, message=${error.message}",
                )
                return AiImportRunResult.Failed(error)
            }

            val reasoningText = reasoningBuffer.toString().takeIf { it.isNotEmpty() }
            val replyText = replyBuffer.toString()
            val toolCalls = completed?.toolCalls.orEmpty()

            if (reasoningText != null) {
                log(false, "[AI][round=$round][reasoning] $reasoningText")
            }
            if (replyText.isNotEmpty()) {
                log(false, "[AI][round=$round][reply] $replyText")
            } else if (toolCalls.isEmpty()) {
                log(false, "[AI][round=$round][reply] (空回复)")
            }

            history += AiChatMessage(
                role = AiChatRole.Assistant,
                content = replyText,
                reasoningContent = reasoningText,
                toolCalls = toolCalls,
            )

            val spokenText = sanitizeAssistantSpeech(replyText)
            val hasAskUser = toolCalls.any { it.function.name == AiImportToolDefinitions.TOOL_ASK_USER }
            if (spokenText != null && !hasAskUser) {
                onAssistantSpeech(spokenText)
            }

            if (toolCalls.isEmpty()) {
                return AiImportRunResult.Replied(
                    reply = replyText,
                    reasoning = reasoningText,
                    rounds = round,
                )
            }

            val pendingImages = ArrayList<AiRenderedVisualImage>()
            var submitted: AiRecognizedTimetable? = null

            for (toolCall in toolCalls) {
                onToolActivity(resolveAiImportToolActivity(toolCall, attachmentsById))
                log(
                    false,
                    "[TOOL ->][round=$round] name=${toolCall.function.name}, id=${toolCall.id}, args=${toolCall.function.arguments}",
                )
                val outcome = executor.execute(toolCall)
                log(
                    false,
                    "[TOOL <-][round=$round] id=${toolCall.id}, result=${outcome.toolMessage.content}",
                )
                history += outcome.toolMessage
                pendingImages += outcome.pendingImages
                outcome.submittedTimetable?.let { submitted = it }
            }

            submitted?.let { recognized ->
                val plan = recognized.plan
                log(
                    false,
                    "[SUBMITTED][round=$round] name=${plan.timetableName ?: "(未命名)"}, " +
                        "startDate=${plan.startDate ?: "none"}, " +
                        "lessonTimes=${plan.lessonTimes.size}, courses=${plan.courses.size}, " +
                        "warnings=${recognized.warnings.joinToString("; ").ifEmpty { "none" }}",
                )
                return AiImportRunResult.Submitted(
                    timetable = recognized,
                    reply = replyText,
                    rounds = round,
                    sessionHistory = history.toList(),
                )
            }

            if (pendingImages.isNotEmpty()) {
                val incoming = pendingImages.take(maxImagesPerRequest)
                pruneOldImagesToFitBudget(
                    history = history,
                    incomingImageCount = incoming.size,
                    maxImagesPerRequest = maxImagesPerRequest,
                )
                log(
                    false,
                    "[TOOL -> USER_IMAGES][round=$round] count=${incoming.size}: " +
                        incoming.joinToString("; ") {
                            "${it.label} (${it.widthPx}x${it.heightPx}, ${it.jpegBytes.size}B)"
                        },
                )
                history += AiChatMessage(
                    role = AiChatRole.User,
                    parts = listOf(
                        AiContentPart.Text("以下是工具请求查看的图片（共 ${incoming.size} 张）："),
                    ) + incoming.map { img ->
                        AiContentPart.ImageUrl.fromBytes(
                            mimeType = img.mimeType,
                            bytes = img.jpegBytes,
                            detail = AiImageDetail.High,
                        )
                    },
                )
            }
        }
    }

    private suspend fun collectInitialPhotoImages(
        attachments: List<AiAttachmentMeta>,
        toolbox: AiAttachmentToolbox,
        maxImages: Int,
        log: (isError: Boolean, message: String) -> Unit,
    ): List<AiRenderedVisualImage> {
        val result = ArrayList<AiRenderedVisualImage>()
        for (meta in attachments) {
            if (meta.sourceKind != AiAttachmentSourceKind.Photo) continue
            if (result.size >= maxImages) break
            when (val rendered = toolbox.renderVisualPages(meta.attachmentId, null, null)) {
                is AiRenderVisualResult.Success -> {
                    for (img in rendered.images) {
                        if (result.size >= maxImages) break
                        result += img
                    }
                }

                is AiRenderVisualResult.Error -> {
                    log(true, "[ATTACHMENT][${meta.attachmentId}] 初始图片压缩失败: ${rendered.message}")
                }
            }
        }
        return result
    }

    private fun logAttachmentSummary(
        attachments: List<AiAttachmentMeta>,
        log: (isError: Boolean, message: String) -> Unit,
    ) {
        if (attachments.isEmpty()) {
            log(false, "[ATTACHMENTS] 无附件")
            return
        }
        attachments.forEach { meta ->
            log(false, "[ATTACHMENT] ${formatAttachmentLine(meta)}")
        }
    }

    private fun buildRevisionUserPrompt(feedback: String): String = buildString {
        append("我查看了你刚才提交的课表预览，请按以下修改意见调整课表，完成后再次调用 submit_timetable 提交完整课表：\n")
        append(feedback.trim())
    }

    private fun buildInitialUserPrompt(
        userInput: String,
        attachments: List<AiAttachmentMeta>,
    ): String {
        val base = userInput.trim().ifEmpty { "请查看附件内容" }
        if (attachments.isEmpty()) return base
        return buildString {
            append(base)
            append("\n\n[附件清单]\n")
            attachments.forEach { meta ->
                append("- ").append(formatAttachmentLine(meta)).append('\n')
            }
        }.trimEnd()
    }

    private fun formatAttachmentLine(meta: AiAttachmentMeta): String = buildString {
        append(meta.attachmentId)
        append(" | 文件名: ").append(meta.displayName)
        append(" | 类型: ").append(meta.sourceKind.name)
        meta.documentKind?.let { append(" (").append(it.name).append(')') }
        meta.pageCount?.let { append(" | 页数: ").append(it) }
        if (meta.sheetNames.isNotEmpty()) {
            append(" | 工作表: ").append(meta.sheetNames.joinToString(", "))
        }
        meta.totalChars?.let { append(" | 文本长度: ").append(it).append(" 字符") }
        if (meta.widthPx != null && meta.heightPx != null) {
            append(" | 尺寸: ").append(meta.widthPx).append('x').append(meta.heightPx)
        }
        meta.note?.let { append(" | 备注: ").append(it) }
    }

    companion object {
        internal const val DEFAULT_MAX_ROUNDS = 24
        internal const val DEFAULT_ROUND_EXTENSION_STEP = 24
        private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
        private val LINE_PREFIX_REGEX = Regex("""^\s*(?:#{1,6}\s+|[-*+•]\s+|\d+\.\s+|>\s*)+""")
        private val INLINE_MARKDOWN_REGEX = Regex("""\*{1,3}|_{1,3}|~~|`+""")
        private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")
        private val CJK_PUNCTUATION_SPACE_REGEX = Regex("""([，。！？；：、])\s+""")

        /**
         * 剥离 AI 回复中残留的 Markdown 标记与多余换行，返回适合底部轻语区展示的单行纯文本。
         */
        internal fun sanitizeAssistantSpeech(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val cleanedLines = trimmed.lineSequence()
                .map { it.trim() }
                .filterNot { it.startsWith("```") }
                .map { line ->
                    line.replace(MARKDOWN_LINK_REGEX, "$1")
                        .replace(LINE_PREFIX_REGEX, "")
                        .replace(INLINE_MARKDOWN_REGEX, "")
                        .trim()
                }
                .filter { it.isNotEmpty() }
                .toList()
            if (cleanedLines.isEmpty()) return null
            return cleanedLines.joinToString(" ")
                .replace(WHITESPACE_COLLAPSE_REGEX, " ")
                .replace(CJK_PUNCTUATION_SPACE_REGEX, "$1")
                .trim()
                .takeIf { it.isNotEmpty() }
        }

        /**
         * 折叠历史消息中最旧的图片，保证加上新一轮 [incomingImageCount] 张后总图片数不超过 [maxImagesPerRequest]。
         */
        internal fun pruneOldImagesToFitBudget(
            history: MutableList<AiChatMessage>,
            incomingImageCount: Int,
            maxImagesPerRequest: Int,
        ) {
            var currentCount = history.sumOf { msg ->
                msg.parts.count { it is AiContentPart.ImageUrl }
            }
            var toRemove = (currentCount + incomingImageCount) - maxImagesPerRequest
            if (toRemove <= 0) return

            for (i in history.indices) {
                if (toRemove <= 0) break
                val msg = history[i]
                if (!msg.hasImages) continue

                var removedInMsg = 0
                val newParts = ArrayList<AiContentPart>(msg.parts.size)
                for (part in msg.parts) {
                    if (part is AiContentPart.ImageUrl && toRemove > 0) {
                        toRemove--
                        removedInMsg++
                    } else {
                        newParts += part
                    }
                }
                if (removedInMsg > 0) {
                    newParts += AiContentPart.Text("[已折叠 $removedInMsg 张历史图片以控制单次请求图片数量上限]")
                    history[i] = msg.copy(parts = newParts)
                    currentCount -= removedInMsg
                }
            }
        }
    }
}
