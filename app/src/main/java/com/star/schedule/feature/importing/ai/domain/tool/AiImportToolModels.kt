package com.star.schedule.feature.importing.ai.domain.tool

import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.sharecode.domain.ImportedLessonTime
import com.star.schedule.feature.importing.sharecode.domain.ImportedTimetablePlan

enum class AiAttachmentSourceKind {
    Photo,
    Pdf,
    Document,
}

data class AiAttachmentMeta(
    val attachmentId: String,
    val displayName: String,
    val sourceKind: AiAttachmentSourceKind,
    val documentKind: AiDocumentKind? = null,
    val pageCount: Int? = null,
    val sheetNames: List<String> = emptyList(),
    val totalChars: Int? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val note: String? = null,
)

/**
 * 归一化裁剪区域（坐标范围 `[0, 1]`，原点在图片左上角），供 AI 放大查看高密度长截图局部。
 */
data class AiNormalizedCropBox(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
)

data class AiRenderedVisualImage(
    val attachmentId: String,
    val label: String,
    val mimeType: String,
    val jpegBytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AiRenderedVisualImage) return false
        return attachmentId == other.attachmentId &&
            label == other.label &&
            mimeType == other.mimeType &&
            jpegBytes.contentEquals(other.jpegBytes) &&
            widthPx == other.widthPx &&
            heightPx == other.heightPx
    }

    override fun hashCode(): Int {
        var result = attachmentId.hashCode()
        result = 31 * result + label.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + jpegBytes.contentHashCode()
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        return result
    }
}

sealed interface AiReadDocumentResult {
    data class Success(
        val sectionTitle: String?,
        val content: String,
        val offsetChars: Int,
        val returnedChars: Int,
        val totalChars: Int,
        val hasMore: Boolean,
        val availableSheets: List<String> = emptyList(),
        val warnings: List<String> = emptyList(),
    ) : AiReadDocumentResult

    data class Error(val message: String) : AiReadDocumentResult
}

sealed interface AiRenderVisualResult {
    data class Success(
        val images: List<AiRenderedVisualImage>,
        val note: String? = null,
    ) : AiRenderVisualResult

    data class Error(val message: String) : AiRenderVisualResult
}

data class AiLessonTimeTemplateSummary(
    val id: Long,
    val name: String,
    val periodCount: Int,
    val firstStartTime: String? = null,
    val lastEndTime: String? = null,
)

data class AiLessonTimeTemplateDetail(
    val id: Long,
    val name: String,
    val lessonTimes: List<ImportedLessonTime>,
)

data class AiRecognizedTimetable(
    val plan: ImportedTimetablePlan,
    val warnings: List<String> = emptyList(),
)

/**
 * 端侧附件读写与页面视觉渲染工具边界，解耦 Android ContentResolver / PdfRenderer。
 */
interface AiAttachmentToolbox {
    suspend fun listAttachments(): List<AiAttachmentMeta>

    suspend fun readDocument(
        attachmentId: String,
        sheetName: String? = null,
        offsetChars: Int = 0,
        maxChars: Int = DEFAULT_READ_MAX_CHARS,
    ): AiReadDocumentResult

    suspend fun renderVisualPages(
        attachmentId: String,
        pages: List<Int>? = null,
        cropBox: AiNormalizedCropBox? = null,
    ): AiRenderVisualResult

    companion object {
        const val DEFAULT_READ_MAX_CHARS = 12_000
    }
}

data class AiAskUserRequest(
    val question: String,
    val options: List<String> = emptyList(),
    val allowMultiple: Boolean = false,
)

fun interface AiUserQuestionPrompter {
    suspend fun ask(request: AiAskUserRequest): String
}

interface AiLessonTimeTemplateReader {
    suspend fun listTemplates(): List<AiLessonTimeTemplateSummary>

    suspend fun getTemplate(
        templateId: Long? = null,
        templateName: String? = null,
    ): AiLessonTimeTemplateDetail?
}
