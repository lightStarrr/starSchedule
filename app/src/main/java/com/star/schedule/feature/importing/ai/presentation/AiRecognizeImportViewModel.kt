package com.star.schedule.feature.importing.ai.presentation

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.importing.ai.data.AiAttachmentInput
import com.star.schedule.feature.importing.ai.data.AndroidAiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.AiImportAgentUseCase
import com.star.schedule.feature.importing.ai.domain.AiImportRunResult
import com.star.schedule.feature.importing.ai.domain.AiImportSystemPrompt
import com.star.schedule.feature.importing.ai.domain.tool.AiAskUserRequest
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiUserQuestionPrompter
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AiPendingQuestion(
    val id: Long,
    val request: AiAskUserRequest,
)

sealed interface AiRecognizeRunUiState {
    val lastToolActivity: AiImportToolActivity? get() = null
    val pendingQuestion: AiPendingQuestion? get() = null
    val lastUserReply: String? get() = null

    data object Idle : AiRecognizeRunUiState
    data class Running(
        override val lastToolActivity: AiImportToolActivity? = null,
        override val pendingQuestion: AiPendingQuestion? = null,
        override val lastUserReply: String? = null,
    ) : AiRecognizeRunUiState

    data class Done(
        val rounds: Int,
        val replyPreview: String,
        override val lastToolActivity: AiImportToolActivity? = null,
        override val lastUserReply: String? = null,
    ) : AiRecognizeRunUiState

    data class Error(
        val message: String,
        override val lastToolActivity: AiImportToolActivity? = null,
        override val lastUserReply: String? = null,
    ) : AiRecognizeRunUiState
}

class AiRecognizeImportViewModel(
    private val appContext: Context,
    private val chatClient: AiChatClient,
    private val templateReader: AiLessonTimeTemplateReader,
    private val log: (isError: Boolean, message: String) -> Unit = { _, _ -> },
) : ViewModel() {

    private val agentUseCase = AiImportAgentUseCase(chatClient)

    private val _uiState = MutableStateFlow<AiRecognizeRunUiState>(AiRecognizeRunUiState.Idle)
    val uiState: StateFlow<AiRecognizeRunUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var pendingAnswerDeferred: CompletableDeferred<String>? = null
    private var questionIdSeq = 0L
    private var latestToolActivity: AiImportToolActivity? = null
    private var latestUserReply: String? = null

    /**
     * 启动 AI 课表识别多轮对话，支持工具调用与挂起等待用户补充确认。
     */
    fun startRecognition(
        userInput: String,
        attachments: List<FloatingAttachmentItem>,
    ) {
        activeJob?.cancel()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null

        val inputs = attachments.mapNotNull { item ->
            when (item) {
                is FloatingAttachmentItem.Photo -> AiAttachmentInput.Photo(uri = item.uri)
                is FloatingAttachmentItem.Document -> AiAttachmentInput.Document(
                    uri = item.uri,
                    displayName = item.displayName,
                    kind = item.kind,
                )
                is FloatingAttachmentItem.Note -> null
            }
        }
        val toolbox = AndroidAiAttachmentToolbox(
            context = appContext,
            inputs = inputs,
        )

        latestToolActivity = null
        latestUserReply = null
        _uiState.value = AiRecognizeRunUiState.Running()
        log(false, "[START] 开始 AI 课表识别对话（已启用系统提示词与实时 ask_user 交互问答），附件数=${inputs.size}")

        activeJob = viewModelScope.launch {
            try {
                when (
                    val result = agentUseCase.run(
                        userInput = userInput,
                        toolbox = toolbox,
                        templateReader = templateReader,
                        userQuestionPrompter = AiUserQuestionPrompter { request ->
                            val deferred = CompletableDeferred<String>()
                            pendingAnswerDeferred?.cancel()
                            pendingAnswerDeferred = deferred
                            val pending = AiPendingQuestion(
                                id = ++questionIdSeq,
                                request = request,
                            )
                            _uiState.value = AiRecognizeRunUiState.Running(
                                lastToolActivity = latestToolActivity,
                                pendingQuestion = pending,
                                lastUserReply = null,
                            )
                            try {
                                deferred.await()
                            } finally {
                                if (pendingAnswerDeferred === deferred) {
                                    pendingAnswerDeferred = null
                                }
                            }
                        },
                        systemPrompt = AiImportSystemPrompt.build(),
                        includeVisualTool = true,
                        includeTemplateTool = true,
                        includeAskUserTool = true,
                        includeSubmitTool = true,
                        onToolActivity = { activity ->
                            latestToolActivity = activity
                            latestUserReply = null
                            _uiState.value = AiRecognizeRunUiState.Running(
                                lastToolActivity = activity,
                                pendingQuestion = null,
                                lastUserReply = null,
                            )
                        },
                        log = log,
                    )
                ) {
                    is AiImportRunResult.Replied -> {
                        log(false, "[DONE] 对话结束，共 ${result.rounds} 轮")
                        _uiState.value = AiRecognizeRunUiState.Done(
                            rounds = result.rounds,
                            replyPreview = result.reply.trim(),
                            lastToolActivity = latestToolActivity,
                            lastUserReply = latestUserReply,
                        )
                    }

                    is AiImportRunResult.Submitted -> {
                        log(false, "[DONE] 已提交结构化结果，共 ${result.rounds} 轮")
                        _uiState.value = AiRecognizeRunUiState.Done(
                            rounds = result.rounds,
                            replyPreview = result.reply.trim(),
                            lastToolActivity = latestToolActivity,
                            lastUserReply = latestUserReply,
                        )
                    }

                    is AiImportRunResult.Failed -> {
                        _uiState.value = AiRecognizeRunUiState.Error(
                            message = result.error.message,
                            lastToolActivity = latestToolActivity,
                            lastUserReply = latestUserReply,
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
        latestUserReply = trimmed
        latestToolActivity = null
        _uiState.value = AiRecognizeRunUiState.Running(
            lastToolActivity = null,
            pendingQuestion = null,
            lastUserReply = trimmed,
        )
        log(false, "[USER][ASK_REPLY] $trimmed")
        deferred.complete(trimmed)
    }

    fun cancelRecognition() {
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null
        activeJob?.cancel()
        activeJob = null
        latestToolActivity = null
        latestUserReply = null
        _uiState.value = AiRecognizeRunUiState.Idle
    }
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
                appContext = appContext,
                chatClient = chatClient,
                templateReader = templateReader,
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
