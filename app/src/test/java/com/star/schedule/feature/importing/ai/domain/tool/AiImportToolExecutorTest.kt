package com.star.schedule.feature.importing.ai.domain.tool

import com.star.schedule.core.network.ApiJson
import com.star.schedule.feature.ai.domain.AiChatMessage
import com.star.schedule.feature.ai.domain.AiChatRequest
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.ai.domain.AiChatRole
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiImportToolExecutorTest {

    @Test
    fun `tool schemas pass AiChatRequestValidator checks`() {
        val tools = AiImportToolDefinitions.buildTools(
            includeVisualTool = true,
            includeTemplateTool = true,
            includeAskUserTool = true,
            includeSubmitTool = true,
        )
        assertEquals(6, tools.size)

        val request = AiChatRequest(
            messages = listOf(AiChatMessage(AiChatRole.User, "识别课表")),
            tools = tools,
        )
        assertNull(AiChatRequestValidator.validate(request))

        val noVisualTools = AiImportToolDefinitions.buildTools(includeVisualTool = false)
        assertEquals(5, noVisualTools.size)
        assertTrue(noVisualTools.none { it.function.name == AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES })

        val submitTool = tools.first { it.function.name == AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE }
        val submitProps = submitTool.function.parameters?.get("properties")?.jsonObject
        assertNotNull(submitProps)
        assertTrue("show_weekend" !in submitProps!!.keys)
        val submitRequired = submitTool.function.parameters?.get("required")
            ?.jsonArray
            ?.map { it.jsonPrimitive.content }
            .orEmpty()
        assertEquals(listOf("lesson_times", "courses"), submitRequired)
    }

    @Test
    fun `executes read_document with sheet filtering and pagination`() = runTest {
        val executor = AiImportToolExecutor(toolbox = FakeToolbox())

        val outcome = executor.execute(
            AiToolCall(
                id = "call_read",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_READ_DOCUMENT,
                    arguments = """{"attachment_id":"att_1","sheet_name":"主课表","offset_chars":2,"max_chars":600}""",
                ),
            ),
        )

        val json = ApiJson.decodeFromString<JsonObject>(outcome.toolMessage.content)
        assertEquals(true, json["ok"]?.jsonPrimitive?.boolean)
        assertEquals("主课表", json["section_title"]?.jsonPrimitive?.content)
        assertEquals(2, json["offset_chars"]?.jsonPrimitive?.int)
        assertEquals(false, json["has_more"]?.jsonPrimitive?.boolean)
        assertTrue(json["content"]!!.jsonPrimitive.content.contains("高等数学"))
    }

    @Test
    fun `executes inspect_visual_pages and returns pending images while validating crop_box and pages`() = runTest {
        val executor = AiImportToolExecutor(toolbox = FakeToolbox())

        val okOutcome = executor.execute(
            AiToolCall(
                id = "call_vis_1",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES,
                    arguments = """{"attachment_id":"att_2","pages":[2,3],"crop_box":{"x":0.1,"y":0.2,"width":0.5,"height":0.4}}""",
                ),
            ),
        )
        val okJson = ApiJson.decodeFromString<JsonObject>(okOutcome.toolMessage.content)
        assertEquals(true, okJson["ok"]?.jsonPrimitive?.boolean)
        assertEquals("attached_in_next_user_message", okJson["status"]?.jsonPrimitive?.content)
        assertEquals(2, okOutcome.pendingImages.size)

        val badCropOutcome = executor.execute(
            AiToolCall(
                id = "call_vis_bad",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES,
                    arguments = """{"attachment_id":"att_2","crop_box":{"x":0.98,"y":0.1,"width":0.5,"height":0.5}}""",
                ),
            ),
        )
        val badJson = ApiJson.decodeFromString<JsonObject>(badCropOutcome.toolMessage.content)
        assertEquals(false, badJson["ok"]?.jsonPrimitive?.boolean)
        assertTrue(badCropOutcome.pendingImages.isEmpty())

        val badPageOutcome = executor.execute(
            AiToolCall(
                id = "call_vis_page0",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES,
                    arguments = """{"attachment_id":"att_2","pages":[0]}""",
                ),
            ),
        )
        assertEquals(
            false,
            ApiJson.decodeFromString<JsonObject>(badPageOutcome.toolMessage.content)["ok"]?.jsonPrimitive?.boolean,
        )
    }

    @Test
    fun `executes list_lesson_time_templates and get_lesson_time_template`() = runTest {
        val detail = AiLessonTimeTemplateDetail(
            id = 7L,
            name = "本校常规作息",
            lessonTimes = listOf(
                ImportedLessonTime(1, "08:00", "08:45"),
                ImportedLessonTime(2, "08:55", "09:40"),
            ),
        )
        val executor = AiImportToolExecutor(
            toolbox = FakeToolbox(),
            templateReader = object : AiLessonTimeTemplateReader {
                override suspend fun listTemplates(): List<AiLessonTimeTemplateSummary> = listOf(
                    AiLessonTimeTemplateSummary(
                        id = detail.id,
                        name = detail.name,
                        periodCount = detail.lessonTimes.size,
                        firstStartTime = "08:00",
                        lastEndTime = "09:40",
                    ),
                )

                override suspend fun getTemplate(
                    templateId: Long?,
                    templateName: String?,
                ): AiLessonTimeTemplateDetail? = when {
                    templateId == detail.id -> detail
                    templateName == detail.name -> detail
                    else -> null
                }
            },
        )

        val listOutcome = executor.execute(
            AiToolCall(
                id = "call_tpl_list",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_LIST_LESSON_TIME_TEMPLATES,
                    arguments = "{}",
                ),
            ),
        )
        val listJson = ApiJson.decodeFromString<JsonObject>(listOutcome.toolMessage.content)
        assertEquals(true, listJson["ok"]?.jsonPrimitive?.boolean)
        val templates = listJson["templates"]!!.jsonArray
        assertEquals(7, templates[0].jsonObject["template_id"]?.jsonPrimitive?.int)
        assertEquals("本校常规作息", templates[0].jsonObject["name"]?.jsonPrimitive?.content)
        assertEquals(2, templates[0].jsonObject["period_count"]?.jsonPrimitive?.int)
        assertEquals("08:00-09:40", templates[0].jsonObject["time_span"]?.jsonPrimitive?.content)

        val missingArgOutcome = executor.execute(
            AiToolCall(
                id = "call_tpl_bad",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_GET_LESSON_TIME_TEMPLATE,
                    arguments = "{}",
                ),
            ),
        )
        assertEquals(
            false,
            ApiJson.decodeFromString<JsonObject>(missingArgOutcome.toolMessage.content)["ok"]?.jsonPrimitive?.boolean,
        )

        val detailOutcome = executor.execute(
            AiToolCall(
                id = "call_tpl_get",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_GET_LESSON_TIME_TEMPLATE,
                    arguments = """{"template_id":7}""",
                ),
            ),
        )
        val detailJson = ApiJson.decodeFromString<JsonObject>(detailOutcome.toolMessage.content)
        assertEquals(true, detailJson["ok"]?.jsonPrimitive?.boolean)
        assertEquals("本校常规作息", detailJson["name"]?.jsonPrimitive?.content)
        assertEquals(2, detailJson["lesson_times"]!!.jsonArray.size)
    }

    @Test
    fun `executes ask_user and validates required question`() = runTest {
        var capturedRequest: AiAskUserRequest? = null
        val executor = AiImportToolExecutor(
            toolbox = FakeToolbox(),
            userQuestionPrompter = AiUserQuestionPrompter { req ->
                capturedRequest = req
                "不用搞了"
            },
        )

        val missingQuestion = executor.execute(
            AiToolCall(
                id = "call_ask_bad",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_ASK_USER,
                    arguments = """{"question":"   "}""",
                ),
            ),
        )
        val badJson = ApiJson.decodeFromString<JsonObject>(missingQuestion.toolMessage.content)
        assertEquals(false, badJson["ok"]?.jsonPrimitive?.boolean)

        val okOutcome = executor.execute(
            AiToolCall(
                id = "call_ask_ok",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_ASK_USER,
                    arguments = """{"question":"要导入哪个学期的课表？","options":["2026春","2026秋","2026春"],"allow_multiple":false}""",
                ),
            ),
        )
        assertEquals(
            AiAskUserRequest(
                question = "要导入哪个学期的课表？",
                options = listOf("2026春", "2026秋"),
                allowMultiple = false,
            ),
            capturedRequest,
        )
        val okJson = ApiJson.decodeFromString<JsonObject>(okOutcome.toolMessage.content)
        assertEquals(true, okJson["ok"]?.jsonPrimitive?.boolean)
        assertEquals("不用搞了", okJson["answer"]?.jsonPrimitive?.content)
    }

    @Test
    fun `submit_timetable rejects invalid schedule with actionable errors and accepts normalized valid plan`() = runTest {
        val executor = AiImportToolExecutor(toolbox = FakeToolbox())

        val invalidOutcome = executor.execute(
            AiToolCall(
                id = "call_sub_bad",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                    arguments = """
                        {
                          "start_date": "2026-02-30",
                          "lesson_times": [
                            {"period": 1, "start_time": "08:00", "end_time": "09:00"},
                            {"period": 2, "start_time": "08:45", "end_time": "09:30"}
                          ],
                          "courses": [
                            {"name": "高数", "day_of_week": 9, "periods": [], "weeks": [1]}
                          ]
                        }
                    """.trimIndent(),
                ),
            ),
        )
        assertNull(invalidOutcome.submittedTimetable)
        val invalidJson = ApiJson.decodeFromString<JsonObject>(invalidOutcome.toolMessage.content)
        assertEquals(false, invalidJson["ok"]?.jsonPrimitive?.boolean)
        assertTrue(invalidJson["errors"]!!.jsonArray.size >= 3)

        val validOutcome = executor.execute(
            AiToolCall(
                id = "call_sub_ok",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                    arguments = """
                        {
                          "timetable_name": "2026春课表",
                          "start_date": "2026-03-02",
                          "lesson_times": [
                            {"period": 2, "start_time": "8:55", "end_time": "09:40"},
                            {"period": 1, "start_time": "8:00", "end_time": "08:45"}
                          ],
                          "courses": [
                            {
                              "name": "高等数学",
                              "teacher": "张老师",
                              "location": "教A-201",
                              "day_of_week": 6,
                              "periods": [2, 1, 1],
                              "weeks": [4, 1, 2, 3, 2]
                            }
                          ],
                          "warnings": ["第10周是否停课请确认"]
                        }
                    """.trimIndent(),
                ),
            ),
        )
        val recognized = validOutcome.submittedTimetable
        assertNotNull(recognized)
        recognized!!
        assertEquals("2026春课表", recognized.plan.timetableName)
        assertEquals("2026-03-02", recognized.plan.startDate)
        assertEquals(listOf(1, 2), recognized.plan.lessonTimes.map { it.period })
        assertEquals("08:00", recognized.plan.lessonTimes[0].startTime)
        val course = recognized.plan.courses.single()
        assertEquals(listOf(1, 2), course.periods)
        assertEquals(listOf(1, 2, 3, 4), course.weeks)
        assertEquals(listOf("第10周是否停课请确认"), recognized.warnings)
    }

    @Test
    fun `submit_timetable deduplicates repeated rows across major periods and merges weeks`() = runTest {
        val executor = AiImportToolExecutor(toolbox = FakeToolbox())

        val outcome = executor.execute(
            AiToolCall(
                id = "call_sub_dedup",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                    arguments = """
                        {
                          "timetable_name": "2025-2026第二学期",
                          "lesson_times": [
                            {"period": 1, "start_time": "08:00", "end_time": "08:45"},
                            {"period": 2, "start_time": "08:55", "end_time": "09:40"},
                            {"period": 3, "start_time": "10:00", "end_time": "10:45"},
                            {"period": 4, "start_time": "10:55", "end_time": "11:40"}
                          ],
                          "courses": [
                            {
                              "name": "基于Java的Web应用程序开发",
                              "teacher": "张有根",
                              "location": "2201公共机房06",
                              "day_of_week": 2,
                              "periods": [1, 2, 3, 4],
                              "weeks": [1, 2, 3, 4]
                            },
                            {
                              "name": "基于Java的Web应用程序开发",
                              "teacher": "张有根",
                              "location": "2201公共机房06",
                              "day_of_week": 2,
                              "periods": [1, 2, 3, 4],
                              "weeks": [1, 2, 3, 4, 5, 6, 7, 8]
                            }
                          ]
                        }
                    """.trimIndent(),
                ),
            ),
        )
        val plan = outcome.submittedTimetable?.plan
        assertNotNull(plan)
        assertEquals(1, plan!!.courses.size)
        assertEquals((1..8).toList(), plan.courses.single().weeks)
    }

    @Test
    fun `submit_timetable requires complete contiguous increasing lesson_times covering courses`() = runTest {
        val executor = AiImportToolExecutor(toolbox = FakeToolbox())

        suspend fun submitAndExpectError(args: String, expectedKeyword: String) {
            val outcome = executor.execute(
                AiToolCall(
                    id = "call_sub_err",
                    function = AiToolCallFunction(
                        name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                        arguments = args.trimIndent(),
                    ),
                ),
            )
            assertNull(outcome.submittedTimetable)
            val json = ApiJson.decodeFromString<JsonObject>(outcome.toolMessage.content)
            assertEquals(false, json["ok"]?.jsonPrimitive?.boolean)
            val errors = json["errors"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue(
                "Expected error containing '$expectedKeyword', got: $errors",
                errors.any { it.contains(expectedKeyword) },
            )
        }

        // 1. 省略 lesson_times
        submitAndExpectError(
            """
            {
              "timetable_name": "测试课表",
              "courses": [
                {"name": "高等数学", "day_of_week": 1, "periods": [1, 2], "weeks": [1]}
              ]
            }
            """,
            expectedKeyword = "ask_user",
        )

        // 2. 传入空数组
        submitAndExpectError(
            """
            {
              "timetable_name": "测试课表",
              "lesson_times": [],
              "courses": [
                {"name": "高等数学", "day_of_week": 1, "periods": [1, 2], "weeks": [1]}
              ]
            }
            """,
            expectedKeyword = "lesson_times 不能为空",
        )

        // 3. 缺第 3 节（课程用到第 5-6 节）
        submitAndExpectError(
            """
            {
              "lesson_times": [
                {"period": 1, "start_time": "08:00", "end_time": "08:45"},
                {"period": 2, "start_time": "08:55", "end_time": "09:40"},
                {"period": 4, "start_time": "10:55", "end_time": "11:40"}
              ],
              "courses": [
                {"name": "数据结构", "day_of_week": 5, "periods": [5, 6], "weeks": [1]}
              ]
            }
            """,
            expectedKeyword = "3、5、6",
        )

        // 4. 节次时间倒序（第 2 节开始时间早于第 1 节）
        submitAndExpectError(
            """
            {
              "lesson_times": [
                {"period": 1, "start_time": "09:00", "end_time": "09:45"},
                {"period": 2, "start_time": "08:00", "end_time": "08:45"}
              ],
              "courses": [
                {"name": "高等数学", "day_of_week": 1, "periods": [1, 2], "weeks": [1]}
              ]
            }
            """,
            expectedKeyword = "开始时间必须晚于第 1 节",
        )
    }

    private class FakeToolbox : AiAttachmentToolbox {
        override suspend fun listAttachments(): List<AiAttachmentMeta> = listOf(
            AiAttachmentMeta(
                attachmentId = "att_1",
                displayName = "schedule.xlsx",
                sourceKind = AiAttachmentSourceKind.Document,
                documentKind = AiDocumentKind.Excel,
                sheetNames = listOf("主课表"),
                totalChars = 24,
            ),
            AiAttachmentMeta(
                attachmentId = "att_2",
                displayName = "schedule.pdf",
                sourceKind = AiAttachmentSourceKind.Pdf,
                documentKind = AiDocumentKind.Pdf,
                pageCount = 4,
            ),
        )

        override suspend fun readDocument(
            attachmentId: String,
            sheetName: String?,
            offsetChars: Int,
            maxChars: Int,
        ): AiReadDocumentResult {
            val full = "表头<table><tr><td>高等数学</td></tr></table>"
            val slice = full.substring(offsetChars.coerceAtMost(full.length))
            return AiReadDocumentResult.Success(
                sectionTitle = sheetName ?: "主课表",
                content = slice,
                offsetChars = offsetChars,
                returnedChars = slice.length,
                totalChars = full.length,
                hasMore = false,
                availableSheets = listOf("主课表"),
            )
        }

        override suspend fun renderVisualPages(
            attachmentId: String,
            pages: List<Int>?,
            cropBox: AiNormalizedCropBox?,
        ): AiRenderVisualResult {
            val rendered = (pages ?: listOf(1)).map { p ->
                AiRenderedVisualImage(
                    attachmentId = attachmentId,
                    label = "schedule.pdf 第${p}页",
                    mimeType = "image/jpeg",
                    jpegBytes = byteArrayOf(1, 2, 3),
                    widthPx = 1200,
                    heightPx = 1600,
                )
            }
            return AiRenderVisualResult.Success(rendered, note = "共 4 页")
        }
    }
}
