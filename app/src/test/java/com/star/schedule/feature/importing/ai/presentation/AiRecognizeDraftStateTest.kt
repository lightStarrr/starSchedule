package com.star.schedule.feature.importing.ai.presentation

import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMeta
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiTokenUsage
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentMeta
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateDetail
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateReader
import com.star.schedule.feature.importing.ai.domain.tool.AiLessonTimeTemplateSummary
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import com.star.schedule.feature.importing.ai.domain.tool.AiReadDocumentResult
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderVisualResult
import com.star.schedule.feature.importing.ai.presentation.components.FloatingAttachmentItem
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
                events = listOf(
                    AiChatStreamEvent.Meta(AiChatMeta("id-1", "qwen", "qwen", "req-1")),
                    AiChatStreamEvent.ContentDelta("已整理好课表结果。"),
                    AiChatStreamEvent.Completed(
                        finishReason = "stop",
                        usage = AiTokenUsage(12, 6, 18),
                        requestId = "req-1",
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

            // 旧的或不匹配的 token 不应误消掉当前提示，消费一次后旋转重建不再重复弹 Toast。
            viewModel.consumeTerminalToast(token + 99L)
            assertEquals(token, viewModel.draftState.value.terminalToastToken)
            viewModel.consumeTerminalToast(token)
            assertEquals(0L, viewModel.draftState.value.terminalToastToken)

            // 用户取消回到输入舞台时，保留刚才填写的文本与附件以便修改重试。
            viewModel.cancelRecognition()
            assertFalse(viewModel.draftState.value.inOrbitStage)
            assertEquals("帮我识别这份课表", viewModel.draftState.value.inputText)
            assertEquals(listOf(5L), viewModel.draftState.value.attachments.map { it.id })
        }

    private fun createViewModel(
        events: List<AiChatStreamEvent> = emptyList(),
    ): AiRecognizeImportViewModel {
        val fakeClient = object : AiChatClient {
            override suspend fun complete(request: AiChatRequest): AiChatResult {
                throw UnsupportedOperationException("unused in stream test")
            }

            override fun stream(request: AiChatRequest): Flow<AiChatStreamEvent> = flow {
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
        )
    }
}
