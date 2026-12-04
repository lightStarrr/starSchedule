package com.star.schedule.feature.importing.ai.presentation

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.R
import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.importing.ai.data.AiAttachmentInput
import com.star.schedule.feature.importing.ai.data.AndroidAiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.AiImportAgentUseCase
import com.star.schedule.feature.importing.ai.domain.AiImportRunResult
import com.star.schedule.feature.importing.ai.domain.AiImportSystemPrompt
import com.star.schedule.feature.importing.ai.domain.tool.AiAskUserRequest
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import com.star.schedule.feature.importing.ai.domain.tool.AiUserQuestionPrompter
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AiOrbitCaption {
    data class Tool(val activity: AiImportToolActivity) : AiOrbitCaption
    data class AssistantSpeech(val text: String) : AiOrbitCaption
    data class UserReply(val text: String) : AiOrbitCaption
}

data class AiPendingQuestion(
    val id: Long,
    val request: AiAskUserRequest,
)

sealed interface AiRecognizeRunUiState {
    val orbitCaption: AiOrbitCaption? get() = null
    val pendingQuestion: AiPendingQuestion? get() = null
    val focusedAttachmentItemId: Long? get() = null
    val focusedCropBox: AiNormalizedCropBox? get() = null

    data object Idle : AiRecognizeRunUiState
    data class Running(
        override val orbitCaption: AiOrbitCaption? = null,
        override val pendingQuestion: AiPendingQuestion? = null,
        override val focusedAttachmentItemId: Long? = null,
        override val focusedCropBox: AiNormalizedCropBox? = null,
    ) : AiRecognizeRunUiState

    data class Done(
        val rounds: Int,
        val replyPreview: String,
        override val orbitCaption: AiOrbitCaption? = null,
    ) : AiRecognizeRunUiState

    data class Error(
        val message: String,
        override val orbitCaption: AiOrbitCaption? = null,
    ) : AiRecognizeRunUiState
}

/**
 * AI 识别导入页草稿与舞台阶段状态，由 ViewModel 持有以跨横竖屏旋转完整保留。
 */
data class AiRecognizeDraftUiState(
    val inOrbitStage: Boolean = false,
    val hasPlayedIntro: Boolean = false,
    val inputText: String = "",
    val attachments: List<FloatingAttachmentItem> = emptyList(),
    val nextAttachmentId: Long = 1L,
    val terminalToastToken: Long = 0L,
)

data class RoundLimitPrompt(
    val question: String,
    val continueLabel: String,
    val stopLabel: String,
)

class AiRecognizeImportViewModel(
    private val chatClient: AiChatClient,
    private val templateReader: AiLessonTimeTemplateReader,
    private val toolboxFactory: (List<AiAttachmentInput>) -> AiAttachmentToolbox,
    private val roundLimitPromptBuilder: (completedRounds: Int, extensionStep: Int) -> RoundLimitPrompt,
    private val log: (isError: Boolean, message: String) -> Unit = { _, _ -> },
) : ViewModel() {

    private val agentUseCase = AiImportAgentUseCase(chatClient)

    private val _uiState = MutableStateFlow<AiRecognizeRunUiState>(AiRecognizeRunUiState.Idle)
    val uiState: StateFlow<AiRecognizeRunUiState> = _uiState.asStateFlow()

    private val _draftState = MutableStateFlow(AiRecognizeDraftUiState())
    val draftState: StateFlow<AiRecognizeDraftUiState> = _draftState.asStateFlow()

    private var activeJob: Job? = null
    private var pendingAnswerDeferred: CompletableDeferred<String>? = null
    private var runToken = 0L
    private var questionIdSeq = 0L
    private var toastTokenSeq = 0L
    private var attachmentItemIdsByToolId: Map<String, Long> = emptyMap()
    private val captionScheduler = AiOrbitCaptionScheduler(
        scope = viewModelScope,
        onEmit = ::onCaptionEmitted,
    )

    fun markIntroPlayed() {
        _draftState.update { if (it.hasPlayedIntro) it else it.copy(hasPlayedIntro = true) }
    }

    fun updateInputText(text: String) {
        _draftState.update { it.copy(inputText = text) }
    }

    fun addAttachments(additions: List<FloatingAttachmentItem>, nextId: Long) {
        if (additions.isEmpty()) return
        _draftState.update {
            it.copy(
                attachments = it.attachments + additions,
                nextAttachmentId = nextId,
            )
        }
    }

    fun removeAttachment(attachmentId: Long) {
        _draftState.update {
            it.copy(attachments = it.attachments.filterNot { item -> item.id == attachmentId })
        }
    }

    fun consumeTerminalToast(token: Long) {
        _draftState.update {
            if (it.terminalToastToken == token) it.copy(terminalToastToken = 0L) else it
        }
    }

    /**
     * 启动 AI 课表识别多轮对话，支持工具调用与挂起等待用户补充确认。
     */
    fun startRecognition(
        userInput: String,
        attachments: List<FloatingAttachmentItem>,
    ) {
        val sessionToken = ++runToken
        _draftState.update {
            it.copy(
                inOrbitStage = true,
                hasPlayedIntro = true,
                inputText = userInput,
                attachments = attachments,
                terminalToastToken = 0L,
            )
        }
        activeJob?.cancel()
        captionScheduler.reset()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null

        val mappedInputs = ArrayList<AiAttachmentInput>(attachments.size)
        val idMapping = HashMap<String, Long>(attachments.size)
        attachments.forEach { item ->
            val input = when (item) {
                is FloatingAttachmentItem.Photo -> AiAttachmentInput.Photo(uri = item.uri)
                is FloatingAttachmentItem.Document -> AiAttachmentInput.Document(
                    uri = item.uri,
                    displayName = item.displayName,
                    kind = item.kind,
                )
                is FloatingAttachmentItem.Note -> null
            } ?: return@forEach
            val toolAttachmentId = "att_${mappedInputs.size + 1}"
            mappedInputs += input
            idMapping[toolAttachmentId] = item.id
        }
        attachmentItemIdsByToolId = idMapping
        val toolbox = toolboxFactory(mappedInputs)

        _uiState.value = AiRecognizeRunUiState.Running()
        log(false, "[START] 开始 AI 课表识别对话（已启用系统提示词与实时 ask_user 交互问答），附件数=${mappedInputs.size}")

        activeJob = viewModelScope.launch {
            try {
                when (
                    val result = agentUseCase.run(
                        userInput = userInput,
                        toolbox = toolbox,
                        templateReader = templateReader,
                        userQuestionPrompter = AiUserQuestionPrompter { request ->
                            awaitUserQuestion(request)
                        },
                        onRoundLimitReached = { completedRounds, extensionStep ->
                            val prompt = roundLimitPromptBuilder(completedRounds, extensionStep)
                            val answer = awaitUserQuestion(
                                AiAskUserRequest(
                                    question = prompt.question,
                                    options = listOf(prompt.continueLabel, prompt.stopLabel),
                                    allowMultiple = false,
                                ),
                            )
                            isRoundLimitContinueAnswer(
                                answer = answer,
                                continueOptionLabel = prompt.continueLabel,
                                stopOptionLabel = prompt.stopLabel,
                            )
                        },
                        systemPrompt = AiImportSystemPrompt.build(),
                        includeVisualTool = true,
                        includeTemplateTool = true,
                        includeAskUserTool = true,
                        includeSubmitTool = true,
                        onAssistantSpeech = { speech ->
                            if (runToken != sessionToken) return@run
                            captionScheduler.showAssistantSpeech(speech)
                        },
                        onToolActivity = { activity ->
                            if (runToken != sessionToken) return@run
                            captionScheduler.enqueueTool(activity)
                        },
                        log = log,
                    )
                ) {
                    is AiImportRunResult.Replied -> {
                        val finalSpeech = AiImportAgentUseCase.sanitizeAssistantSpeech(result.reply)
                        val finalCaption = captionScheduler.finishWithSpeech(finalSpeech)
                        log(false, "[DONE] 对话结束，共 ${result.rounds} 轮")
                        _draftState.update { it.copy(terminalToastToken = ++toastTokenSeq) }
                        _uiState.value = AiRecognizeRunUiState.Done(
                            rounds = result.rounds,
                            replyPreview = result.reply.trim(),
                            orbitCaption = finalCaption,
                        )
                    }

                    is AiImportRunResult.Submitted -> {
                        val finalSpeech = AiImportAgentUseCase.sanitizeAssistantSpeech(result.reply)
                        val finalCaption = captionScheduler.finishWithSpeech(finalSpeech)
                        log(false, "[DONE] 已提交结构化结果，共 ${result.rounds} 轮")
                        _draftState.update { it.copy(terminalToastToken = ++toastTokenSeq) }
                        _uiState.value = AiRecognizeRunUiState.Done(
                            rounds = result.rounds,
                            replyPreview = result.reply.trim(),
                            orbitCaption = finalCaption,
                        )
                    }

                    is AiImportRunResult.StoppedByUser -> {
                        captionScheduler.reset()
                        attachmentItemIdsByToolId = emptyMap()
                        log(false, "[STOP] 已按用户选择停止识别（共 ${result.rounds} 轮）")
                        _draftState.update { it.copy(inOrbitStage = false, terminalToastToken = 0L) }
                        _uiState.value = AiRecognizeRunUiState.Idle
                    }

                    is AiImportRunResult.Failed -> {
                        captionScheduler.preemptForQuestion()
                        _draftState.update { it.copy(terminalToastToken = ++toastTokenSeq) }
                        _uiState.value = AiRecognizeRunUiState.Error(
                            message = result.error.message,
                            orbitCaption = captionScheduler.current,
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                log(false, "[CANCEL] 已取消当前 AI 请求")
                throw cancel
            }
        }
    }

    fun answerPendingQuestion(answer: String) {
        val trimmed = answer.trim()
        if (trimmed.isEmpty()) return
        val deferred = pendingAnswerDeferred ?: return
        pendingAnswerDeferred = null
        _uiState.value = AiRecognizeRunUiState.Running(
            orbitCaption = captionScheduler.current,
            pendingQuestion = null,
            focusedAttachmentItemId = null,
        )
        captionScheduler.showUserReply(trimmed)
        log(false, "[USER][ASK_REPLY] $trimmed")
        deferred.complete(trimmed)
    }

    fun cancelRecognition() {
        runToken++
        captionScheduler.reset()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null
        activeJob?.cancel()
        activeJob = null
        attachmentItemIdsByToolId = emptyMap()
        _draftState.update { it.copy(inOrbitStage = false, terminalToastToken = 0L) }
        _uiState.value = AiRecognizeRunUiState.Idle
    }

    private suspend fun awaitUserQuestion(request: AiAskUserRequest): String {
        captionScheduler.preemptForQuestion()
        val deferred = CompletableDeferred<String>()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = deferred
        val pending = AiPendingQuestion(
            id = ++questionIdSeq,
            request = request,
        )
        _uiState.value = AiRecognizeRunUiState.Running(
            orbitCaption = captionScheduler.current,
            pendingQuestion = pending,
            focusedAttachmentItemId = null,
        )
        return try {
            deferred.await()
        } finally {
            if (pendingAnswerDeferred === deferred) {
                pendingAnswerDeferred = null
            }
        }
    }

    private fun onCaptionEmitted(caption: AiOrbitCaption?) {
        val current = _uiState.value
        if (current is AiRecognizeRunUiState.Running && current.pendingQuestion == null) {
            val visualTool = (caption as? AiOrbitCaption.Tool)?.activity as? AiImportToolActivity.InspectingVisual
            val focusedId = resolveFocusedAttachmentItemId(caption)
            _uiState.value = AiRecognizeRunUiState.Running(
                orbitCaption = caption,
                pendingQuestion = null,
                focusedAttachmentItemId = focusedId,
                focusedCropBox = if (focusedId != null) visualTool?.cropBox else null,
            )
        }
    }

    private fun resolveFocusedAttachmentItemId(caption: AiOrbitCaption?): Long? {
        val tool = (caption as? AiOrbitCaption.Tool)?.activity ?: return null
        val toolAttachmentId = when (tool) {
            is AiImportToolActivity.ReadingDocument -> tool.attachmentId
            is AiImportToolActivity.InspectingVisual -> tool.attachmentId
            else -> null
        } ?: return null
        return attachmentItemIdsByToolId[toolAttachmentId]
    }
}

private val ENGLISH_STOP_WORD_REGEX =
    Regex("""\b(?:no|nope|nah|stop|cancel|quit|abort|end)\b""")
private val ENGLISH_CONTINUE_WORD_REGEX =
    Regex("""\b(?:yes|yep|yeah|ok|okay|continue|more|go|sure|another)\b""")

internal fun isRoundLimitContinueAnswer(
    answer: String,
    continueOptionLabel: String,
    stopOptionLabel: String? = null,
): Boolean {
    val normalized = answer.trim().lowercase()
    if (normalized.isEmpty()) return false
    if (stopOptionLabel != null && normalized == stopOptionLabel.trim().lowercase()) return false
    if (normalized == continueOptionLabel.trim().lowercase()) return true

    val zhStopPhrases = listOf(
        "不继续",
        "别继续",
        "不再",
        "不好",
        "不行",
        "不可以",
        "不是",
        "不加",
        "不要",
        "不用",
        "停止",
        "取消",
        "算了",
        "退出",
        "结束",
        "放弃",
    )
    if (zhStopPhrases.any { normalized.contains(it) }) return false
    if (ENGLISH_STOP_WORD_REGEX.containsMatchIn(normalized)) return false

    val zhContinuePhrases = listOf("继续", "再来", "再试", "增加", "好", "行", "可以", "是", "要")
    if (zhContinuePhrases.any { normalized.contains(it) }) return true
    return ENGLISH_CONTINUE_WORD_REGEX.containsMatchIn(normalized)
}

class AiRecognizeImportViewModelFactory(
    private val context: Context,
    private val chatClient: AiChatClient,
    private val templateReader: AiLessonTimeTemplateReader,
) : ViewModelProvider.Factory {

    private val appContext = context.applicationContext

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AiRecognizeImportViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return AiRecognizeImportViewModel(
                chatClient = chatClient,
                templateReader = templateReader,
                toolboxFactory = { inputs ->
                    AndroidAiAttachmentToolbox(
                        context = appContext,
                        inputs = inputs,
                    )
                },
                roundLimitPromptBuilder = { completedRounds, extensionStep ->
                    RoundLimitPrompt(
                        question = appContext.getString(
                            R.string.ai_recognize_round_limit_question,
                            completedRounds,
                            extensionStep,
                        ),
                        continueLabel = appContext.getString(
                            R.string.ai_recognize_round_limit_continue,
                            extensionStep,
                        ),
                        stopLabel = appContext.getString(R.string.ai_recognize_round_limit_stop),
                    )
                },
                log = ::writeChunkedLog,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }

    private fun writeChunkedLog(isError: Boolean, message: String) {
        if (message.length <= LOG_CHUNK_LIMIT) {
            emitLog(isError, message)
            return
        }
        val totalParts = (message.length + LOG_CHUNK_LIMIT - 1) / LOG_CHUNK_LIMIT
        var start = 0
        var partIndex = 1
        while (start < message.length) {
            val end = (start + LOG_CHUNK_LIMIT).coerceAtMost(message.length)
            emitLog(isError, "($partIndex/$totalParts) ${message.substring(start, end)}")
            start = end
            partIndex++
        }
    }

    private fun emitLog(isError: Boolean, chunk: String) {
        if (isError) {
            Log.w(LOG_TAG, chunk)
        } else {
            Log.i(LOG_TAG, chunk)
        }
    }

    private companion object {
        const val LOG_TAG = "AiRecognizeImport"
        const val LOG_CHUNK_LIMIT = 3_000
    }
}
