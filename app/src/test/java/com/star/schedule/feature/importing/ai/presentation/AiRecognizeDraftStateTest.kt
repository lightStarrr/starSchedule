package com.star.schedule.feature.importing.ai.presentation

import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMeta
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiTokenUsage
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentMeta
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolDefinitions
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateDetail
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateSummary
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import com.star.schedule.feature.importing.ai.domain.tool.AiReadDocumentResult
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderVisualResult
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentItem
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiRecognizeDraftStateTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `draft state preserves input text, attachments, intro flag and next id across edits`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        assertFalse(viewModel.draftState.value.hasPlayedIntro)
        assertFalse(viewModel.draftState.value.inOrbitStage)

        viewModel.markIntroPlayed()
        viewModel.updateInputText("周一1-2节 高等数学")
        val note1 = FloatingAttachmentItem.Note(
            id = 1L,
            slotIndex = 0,
            tiltDeg = -2f,
            previewText = "备注1",
        )
        val note2 = FloatingAttachmentItem.Note(
            id = 2L,
            slotIndex = 1,
            tiltDeg = 3f,
            previewText = "备注2",
        )
        viewModel.addAttachments(listOf(note1, note2), nextId = 3L)

        assertEquals("周一1-2节 高等数学", viewModel.draftState.value.inputText)
        assertEquals(listOf(1L, 2L), viewModel.draftState.value.attachments.map { it.id })
        assertEquals(3L, viewModel.draftState.value.nextAttachmentId)
        assertTrue(viewModel.draftState.value.hasPlayedIntro)

        viewModel.removeAttachment(1L)
        assertEquals(listOf(2L), viewModel.draftState.value.attachments.map { it.id })
        assertEquals(3L, viewModel.draftState.value.nextAttachmentId)
    }

    @Test
    fun `recognition completion emits one-shot toast token and cancellation preserves user draft`() =
        runTest(dispatcher) {
            val viewModel = createViewModel(
                scriptedResponses = listOf(
                    listOf(
                        AiChatStreamEvent.Meta(AiChatMeta("id-1", "qwen", "qwen", "req-1")),
                        AiChatStreamEvent.ContentDelta("已整理好回复。"),
                        AiChatStreamEvent.Completed(
                            finishReason = "stop",
                            usage = AiTokenUsage(12, 6, 18),
                            requestId = "req-1",
                        ),
                    ),
                ),
            )
            val note = FloatingAttachmentItem.Note(
                id = 5L,
                slotIndex = 0,
                tiltDeg = 1.5f,
                previewText = "补充说明",
            )

            viewModel.startRecognition(
                userInput = "帮我识别这份课表",
                attachments = listOf(note),
            )
            assertTrue(viewModel.draftState.value.inOrbitStage)
            assertTrue(viewModel.draftState.value.hasPlayedIntro)

            advanceUntilIdle()
            assertTrue(viewModel.uiState.value is AiRecognizeRunUiState.Done)
            val token = viewModel.draftState.value.terminalToastToken
            assertTrue("Expected positive toast token, got $token", token > 0L)

            viewModel.consumeTerminalToast(token + 99L)
            assertEquals(token, viewModel.draftState.value.terminalToastToken)
            viewModel.consumeTerminalToast(token)
            assertEquals(0L, viewModel.draftState.value.terminalToastToken)

            viewModel.cancelRecognition()
            assertFalse(viewModel.draftState.value.inOrbitStage)
            assertEquals("帮我识别这份课表", viewModel.draftState.value.inputText)
            assertEquals(listOf(5L), viewModel.draftState.value.attachments.map { it.id })
        }

    @Test
    fun `submitted timetable enters PreviewReady, supports multi-turn revision, recovers on failed revision and accepts`() =
        runTest(dispatcher) {
            val writtenPlans = ArrayList<ImportedTimetablePlan>()
            val selectedIds = ArrayList<Long>()
            val capturedRequests = ArrayList<AiChatRequest>()

            val submitJsonV1 = """
                {
                  "timetable_name": "2026秋课表",
                  "lesson_times": [
                    {"period": 1, "start_time": "08:00", "end_time": "08:45"},
                    {"period": 2, "start_time": "08:55", "end_time": "09:40"}
                  ],
                  "courses": [
                    {"name": "高等数学A", "location": "一教204", "teacher": "张老师", "day_of_week": 1, "periods": [1, 2], "weeks": [1, 2, 3, 4]}
                  ]
                }
            """.trimIndent()

            val submitJsonV2 = """
                {
                  "timetable_name": "2026秋课表",
                  "lesson_times": [
                    {"period": 1, "start_time": "08:00", "end_time": "08:45"},
                    {"period": 2, "start_time": "08:55", "end_time": "09:40"}
                  ],
                  "courses": [
                    {"name": "高等数学A", "location": "一教302", "teacher": "张老师", "day_of_week": 1, "periods": [1, 2], "weeks": [1, 2, 3, 4]}
                  ]
                }
            """.trimIndent()

            val viewModel = createViewModel(
                scriptedResponses = listOf(
                    // 第 1 次：提交初始识别课表
                    listOf(
                        AiChatStreamEvent.ContentDelta("整理好啦，请核对。"),
                        AiChatStreamEvent.Completed(
                            finishReason = "tool_calls",
                            requestId = "req-1",
                            toolCalls = listOf(
                                AiToolCall(
                                    id = "call_sub_1",
                                    function = AiToolCallFunction(
                                        name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                                        arguments = submitJsonV1,
                                    ),
                                ),
                            ),
                        ),
                    ),
                    // 第 2 次：按用户修改意见更新教室并重新提交
                    listOf(
                        AiChatStreamEvent.ContentDelta("已将高数教室改为一教302。"),
                        AiChatStreamEvent.Completed(
                            finishReason = "tool_calls",
                            requestId = "req-2",
                            toolCalls = listOf(
                                AiToolCall(
                                    id = "call_sub_2",
                                    function = AiToolCallFunction(
                                        name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                                        arguments = submitJsonV2,
                                    ),
                                ),
                            ),
                        ),
                    ),
                    // 第 3 次：模拟网络报错，验证回退到上一版 PreviewReady 不丢课表
                    listOf(
                        AiChatStreamEvent.Failed(AiChatError.Network("网络超时")),
                    ),
                ),
                onRequest = { capturedRequests += it },
                onWriteTimetable = { plan ->
                    writtenPlans += plan
                    77L
                },
                onSelectTimetable = { selectedIds += it },
            )

            viewModel.startRecognition(userInput = "周一1-2节高数", attachments = emptyList())
            advanceUntilIdle()

            val preview1 = viewModel.uiState.value as AiRecognizeRunUiState.PreviewReady
            assertEquals(1L, preview1.sessionId)
            assertEquals("一教204", preview1.timetable.plan.courses.single().location)
            viewModel.markPreviewRevealed(preview1.sessionId)
            assertEquals(1L, viewModel.draftState.value.revealedPreviewSessionId)

            // 提出修改意见 -> 携带完整上下文续接会话并产出 sessionId = 2 的新预览
            viewModel.submitPreviewRevision("把高数改到一教302")
            advanceUntilIdle()

            val preview2 = viewModel.uiState.value as AiRecognizeRunUiState.PreviewReady
            assertEquals(2L, preview2.sessionId)
            assertEquals("一教302", preview2.timetable.plan.courses.single().location)
            assertTrue(
                "Expected revision request to carry previous submit_timetable tool history",
                capturedRequests[1].messages.size >= 4,
            )

            // 若再次修改遇到网络异常，保留已识别的 preview2 并弹出单次错误提示
            viewModel.submitPreviewRevision("把周数改成1-16周")
            advanceUntilIdle()
            val recovered = viewModel.uiState.value as AiRecognizeRunUiState.PreviewReady
            assertEquals(2L, recovered.sessionId)
            assertEquals("一教302", recovered.timetable.plan.courses.single().location)
            assertTrue(viewModel.draftState.value.terminalToast is AiRecognizeToastMessage.Failed)

            // 点击接受课表 -> 写入数据库、切换当前课表并进入 Accepted
            viewModel.acceptRecognizedTimetable()
            advanceUntilIdle()
            val accepted = viewModel.uiState.value as AiRecognizeRunUiState.Accepted
            assertEquals(77L, accepted.timetableId)
            assertEquals(listOf("一教302"), writtenPlans.map { it.courses.single().location })
            assertEquals(listOf(77L), selectedIds)
        }

    @Test
    fun `manual course edit and delete update preview immediately and inform AI during next revision`() =
        runTest(dispatcher) {
            val capturedRequests = ArrayList<AiChatRequest>()
            val submitJsonInitial = """
                {
                  "timetable_name": "2026秋课表",
                  "lesson_times": [
                    {"period": 1, "start_time": "08:00", "end_time": "08:45"},
                    {"period": 2, "start_time": "08:55", "end_time": "09:40"}
                  ],
                  "courses": [
                    {"name": "高等数学A", "location": "一教204", "teacher": "张老师", "day_of_week": 1, "periods": [1, 2], "weeks": [1, 2, 3, 4]},
                    {"name": "大学物理", "location": "二教101", "teacher": "李老师", "day_of_week": 1, "periods": [1, 2], "weeks": [5, 6, 7, 8]},
                    {"name": "冗余选修", "location": "三教101", "teacher": "赵老师", "day_of_week": 2, "periods": [1, 2], "weeks": [1, 2]}
                  ]
                }
            """.trimIndent()

            val submitJsonAfterAi = """
                {
                  "timetable_name": "2026秋课表",
                  "lesson_times": [
                    {"period": 1, "start_time": "08:00", "end_time": "08:45"},
                    {"period": 2, "start_time": "08:55", "end_time": "09:40"}
                  ],
                  "courses": [
                    {"name": "高等数学A", "location": "五教502", "teacher": "张老师", "day_of_week": 1, "periods": [1, 2], "weeks": [1, 2, 3, 4]},
                    {"name": "大学物理", "location": "二教101", "teacher": "李老师", "day_of_week": 5, "periods": [1, 2], "weeks": [5, 6, 7, 8]}
                  ]
                }
            """.trimIndent()

            val viewModel = createViewModel(
                scriptedResponses = listOf(
                    listOf(
                        AiChatStreamEvent.Completed(
                            finishReason = "tool_calls",
                            requestId = "req-init",
                            toolCalls = listOf(
                                AiToolCall(
                                    id = "call_1",
                                    function = AiToolCallFunction(
                                        name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                                        arguments = submitJsonInitial,
                                    ),
                                ),
                            ),
                        ),
                    ),
                    listOf(
                        AiChatStreamEvent.Completed(
                            finishReason = "tool_calls",
                            requestId = "req-rev",
                            toolCalls = listOf(
                                AiToolCall(
                                    id = "call_2",
                                    function = AiToolCallFunction(
                                        name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                                        arguments = submitJsonAfterAi,
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                onRequest = { capturedRequests += it },
            )

            viewModel.startRecognition(userInput = "识别课表", attachments = emptyList())
            advanceUntilIdle()

            val initialPreview = viewModel.uiState.value as AiRecognizeRunUiState.PreviewReady
            assertEquals(1L, initialPreview.sessionId)
            assertEquals(3, initialPreview.timetable.plan.courses.size)

            // 1. 用户手动将高数地点改为「五教502」，并删除「冗余选修」
            val mathCourse = initialPreview.timetable.plan.courses[0]
            assertTrue(viewModel.updatePreviewCourse(0, mathCourse.copy(location = "五教502")))
            assertTrue(viewModel.deletePreviewCourse(2))

            val editedPreview = viewModel.uiState.value as AiRecognizeRunUiState.PreviewReady
            // 保持同一 sessionId 原地平滑刷新预览，不触发重新飞入爆炸
            assertEquals(1L, editedPreview.sessionId)
            assertEquals(listOf("高等数学A", "大学物理"), editedPreview.timetable.plan.courses.map { it.name })
            assertEquals("五教502", editedPreview.timetable.plan.courses[0].location)

            // 2. 接着让 AI 把大学物理改到周五 -> 发给 AI 的消息必须包含手动改过的五教502和已删除的冗余选修
            viewModel.submitPreviewRevision("把大学物理改到周五")
            val runningCaption = (viewModel.uiState.value as AiRecognizeRunUiState.Running).orbitCaption
            assertEquals(AiOrbitCaption.UserReply("把大学物理改到周五"), runningCaption)

            advanceUntilIdle()
            val sentUserMsg = capturedRequests[1].messages.last().content
            assertTrue(
                "Expected manual edit context in AI prompt, got: $sentUserMsg",
                sentUserMsg.contains("地点由「一教204」改为「五教502」") &&
                    sentUserMsg.contains("删除了课程：「冗余选修」") &&
                    sentUserMsg.endsWith("把大学物理改到周五"),
            )
        }

    private fun createViewModel(
        scriptedResponses: List<List<AiChatStreamEvent>> = emptyList(),
        onRequest: (AiChatRequest) -> Unit = {},
        onWriteTimetable: suspend (ImportedTimetablePlan) -> Long = { 1L },
        onSelectTimetable: suspend (Long) -> Unit = {},
    ): AiRecognizeImportViewModel {
        var callIndex = 0
        val fakeClient = object : AiChatClient {
            override suspend fun complete(request: AiChatRequest): AiChatResult {
                throw UnsupportedOperationException("unused in stream test")
            }

            override fun stream(request: AiChatRequest): Flow<AiChatStreamEvent> = flow {
                onRequest(request)
                val events = scriptedResponses.getOrNull(callIndex++).orEmpty()
                events.forEach { emit(it) }
            }
        }
        val emptyToolbox = object : AiAttachmentToolbox {
            override suspend fun listAttachments(): List<AiAttachmentMeta> = emptyList()
            override suspend fun readDocument(
                attachmentId: String,
                sheetName: String?,
                offsetChars: Int,
                maxChars: Int,
            ): AiReadDocumentResult = AiReadDocumentResult.Error("none")

            override suspend fun renderVisualPages(
                attachmentId: String,
                pages: List<Int>?,
                cropBox: AiNormalizedCropBox?,
            ): AiRenderVisualResult = AiRenderVisualResult.Error("none")
        }
        val emptyTemplateReader = object : AiLessonTimeTemplateReader {
            override suspend fun listTemplates(): List<AiLessonTimeTemplateSummary> = emptyList()
            override suspend fun getTemplate(
                templateId: Long?,
                templateName: String?,
            ): AiLessonTimeTemplateDetail? = null
        }
        return AiRecognizeImportViewModel(
            chatClient = fakeClient,
            templateReader = emptyTemplateReader,
            toolboxFactory = { emptyToolbox },
            roundLimitPromptBuilder = { rounds, step ->
                RoundLimitPrompt(
                    question = "已运行 $rounds 轮，是否继续 $step 轮？",
                    continueLabel = "继续",
                    stopLabel = "停止",
                )
            },
            timetableWriter = { plan -> onWriteTimetable(plan) },
            selectTimetable = onSelectTimetable,
        )
    }
}
