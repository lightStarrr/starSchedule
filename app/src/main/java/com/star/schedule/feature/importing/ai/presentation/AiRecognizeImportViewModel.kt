package com.star.schedule.feature.importing.ai.presentation

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.star.schedule.R
import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.importing.ai.data.AiAttachmentInput
import com.star.schedule.feature.importing.ai.data.AndroidAiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.AiImportAgentUseCase
import com.star.schedule.feature.importing.ai.domain.AiImportRunResult
import com.star.schedule.feature.importing.ai.domain.AiImportSystemPrompt
import com.star.schedule.feature.importing.ai.domain.AiTrackedPreviewCourse
import com.star.schedule.feature.importing.ai.domain.buildPreviewRevisionPromptWithManualEdits
import com.star.schedule.feature.importing.ai.domain.normalizeEditedPreviewCourse
import com.star.schedule.feature.importing.ai.domain.tool.AiAskUserRequest
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import com.star.schedule.feature.importing.ai.domain.tool.AiRecognizedTimetable
import com.star.schedule.feature.importing.ai.domain.tool.AiUserQuestionPrompter
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentItem
import com.star.schedule.feature.importing.sharecode.domain.ImportedCourse
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetableWriter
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

sealed interface AiRecognizeToastMessage {
    data class Done(val rounds: Int) : AiRecognizeToastMessage
    data class Failed(val message: String) : AiRecognizeToastMessage
    data object SaveFailed : AiRecognizeToastMessage
}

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
        val isRevisingFromPreview: Boolean = false,
    ) : AiRecognizeRunUiState

    data class PreviewReady(
        val sessionId: Long,
        val timetable: AiRecognizedTimetable,
        val rounds: Int,
        val summarySpeech: String? = null,
        val isApplying: Boolean = false,
    ) : AiRecognizeRunUiState

    data class Accepted(
        val timetableId: Long,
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
    val revealedPreviewSessionId: Long = 0L,
    val terminalToastToken: Long = 0L,
    val terminalToast: AiRecognizeToastMessage? = null,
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
    private val timetableWriter: ImportedTimetableWriter = ImportedTimetableWriter { 1L },
    private val selectTimetable: suspend (Long) -> Unit = {},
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
    private var previewSessionSeq = 0L
    private var toastTokenSeq = 0L
    private var attachmentItemIdsByToolId: Map<String, Long> = emptyMap()
    private var activeToolbox: AiAttachmentToolbox? = null
    private var lastSubmittedTimetable: AiRecognizedTimetable? = null
    private var lastAiBaselinePlan: ImportedTimetablePlan? = null
    private var trackedPreviewCourses: MutableList<AiTrackedPreviewCourse> = mutableListOf()
    private var lastSubmittedHistory: List<AiChatMessage> = emptyList()
    private var lastSubmittedSummarySpeech: String? = null
    private var lastSubmittedSessionId: Long = 0L
    private var lastSubmittedRounds: Int = 0

    private val captionScheduler = AiOrbitCaptionScheduler(
        scope = viewModelScope,
        onEmit = ::onCaptionEmitted,
    )

    fun markIntroPlayed() {
        _draftState.update { if (it.hasPlayedIntro) it else it.copy(hasPlayedIntro = true) }
    }

    fun markPreviewRevealed(sessionId: Long) {
        _draftState.update {
            if (it.revealedPreviewSessionId == sessionId) {
                it
            } else {
                it.copy(revealedPreviewSessionId = sessionId)
            }
        }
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
            if (it.terminalToastToken == token) {
                it.copy(terminalToastToken = 0L, terminalToast = null)
            } else {
                it
            }
        }
    }

    private fun emitToast(toast: AiRecognizeToastMessage) {
        _draftState.update {
            it.copy(
                terminalToastToken = ++toastTokenSeq,
                terminalToast = toast,
            )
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
                revealedPreviewSessionId = 0L,
                terminalToastToken = 0L,
                terminalToast = null,
            )
        }
        activeJob?.cancel()
        captionScheduler.reset()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null
        lastSubmittedTimetable = null
        lastAiBaselinePlan = null
        trackedPreviewCourses.clear()
        lastSubmittedHistory = emptyList()
        lastSubmittedSummarySpeech = null
        lastSubmittedSessionId = 0L
        lastSubmittedRounds = 0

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
        activeToolbox = toolbox

        _uiState.value = AiRecognizeRunUiState.Running(isRevisingFromPreview = false)
        log(false, "[START] 开始 AI 课表识别对话（已启用系统提示词与实时 ask_user 交互问答），附件数=${mappedInputs.size}")

        launchAgentLoop(
            sessionToken = sessionToken,
            promptInput = userInput,
            toolbox = toolbox,
            existingHistory = null,
            isRevisingFromPreview = false,
        )
    }

    /**
     * 在预览底部弹窗中直接手动修改某门课程信息并实时刷新预览课表；
     * 改动会被记录，若用户随后继续让 AI 修改课表，会自动同步给 AI。
     */
    fun updatePreviewCourse(
        courseIndex: Int,
        updatedCourse: ImportedCourse,
    ): Boolean {
        val preview = _uiState.value as? AiRecognizeRunUiState.PreviewReady ?: return false
        if (preview.isApplying) return false
        val currentPlan = preview.timetable.plan
        if (courseIndex !in currentPlan.courses.indices) return false

        val normalized = normalizeEditedPreviewCourse(updatedCourse)
        if (normalized.name.isEmpty() || normalized.periods.isEmpty() || normalized.weeks.isEmpty()) {
            return false
        }

        ensureTrackedCoursesInitialized(currentPlan)
        if (courseIndex !in trackedPreviewCourses.indices) return false
        trackedPreviewCourses[courseIndex] = trackedPreviewCourses[courseIndex].copy(course = normalized)

        val updatedPlan = currentPlan.copy(courses = trackedPreviewCourses.map { it.course })
        val updatedTimetable = preview.timetable.copy(plan = updatedPlan)
        lastSubmittedTimetable = updatedTimetable
        _uiState.value = preview.copy(timetable = updatedTimetable)
        log(false, "[MANUAL_EDIT] 用户手动修改了课程 #$courseIndex -> ${normalized.name}")
        return true
    }

    /**
     * 在预览底部弹窗中手动删除某门上课时段（至少保留 1 门课程以保证课表有效）。
     */
    fun deletePreviewCourse(courseIndex: Int): Boolean {
        val preview = _uiState.value as? AiRecognizeRunUiState.PreviewReady ?: return false
        if (preview.isApplying) return false
        val currentPlan = preview.timetable.plan
        if (currentPlan.courses.size <= 1 || courseIndex !in currentPlan.courses.indices) {
            return false
        }

        ensureTrackedCoursesInitialized(currentPlan)
        if (courseIndex !in trackedPreviewCourses.indices) return false
        val removed = trackedPreviewCourses.removeAt(courseIndex)

        val updatedPlan = currentPlan.copy(courses = trackedPreviewCourses.map { it.course })
        val updatedTimetable = preview.timetable.copy(plan = updatedPlan)
        lastSubmittedTimetable = updatedTimetable
        _uiState.value = preview.copy(timetable = updatedTimetable)
        log(false, "[MANUAL_DELETE] 用户手动删除了课程 #$courseIndex (${removed.course.name})")
        return true
    }

    private fun ensureTrackedCoursesInitialized(plan: ImportedTimetablePlan) {
        if (lastAiBaselinePlan == null) {
            lastAiBaselinePlan = plan
        }
        if (trackedPreviewCourses.size != plan.courses.size) {
            trackedPreviewCourses = plan.courses.mapIndexedTo(mutableListOf()) { idx, c ->
                AiTrackedPreviewCourse(baselineIndex = idx, course = c)
            }
        }
    }

    /**
     * 在课表预览页提交修改意见，携带上一轮完整对话与工具上下文继续调整课表；
     * 若用户此前在预览页做过手动修改，会自动将手动改动明细与当前最新课表快照附带告知 AI。
     */
    fun submitPreviewRevision(feedback: String) {
        val trimmed = feedback.trim()
        if (trimmed.isEmpty()) return
        val currentPreview = _uiState.value as? AiRecognizeRunUiState.PreviewReady
        if (currentPreview?.isApplying == true) return
        val toolbox = activeToolbox ?: toolboxFactory(emptyList()).also { activeToolbox = it }

        val activePlan = (currentPreview?.timetable ?: lastSubmittedTimetable)?.plan
        val promptForAi = if (activePlan != null) {
            ensureTrackedCoursesInitialized(activePlan)
            buildPreviewRevisionPromptWithManualEdits(
                userFeedback = trimmed,
                baselinePlan = lastAiBaselinePlan,
                currentPlan = activePlan,
                trackedCourses = trackedPreviewCourses,
            )
        } else {
            trimmed
        }

        val sessionToken = ++runToken
        activeJob?.cancel()
        captionScheduler.reset()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null

        _draftState.update {
            it.copy(
                inOrbitStage = true,
                terminalToastToken = 0L,
                terminalToast = null,
            )
        }
        captionScheduler.showUserReply(trimmed)
        _uiState.value = AiRecognizeRunUiState.Running(
            orbitCaption = captionScheduler.current,
            isRevisingFromPreview = true,
        )
        log(false, "[REVISION] 用户提交课表修改意见：$trimmed")

        launchAgentLoop(
            sessionToken = sessionToken,
            promptInput = promptForAi,
            toolbox = toolbox,
            existingHistory = lastSubmittedHistory.takeIf { it.isNotEmpty() },
            isRevisingFromPreview = true,
        )
    }

    /**
     * 确认接受当前识别出的课表：写入数据库、切换为当前课表并通知页面完成退出。
     */
    fun acceptRecognizedTimetable() {
        val preview = _uiState.value as? AiRecognizeRunUiState.PreviewReady ?: return
        if (preview.isApplying) return

        _uiState.value = preview.copy(isApplying = true)
        viewModelScope.launch {
            runCatching {
                val newTimetableId = timetableWriter.write(preview.timetable.plan)
                selectTimetable(newTimetableId)
                newTimetableId
            }.onSuccess { timetableId ->
                log(false, "[ACCEPTED] 课表已落库并切换为当前课表，timetableId=$timetableId")
                _uiState.value = AiRecognizeRunUiState.Accepted(timetableId = timetableId)
            }.onFailure { error ->
                log(true, "[ACCEPT_ERROR] 保存识别课表失败: ${error.message}")
                _uiState.value = preview.copy(isApplying = false)
                emitToast(AiRecognizeToastMessage.SaveFailed)
            }
        }
    }

    private fun launchAgentLoop(
        sessionToken: Long,
        promptInput: String,
        toolbox: AiAttachmentToolbox,
        existingHistory: List<AiChatMessage>?,
        isRevisingFromPreview: Boolean,
    ) {
        activeJob = viewModelScope.launch {
            try {
                when (
                    val result = agentUseCase.run(
                        userInput = promptInput,
                        toolbox = toolbox,
                        templateReader = templateReader,
                        userQuestionPrompter = AiUserQuestionPrompter { request ->
                            awaitUserQuestion(request, isRevisingFromPreview = isRevisingFromPreview)
                        },
                        onRoundLimitReached = { completedRounds, extensionStep ->
                            val prompt = roundLimitPromptBuilder(completedRounds, extensionStep)
                            val answer = awaitUserQuestion(
                                AiAskUserRequest(
                                    question = prompt.question,
                                    options = listOf(prompt.continueLabel, prompt.stopLabel),
                                    allowMultiple = false,
                                ),
                                isRevisingFromPreview = isRevisingFromPreview,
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
                        existingHistory = existingHistory,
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
                    is AiImportRunResult.Submitted -> {
                        val finalSpeech = AiImportAgentUseCase.sanitizeAssistantSpeech(result.reply)
                        captionScheduler.reset()
                        val newSessionId = ++previewSessionSeq
                        lastSubmittedTimetable = result.timetable
                        lastAiBaselinePlan = result.timetable.plan
                        trackedPreviewCourses = result.timetable.plan.courses.mapIndexedTo(mutableListOf()) { idx, c ->
                            AiTrackedPreviewCourse(baselineIndex = idx, course = c)
                        }
                        lastSubmittedHistory = result.sessionHistory
                        lastSubmittedSummarySpeech = finalSpeech
                        lastSubmittedSessionId = newSessionId
                        lastSubmittedRounds = result.rounds
                        log(false, "[DONE] 已提交结构化课表进入极光凝结预览，共 ${result.rounds} 轮")
                        _uiState.value = AiRecognizeRunUiState.PreviewReady(
                            sessionId = newSessionId,
                            timetable = result.timetable,
                            rounds = result.rounds,
                            summarySpeech = finalSpeech,
                        )
                    }

                    is AiImportRunResult.Replied -> {
                        val finalSpeech = AiImportAgentUseCase.sanitizeAssistantSpeech(result.reply)
                        val previousTimetable = lastSubmittedTimetable
                        if (isRevisingFromPreview && previousTimetable != null) {
                            captionScheduler.reset()
                            lastSubmittedSummarySpeech = finalSpeech ?: lastSubmittedSummarySpeech
                            _uiState.value = AiRecognizeRunUiState.PreviewReady(
                                sessionId = lastSubmittedSessionId,
                                timetable = previousTimetable,
                                rounds = lastSubmittedRounds + result.rounds,
                                summarySpeech = lastSubmittedSummarySpeech,
                            )
                        } else {
                            val finalCaption = captionScheduler.finishWithSpeech(finalSpeech)
                            log(false, "[DONE] 对话结束，共 ${result.rounds} 轮")
                            emitToast(AiRecognizeToastMessage.Done(result.rounds))
                            _uiState.value = AiRecognizeRunUiState.Done(
                                rounds = result.rounds,
                                replyPreview = result.reply.trim(),
                                orbitCaption = finalCaption,
                            )
                        }
                    }

                    is AiImportRunResult.StoppedByUser -> {
                        val previousTimetable = lastSubmittedTimetable
                        captionScheduler.reset()
                        if (isRevisingFromPreview && previousTimetable != null) {
                            _uiState.value = AiRecognizeRunUiState.PreviewReady(
                                sessionId = lastSubmittedSessionId,
                                timetable = previousTimetable,
                                rounds = lastSubmittedRounds,
                                summarySpeech = lastSubmittedSummarySpeech,
                            )
                        } else {
                            attachmentItemIdsByToolId = emptyMap()
                            activeToolbox = null
                            log(false, "[STOP] 已按用户选择停止识别（共 ${result.rounds} 轮）")
                            _draftState.update {
                                it.copy(
                                    inOrbitStage = false,
                                    terminalToastToken = 0L,
                                    terminalToast = null,
                                )
                            }
                            _uiState.value = AiRecognizeRunUiState.Idle
                        }
                    }

                    is AiImportRunResult.Failed -> {
                        val previousTimetable = lastSubmittedTimetable
                        emitToast(AiRecognizeToastMessage.Failed(result.error.message))
                        if (isRevisingFromPreview && previousTimetable != null) {
                            captionScheduler.reset()
                            _uiState.value = AiRecognizeRunUiState.PreviewReady(
                                sessionId = lastSubmittedSessionId,
                                timetable = previousTimetable,
                                rounds = lastSubmittedRounds,
                                summarySpeech = lastSubmittedSummarySpeech,
                            )
                        } else {
                            captionScheduler.preemptForQuestion()
                            _uiState.value = AiRecognizeRunUiState.Error(
                                message = result.error.message,
                                orbitCaption = captionScheduler.current,
                            )
                        }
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
        val revising = (_uiState.value as? AiRecognizeRunUiState.Running)?.isRevisingFromPreview == true
        _uiState.value = AiRecognizeRunUiState.Running(
            orbitCaption = captionScheduler.current,
            pendingQuestion = null,
            focusedAttachmentItemId = null,
            isRevisingFromPreview = revising,
        )
        captionScheduler.showUserReply(trimmed)
        log(false, "[USER][ASK_REPLY] $trimmed")
        deferred.complete(trimmed)
    }

    fun cancelRecognition() {
        val current = _uiState.value
        if (current is AiRecognizeRunUiState.PreviewReady && current.isApplying) return
        runToken++
        captionScheduler.reset()
        pendingAnswerDeferred?.cancel()
        pendingAnswerDeferred = null
        activeJob?.cancel()
        activeJob = null
        attachmentItemIdsByToolId = emptyMap()
        activeToolbox = null
        lastSubmittedTimetable = null
        lastAiBaselinePlan = null
        trackedPreviewCourses.clear()
        lastSubmittedHistory = emptyList()
        lastSubmittedSummarySpeech = null
        lastSubmittedSessionId = 0L
        lastSubmittedRounds = 0
        _draftState.update {
            it.copy(
                inOrbitStage = false,
                revealedPreviewSessionId = 0L,
                terminalToastToken = 0L,
                terminalToast = null,
            )
        }
        _uiState.value = AiRecognizeRunUiState.Idle
    }

    private suspend fun awaitUserQuestion(
        request: AiAskUserRequest,
        isRevisingFromPreview: Boolean,
    ): String {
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
            isRevisingFromPreview = isRevisingFromPreview,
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
                isRevisingFromPreview = current.isRevisingFromPreview,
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
    private val timetableWriter: ImportedTimetableWriter,
    private val selectTimetable: suspend (Long) -> Unit,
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
                timetableWriter = timetableWriter,
                selectTimetable = selectTimetable,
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
