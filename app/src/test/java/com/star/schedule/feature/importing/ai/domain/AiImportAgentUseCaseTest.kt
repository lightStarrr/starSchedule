package com.star.schedule.feature.importing.ai.domain

import com.star.schedule.feature.ai.domain.AiChatClient
import com.star.schedule.feature.ai.domain.AiChatError
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatMeta
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.ai.domain.AiChatResult
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiChatStreamEvent
import com.star.schedule.feature.ai.domain.AiContentPart
import com.star.schedule.feature.ai.domain.AiTokenUsage
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentMeta
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentSourceKind
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolActivity
import com.star.schedule.feature.importing.ai.domain.tool.AiImportToolDefinitions
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import com.star.schedule.feature.importing.ai.domain.tool.AiReadDocumentResult
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderVisualResult
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderedVisualImage
import com.star.schedule.feature.importing.ai.domain.tool.AiUserQuestionPrompter
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiImportAgentUseCaseTest {

    @Test
    fun `runs multi-turn read_document without system prompt and logs user, tool and reply`() = runTest {
        val capturedRequests = ArrayList<AiChatRequest>()
        val client = FakeChatClient { req ->
            capturedRequests += req
            when (capturedRequests.size) {
                1 -> listOf(
                    AiChatStreamEvent.Meta(AiChatMeta("id1", "qwen", "qwen", "req-1")),
                    AiChatStreamEvent.ReasoningDelta("先查看附件"),
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        usage = AiTokenUsage(10, 5, 15),
                        requestId = "req-1",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "call_doc_1",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_READ_DOCUMENT,
                                    arguments = """{"attachment_id":"att_1"}""",
                                ),
                            ),
                        ),
                    ),
                )

                else -> listOf(
                    AiChatStreamEvent.Meta(AiChatMeta("id2", "qwen", "qwen", "req-2")),
                    AiChatStreamEvent.ContentDelta("文件里只有周三第1-2节的高等数学。"),
                    AiChatStreamEvent.Completed(
                        finishReason = "stop",
                        usage = AiTokenUsage(30, 12, 42),
                        requestId = "req-2",
                    ),
                )
            }
        }

        val logs = ArrayList<String>()
        val activities = ArrayList<AiImportToolActivity>()
        val useCase = AiImportAgentUseCase(client)
        val result = useCase.run(
            userInput = "这个文件内容是什么？",
            toolbox = object : AiAttachmentToolbox {
                override suspend fun listAttachments(): List<AiAttachmentMeta> = listOf(
                    AiAttachmentMeta(
                        attachmentId = "att_1",
                        displayName = "schedule.xlsx",
                        sourceKind = AiAttachmentSourceKind.Document,
                        documentKind = AiDocumentKind.Excel,
                        sheetNames = listOf("课表"),
                        totalChars = 32,
                    ),
                )

                override suspend fun readDocument(
                    attachmentId: String,
                    sheetName: String?,
                    offsetChars: Int,
                    maxChars: Int,
                ): AiReadDocumentResult = AiReadDocumentResult.Success(
                    sectionTitle = "课表",
                    content = "<table><tr><td>高等数学</td></tr></table>",
                    offsetChars = 0,
                    returnedChars = 32,
                    totalChars = 32,
                    hasMore = false,
                    availableSheets = listOf("课表"),
                )

                override suspend fun renderVisualPages(
                    attachmentId: String,
                    pages: List<Int>?,
                    cropBox: AiNormalizedCropBox?,
                ): AiRenderVisualResult = AiRenderVisualResult.Error("not visual")
            },
            systemPrompt = null,
            includeSubmitTool = false,
            onToolActivity = { activities += it },
            log = { _, msg -> logs += msg },
        )

        val replied = result as AiImportRunResult.Replied
        assertEquals(2, replied.rounds)
        assertEquals("文件里只有周三第1-2节的高等数学。", replied.reply)
        assertEquals(
            listOf(AiImportToolActivity.ReadingDocument("schedule.xlsx", AiDocumentKind.Excel, "att_1")),
            activities,
        )

        // 确认未注入 system 提示词，且未提前暴露 submit_timetable
        val round1Req = capturedRequests[0]
        assertTrue(round1Req.messages.none { it.role == AiChatRole.System })
        assertTrue(round1Req.tools.none { it.function.name == AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE })
        assertTrue(round1Req.messages.single().content.contains("这个文件内容是什么？"))
        assertTrue(round1Req.messages.single().content.contains("schedule.xlsx"))

        // 确认第二轮携带了 tool 返回内容
        val round2Req = capturedRequests[1]
        assertEquals(AiChatRole.Tool, round2Req.messages.last().role)
        assertTrue(round2Req.messages.last().content.contains("高等数学"))

        assertTrue(logs.any { it.startsWith("[USER] ") })
        assertTrue(logs.any { it.startsWith("[TOOL ->][round=1]") })
        assertTrue(logs.any { it.startsWith("[TOOL <-][round=1]") })
        assertTrue(logs.any { it.startsWith("[AI][round=2][reply]") })
    }

    @Test
    fun `appends inspect_visual_pages images as next user message and prunes oldest images to fit 5-image limit`() = runTest {
        val capturedRequests = ArrayList<AiChatRequest>()
        val client = FakeChatClient { req ->
            capturedRequests += req
            when (capturedRequests.size) {
                1 -> listOf(
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "call_vis_pdf",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES,
                                    arguments = """{"attachment_id":"att_5","pages":[1,2]}""",
                                ),
                            ),
                        ),
                    ),
                )

                else -> listOf(
                    AiChatStreamEvent.ContentDelta("已看清 PDF 第1-2页。"),
                    AiChatStreamEvent.Completed(finishReason = "stop"),
                )
            }
        }

        val fakeImageBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val visualActivities = ArrayList<AiImportToolActivity>()
        val useCase = AiImportAgentUseCase(client)
        val result = useCase.run(
            userInput = "帮我看看第5个PDF文件前两页是什么",
            toolbox = object : AiAttachmentToolbox {
                override suspend fun listAttachments(): List<AiAttachmentMeta> =
                    (1..4).map { idx ->
                        AiAttachmentMeta(
                            attachmentId = "att_$idx",
                            displayName = "photo_$idx.jpg",
                            sourceKind = AiAttachmentSourceKind.Photo,
                            widthPx = 1080,
                            heightPx = 1920,
                        )
                    } + AiAttachmentMeta(
                        attachmentId = "att_5",
                        displayName = "schedule.pdf",
                        sourceKind = AiAttachmentSourceKind.Pdf,
                        documentKind = AiDocumentKind.Pdf,
                        pageCount = 4,
                    )

                override suspend fun readDocument(
                    attachmentId: String,
                    sheetName: String?,
                    offsetChars: Int,
                    maxChars: Int,
                ): AiReadDocumentResult = AiReadDocumentResult.Error("requires visual")

                override suspend fun renderVisualPages(
                    attachmentId: String,
                    pages: List<Int>?,
                    cropBox: AiNormalizedCropBox?,
                ): AiRenderVisualResult {
                    val targetPages = pages ?: listOf(1)
                    return AiRenderVisualResult.Success(
                        images = targetPages.map { p ->
                            AiRenderedVisualImage(
                                attachmentId = attachmentId,
                                label = "$attachmentId page $p",
                                mimeType = "image/jpeg",
                                jpegBytes = fakeImageBytes,
                                widthPx = 1200,
                                heightPx = 1600,
                            )
                        },
                    )
                }
            },
            systemPrompt = null,
            maxImagesPerRequest = 5,
            onToolActivity = { visualActivities += it },
        )

        assertTrue(result is AiImportRunResult.Replied)
        assertEquals(
            listOf(
                AiImportToolActivity.InspectingVisual(
                    attachmentName = "schedule.pdf",
                    sourceKind = AiAttachmentSourceKind.Pdf,
                    documentKind = AiDocumentKind.Pdf,
                    attachmentId = "att_5",
                    pages = listOf(1, 2),
                ),
            ),
            visualActivities,
        )
        val round2Req = capturedRequests[1]
        assertNull(AiChatRequestValidator.validate(round2Req))

        val totalImagesRound2 = round2Req.messages.sumOf { msg ->
            msg.parts.count { it is AiContentPart.ImageUrl }
        }
        assertEquals(5, totalImagesRound2)
        val firstMsgFoldNote = round2Req.messages.first().parts
            .filterIsInstance<AiContentPart.Text>()
            .any { it.text.contains("已折叠") }
        assertTrue(firstMsgFoldNote)
        assertFalse(round2Req.messages.last().parts.none { it is AiContentPart.ImageUrl })
    }

    @Test
    fun `includes system prompt and relays ask_user stub reply back to model`() = runTest {
        val capturedRequests = ArrayList<AiChatRequest>()
        val client = FakeChatClient { req ->
            capturedRequests += req
            when (capturedRequests.size) {
                1 -> listOf(
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "call_ask_1",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_ASK_USER,
                                    arguments = """{"question":"没有检测到课程，请补充说明"}""",
                                ),
                            ),
                        ),
                    ),
                )

                else -> listOf(
                    AiChatStreamEvent.ContentDelta("好的，已停止提取。"),
                    AiChatStreamEvent.Completed(finishReason = "stop"),
                )
            }
        }

        val activities = ArrayList<AiImportToolActivity>()
        val prompt = AiImportSystemPrompt.build(today = LocalDate.of(2026, 3, 2))
        val useCase = AiImportAgentUseCase(client)
        val result = useCase.run(
            userInput = "帮我导课表",
            toolbox = object : AiAttachmentToolbox {
                override suspend fun listAttachments(): List<AiAttachmentMeta> = emptyList()
                override suspend fun readDocument(
                    attachmentId: String,
                    sheetName: String?,
                    offsetChars: Int,
                    maxChars: Int,
                ): AiReadDocumentResult = AiReadDocumentResult.Error("empty")

                override suspend fun renderVisualPages(
                    attachmentId: String,
                    pages: List<Int>?,
                    cropBox: AiNormalizedCropBox?,
                ): AiRenderVisualResult = AiRenderVisualResult.Error("empty")
            },
            userQuestionPrompter = AiUserQuestionPrompter { "不用搞了" },
            systemPrompt = prompt,
            includeAskUserTool = true,
            includeSubmitTool = true,
            onToolActivity = { activities += it },
        )

        val replied = result as AiImportRunResult.Replied
        assertEquals(2, replied.rounds)
        assertEquals("好的，已停止提取。", replied.reply)
        assertEquals(listOf(AiImportToolActivity.AskingUser("没有检测到课程，请补充说明")), activities)

        val round1Req = capturedRequests[0]
        assertEquals(AiChatRole.System, round1Req.messages.first().role)
        assertTrue(round1Req.messages.first().content.contains("2026-03-02"))
        assertTrue(round1Req.tools.any { it.function.name == AiImportToolDefinitions.TOOL_ASK_USER })
        assertTrue(round1Req.tools.any { it.function.name == AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE })

        val round2Req = capturedRequests[1]
        assertEquals(AiChatRole.Tool, round2Req.messages.last().role)
        assertTrue(round2Req.messages.last().content.contains("不用搞了"))
    }

    @Test
    fun `suspends on ask_user until deferred answer arrives and resumes next round`() = runTest {
        val capturedRequests = ArrayList<AiChatRequest>()
        val client = FakeChatClient { req ->
            capturedRequests += req
            when (capturedRequests.size) {
                1 -> listOf(
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "call_ask_wait",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_ASK_USER,
                                    arguments = """{"question":"按哪几个周导入？","options":["1-16周","1-18周"]}""",
                                ),
                            ),
                        ),
                    ),
                )

                else -> listOf(
                    AiChatStreamEvent.ContentDelta("已收到周次 1-16周。"),
                    AiChatStreamEvent.Completed(finishReason = "stop"),
                )
            }
        }

        val deferredAnswer = CompletableDeferred<String>()
        var askedQuestion: String? = null
        val useCase = AiImportAgentUseCase(client)

        val job = async {
            useCase.run(
                userInput = "导一下课表",
                toolbox = object : AiAttachmentToolbox {
                    override suspend fun listAttachments(): List<AiAttachmentMeta> = emptyList()
                    override suspend fun readDocument(
                        attachmentId: String,
                        sheetName: String?,
                        offsetChars: Int,
                        maxChars: Int,
                    ): AiReadDocumentResult = AiReadDocumentResult.Error("empty")

                    override suspend fun renderVisualPages(
                        attachmentId: String,
                        pages: List<Int>?,
                        cropBox: AiNormalizedCropBox?,
                    ): AiRenderVisualResult = AiRenderVisualResult.Error("empty")
                },
                userQuestionPrompter = AiUserQuestionPrompter { req ->
                    askedQuestion = req.question
                    deferredAnswer.await()
                },
                includeAskUserTool = true,
            )
        }

        advanceUntilIdle()
        assertEquals("按哪几个周导入？", askedQuestion)
        assertFalse(job.isCompleted)

        deferredAnswer.complete("1-16周")
        val result = job.await() as AiImportRunResult.Replied
        assertEquals(2, result.rounds)
        assertEquals("已收到周次 1-16周。", result.reply)
        assertTrue(capturedRequests[1].messages.last().content.contains("1-16周"))
    }

    @Test
    fun `sanitizes markdown and emits assistant speech except on ask_user rounds`() = runTest {
        assertNull(AiImportAgentUseCase.sanitizeAssistantSpeech("   "))
        assertEquals(
            "正在核对 课表详情，请稍候。",
            AiImportAgentUseCase.sanitizeAssistantSpeech(
                """
                ### 正在核对
                - **课表详情**，
                请稍候。
                """.trimIndent(),
            ),
        )

        val prompt = AiImportSystemPrompt.build(today = LocalDate.of(2026, 3, 2))
        assertTrue(prompt.contains("Markdown"))
        assertTrue(prompt.contains("大段文本"))
        assertTrue(prompt.contains("list_lesson_time_templates"))
        assertTrue(prompt.contains("get_lesson_time_template"))
        assertTrue(prompt.contains("即使之前已经问过其他问题也不要跳过这一步"))
        assertTrue(prompt.contains("询问用户是否使用节次时间模板以及用哪一个"))
        assertTrue(prompt.contains("严禁省略 `lesson_times` 或自行编造时间"))
        assertTrue(prompt.contains("必填非空数组"))
        assertTrue(prompt.contains("早上第一节课"))
        assertTrue(prompt.contains("每节课上多久"))
        assertTrue(prompt.contains("课间休息多久"))
        assertTrue(prompt.contains("午休"))
        assertTrue(AiImportAgentUseCase.DEFAULT_MAX_ROUNDS >= 20)

        var round = 0
        val client = FakeChatClient {
            round++
            when (round) {
                1 -> listOf(
                    AiChatStreamEvent.ContentDelta("先**读一下**文件。"),
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "c_tpl",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_LIST_LESSON_TIME_TEMPLATES,
                                    arguments = "{}",
                                ),
                            ),
                        ),
                    ),
                )

                2 -> listOf(
                    AiChatStreamEvent.ContentDelta("需要你确认以下问题："),
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "c_ask",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_ASK_USER,
                                    arguments = """{"question":"周次按 1-16 周吗？"}""",
                                ),
                            ),
                        ),
                    ),
                )

                else -> listOf(
                    AiChatStreamEvent.ContentDelta("- 已**全部整理完成**"),
                    AiChatStreamEvent.Completed(finishReason = "stop"),
                )
            }
        }

        val speeches = ArrayList<String>()
        val useCase = AiImportAgentUseCase(client)
        val result = useCase.run(
            userInput = "导课表",
            toolbox = object : AiAttachmentToolbox {
                override suspend fun listAttachments(): List<AiAttachmentMeta> = emptyList()
                override suspend fun readDocument(
                    attachmentId: String,
                    sheetName: String?,
                    offsetChars: Int,
                    maxChars: Int,
                ): AiReadDocumentResult = AiReadDocumentResult.Error("empty")

                override suspend fun renderVisualPages(
                    attachmentId: String,
                    pages: List<Int>?,
                    cropBox: AiNormalizedCropBox?,
                ): AiRenderVisualResult = AiRenderVisualResult.Error("empty")
            },
            userQuestionPrompter = AiUserQuestionPrompter { "是的" },
            includeAskUserTool = true,
            onAssistantSpeech = { speeches += it },
        )

        assertTrue(result is AiImportRunResult.Replied)
        assertEquals(
            listOf("先读一下文件。", "已全部整理完成"),
            speeches,
        )
    }

    @Test
    fun `asks user when round limit reached and extends rounds by step on continue or stops on decline`() = runTest {
        assertEquals(24, AiImportAgentUseCase.DEFAULT_ROUND_EXTENSION_STEP)

        val emptyToolbox = object : AiAttachmentToolbox {
            override suspend fun listAttachments(): List<AiAttachmentMeta> = emptyList()
            override suspend fun readDocument(
                attachmentId: String,
                sheetName: String?,
                offsetChars: Int,
                maxChars: Int,
            ): AiReadDocumentResult = AiReadDocumentResult.Error("empty")

            override suspend fun renderVisualPages(
                attachmentId: String,
                pages: List<Int>?,
                cropBox: AiNormalizedCropBox?,
            ): AiRenderVisualResult = AiRenderVisualResult.Error("empty")
        }

        // 1. 用户同意继续：初始上限 2 轮，第 2 轮结束后询问并 +2 轮，第 3 轮完成回复
        var continueCallCount = 0
        val limitPrompts = mutableListOf<Pair<Int, Int>>()
        val continueClient = FakeChatClient {
            continueCallCount++
            if (continueCallCount <= 2) {
                listOf(
                    AiChatStreamEvent.Completed(
                        finishReason = "tool_calls",
                        toolCalls = listOf(
                            AiToolCall(
                                id = "call_$continueCallCount",
                                function = AiToolCallFunction(
                                    name = AiImportToolDefinitions.TOOL_READ_DOCUMENT,
                                    arguments = """{"attachment_id":"att_1"}""",
                                ),
                            ),
                        ),
                    ),
                )
            } else {
                listOf(
                    AiChatStreamEvent.ContentDelta("第3轮完成。"),
                    AiChatStreamEvent.Completed(finishReason = "stop"),
                )
            }
        }
        val continueResult = AiImportAgentUseCase(continueClient).run(
            userInput = "导课表",
            toolbox = emptyToolbox,
            maxRounds = 2,
            roundLimitExtensionStep = 2,
            onRoundLimitReached = { completed, step ->
                limitPrompts += completed to step
                true
            },
        )
        assertTrue(continueResult is AiImportRunResult.Replied)
        assertEquals(3, (continueResult as AiImportRunResult.Replied).rounds)
        assertEquals(listOf(2 to 2), limitPrompts)

        // 2. 用户拒绝继续：返回 StoppedByUser 而非报错 Failed
        var declineCallCount = 0
        val declineClient = FakeChatClient {
            declineCallCount++
            listOf(
                AiChatStreamEvent.Completed(
                    finishReason = "tool_calls",
                    toolCalls = listOf(
                        AiToolCall(
                            id = "call_d_$declineCallCount",
                            function = AiToolCallFunction(
                                name = AiImportToolDefinitions.TOOL_READ_DOCUMENT,
                                arguments = """{"attachment_id":"att_1"}""",
                            ),
                        ),
                    ),
                ),
            )
        }
        val declineResult = AiImportAgentUseCase(declineClient).run(
            userInput = "导课表",
            toolbox = emptyToolbox,
            maxRounds = 2,
            roundLimitExtensionStep = 24,
            onRoundLimitReached = { completed, step ->
                assertEquals(2, completed)
                assertEquals(24, step)
                false
            },
        )
        assertEquals(AiImportRunResult.StoppedByUser(rounds = 2), declineResult)
        assertEquals(2, declineCallCount)

        // 3. 未提供交互回调时，到达上限返回 Failed
        val headlessResult = AiImportAgentUseCase(declineClient).run(
            userInput = "导课表",
            toolbox = emptyToolbox,
            maxRounds = 2,
        )
        assertTrue(headlessResult is AiImportRunResult.Failed)
    }

    @Test
    fun `discards partial reply and reasoning buffers when stream emits Retrying before recovery`() = runTest {
        val client = FakeChatClient {
            listOf(
                AiChatStreamEvent.Meta(AiChatMeta("id-try-1", "qwen", "qwen", "req-try-1")),
                AiChatStreamEvent.ReasoningDelta("第一次半截思考"),
                AiChatStreamEvent.ContentDelta("第一次半截正文"),
                AiChatStreamEvent.Retrying(
                    attempt = 1,
                    maxRetries = 5,
                    delayMillis = 0L,
                    error = AiChatError.StreamInterrupted("SSE 中途断开"),
                ),
                AiChatStreamEvent.Meta(AiChatMeta("id-try-2", "qwen", "qwen", "req-try-2")),
                AiChatStreamEvent.ReasoningDelta("重试后完整思考"),
                AiChatStreamEvent.ContentDelta("重试后完整回复"),
                AiChatStreamEvent.Completed(finishReason = "stop", requestId = "req-try-2"),
            )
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
        val activities = ArrayList<AiImportToolActivity>()
        val logs = ArrayList<String>()
        val speeches = ArrayList<String>()

        val result = AiImportAgentUseCase(client).run(
            userInput = "你好",
            toolbox = emptyToolbox,
            includeSubmitTool = false,
            onToolActivity = { activities += it },
            onAssistantSpeech = { speeches += it },
            log = { _, msg -> logs += msg },
        )

        assertTrue(result is AiImportRunResult.Replied)
        val replied = result as AiImportRunResult.Replied
        assertEquals("重试后完整回复", replied.reply)
        assertEquals("重试后完整思考", replied.reasoning)
        assertEquals(1, replied.rounds)
        assertEquals(listOf("重试后完整回复"), speeches)
        assertEquals(
            listOf(AiImportToolActivity.RetryingModel(attempt = 1, maxRetries = 5, delayMillis = 0L)),
            activities,
        )
        assertTrue(logs.any { it.contains("[retry] attempt=1/5, delay=0ms") })
    }

    private class FakeChatClient(
        private val onStream: (AiChatRequest) -> List<AiChatStreamEvent>,
    ) : AiChatClient {
        override suspend fun complete(request: AiChatRequest): AiChatResult {
            throw UnsupportedOperationException("not used in agent stream test")
        }

        override fun stream(request: AiChatRequest): Flow<AiChatStreamEvent> = flow {
            for (event in onStream(request)) {
                emit(event)
            }
        }
    }
}
