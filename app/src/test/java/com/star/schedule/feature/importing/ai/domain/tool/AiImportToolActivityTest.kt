package com.star.schedule.feature.importing.ai.domain.tool

import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiImportToolActivityTest {

    @Test
    fun `truncates long base name to head 3 and tail 3 code points while preserving extension`() {
        assertEquals(
            "我的课…表整理.md",
            formatAiToolAttachmentShortName("我的课程表整理.md"),
        )
        assertEquals(
            "arc…tes.docx",
            formatAiToolAttachmentShortName("archive.v1.notes.DOCX"),
        )
        assertEquals(
            "😀a课…表详情.txt",
            formatAiToolAttachmentShortName("😀a课程表详情.txt"),
        )
    }

    @Test
    fun `keeps short base name up to 6 chars without ellipsis`() {
        assertEquals("课表.md", formatAiToolAttachmentShortName("课表.md"))
        assertEquals("2026课表.md", formatAiToolAttachmentShortName("2026课表.md"))
        assertEquals("plan.xlsx", formatAiToolAttachmentShortName("plan.xlsx"))
    }

    @Test
    fun `appends fallback extension from documentKind when displayName has no suffix`() {
        assertEquals(
            "cou…ata.csv",
            formatAiToolAttachmentShortName("course_data", documentKind = AiDocumentKind.Csv),
        )
        assertEquals(
            "课表.pdf",
            formatAiToolAttachmentShortName("课表", documentKind = AiDocumentKind.Pdf),
        )
    }

    @Test
    fun `returns null for blank or null filename`() {
        assertNull(formatAiToolAttachmentShortName(null))
        assertNull(formatAiToolAttachmentShortName("   "))
    }

    @Test
    fun `resolves tool call into corresponding AiImportToolActivity`() {
        val attachments = mapOf(
            "att_1" to AiAttachmentMeta(
                attachmentId = "att_1",
                displayName = "2026春季课表.md",
                sourceKind = AiAttachmentSourceKind.Document,
                documentKind = AiDocumentKind.Markdown,
            ),
            "att_2" to AiAttachmentMeta(
                attachmentId = "att_2",
                displayName = "全校课表总览.pdf",
                sourceKind = AiAttachmentSourceKind.Pdf,
                documentKind = AiDocumentKind.Pdf,
            ),
        )

        val readDoc = resolveAiImportToolActivity(
            toolCall = AiToolCall(
                id = "c1",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_READ_DOCUMENT,
                    arguments = """{"attachment_id":"att_1"}""",
                ),
            ),
            attachmentsById = attachments,
        )
        assertEquals(
            AiImportToolActivity.ReadingDocument("2026春季课表.md", AiDocumentKind.Markdown, "att_1"),
            readDoc,
        )

        val inspectPdf = resolveAiImportToolActivity(
            toolCall = AiToolCall(
                id = "c2",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES,
                    arguments = """{"attachment_id":"att_2","pages":[1],"crop_box":{"x":0.1,"y":0.2,"width":0.5,"height":0.3}}""",
                ),
            ),
            attachmentsById = attachments,
        )
        assertEquals(
            AiImportToolActivity.InspectingVisual(
                attachmentName = "全校课表总览.pdf",
                sourceKind = AiAttachmentSourceKind.Pdf,
                documentKind = AiDocumentKind.Pdf,
                attachmentId = "att_2",
                cropBox = AiNormalizedCropBox(x = 0.1f, y = 0.2f, width = 0.5f, height = 0.3f),
                pages = listOf(1),
            ),
            inspectPdf,
        )

        val templates = resolveAiImportToolActivity(
            toolCall = AiToolCall(
                id = "c3",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_LIST_LESSON_TIME_TEMPLATES,
                    arguments = "{}",
                ),
            ),
            attachmentsById = attachments,
        )
        assertEquals(AiImportToolActivity.ReadingLessonTimeTemplates, templates)

        val templateDetail = resolveAiImportToolActivity(
            toolCall = AiToolCall(
                id = "c3_detail",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_GET_LESSON_TIME_TEMPLATE,
                    arguments = """{"template_name":"本校作息"}""",
                ),
            ),
            attachmentsById = attachments,
        )
        assertEquals(AiImportToolActivity.ReadingLessonTimeTemplate("本校作息"), templateDetail)

        val askUser = resolveAiImportToolActivity(
            toolCall = AiToolCall(
                id = "c4",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_ASK_USER,
                    arguments = """{"question":"请问单周还是双周？"}""",
                ),
            ),
            attachmentsById = attachments,
        )
        assertEquals(AiImportToolActivity.AskingUser("请问单周还是双周？"), askUser)

        val submit = resolveAiImportToolActivity(
            toolCall = AiToolCall(
                id = "c5",
                function = AiToolCallFunction(
                    name = AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE,
                    arguments = "{bad-json",
                ),
            ),
            attachmentsById = attachments,
        )
        assertEquals(AiImportToolActivity.SubmittingTimetable, submit)
    }

    @Test
    fun `classifies normalized crop boxes into expected visual regions`() {
        // 全宽横条只按纵向中心判定为上方/下方，不误判成左右侧
        assertEquals(
            AiVisualCropRegion.Top,
            resolveAiVisualCropRegion(AiNormalizedCropBox(x = 0f, y = 0.12f, width = 1f, height = 0.28f)),
        )
        assertEquals(
            AiVisualCropRegion.Bottom,
            resolveAiVisualCropRegion(AiNormalizedCropBox(x = 0.05f, y = 0.72f, width = 0.88f, height = 0.22f)),
        )
        assertEquals(
            AiVisualCropRegion.TopLeft,
            resolveAiVisualCropRegion(AiNormalizedCropBox(x = 0.05f, y = 0.08f, width = 0.40f, height = 0.28f)),
        )
        assertEquals(
            AiVisualCropRegion.Right,
            resolveAiVisualCropRegion(AiNormalizedCropBox(x = 0.45f, y = 0.36f, width = 0.50f, height = 0.28f)),
        )
        assertEquals(
            AiVisualCropRegion.BottomRight,
            resolveAiVisualCropRegion(AiNormalizedCropBox(x = 0.55f, y = 0.68f, width = 0.40f, height = 0.24f)),
        )
        assertEquals(
            AiVisualCropRegion.Center,
            resolveAiVisualCropRegion(AiNormalizedCropBox(x = 0.20f, y = 0.35f, width = 0.60f, height = 0.30f)),
        )
    }
}
