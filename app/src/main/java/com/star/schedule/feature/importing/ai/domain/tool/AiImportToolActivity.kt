package com.star.schedule.feature.importing.ai.domain.tool

import com.star.schedule.core.network.ApiJson
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 归一化裁剪框在原图中的方位归类，用于生成可读的局部放大进度提示。
 */
enum class AiVisualCropRegion {
    TopLeft,
    Top,
    TopRight,
    Left,
    Center,
    Right,
    BottomLeft,
    Bottom,
    BottomRight,
}

/**
 * AI 识别过程中最近一次触发的工具活动状态，供前端展示实时进度提示。
 */
sealed interface AiImportToolActivity {
    data class ReadingDocument(
        val attachmentName: String?,
        val documentKind: AiDocumentKind?,
        val attachmentId: String? = null,
    ) : AiImportToolActivity

    data class InspectingVisual(
        val attachmentName: String?,
        val sourceKind: AiAttachmentSourceKind?,
        val documentKind: AiDocumentKind?,
        val attachmentId: String? = null,
        val cropBox: AiNormalizedCropBox? = null,
        val pages: List<Int>? = null,
    ) : AiImportToolActivity

    data object ReadingLessonTimeTemplates : AiImportToolActivity

    data class ReadingLessonTimeTemplate(val templateName: String?) : AiImportToolActivity

    data class AskingUser(val question: String?) : AiImportToolActivity

    data object SubmittingTimetable : AiImportToolActivity

    data class RetryingModel(
        val attempt: Int,
        val maxRetries: Int,
        val delayMillis: Long,
    ) : AiImportToolActivity

    data class Other(val toolName: String) : AiImportToolActivity
}

/**
 * 将附件显示名格式化为「前 [headCodePoints] 字 + 省略号 + 后 [tailCodePoints] 字 + 后缀名」，
 * 主名长度不超过 `headCodePoints + tailCodePoints` 时保留原主名；
 * 若原名不含后缀且已知 [documentKind]，自动补齐对应扩展名。
 */
fun formatAiToolAttachmentShortName(
    displayName: String?,
    documentKind: AiDocumentKind? = null,
    headCodePoints: Int = DEFAULT_SHORT_NAME_HEAD_CHARS,
    tailCodePoints: Int = DEFAULT_SHORT_NAME_TAIL_CHARS,
): String? {
    val trimmed = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val dotIndex = trimmed.lastIndexOf('.')
    val parsedExt = if (dotIndex > 0 && dotIndex < trimmed.lastIndex) {
        trimmed.substring(dotIndex + 1)
            .takeIf { ext -> ext.length in 1..MAX_EXTENSION_LENGTH && !ext.any(Char::isWhitespace) }
            ?.lowercase()
    } else {
        null
    }

    val rawBase = if (parsedExt != null) {
        trimmed.substring(0, dotIndex).trimEnd()
    } else {
        trimmed
    }
    val base = rawBase.ifEmpty { trimmed }
    val ext = parsedExt ?: documentKind?.defaultExtension()

    val safeHead = headCodePoints.coerceAtLeast(0)
    val safeTail = tailCodePoints.coerceAtLeast(0)
    val codePoints = base.codePoints().toArray()
    val shortBase = if (safeHead + safeTail > 0 && codePoints.size > safeHead + safeTail) {
        val head = if (safeHead > 0) String(codePoints, 0, safeHead) else ""
        val tail = if (safeTail > 0) String(codePoints, codePoints.size - safeTail, safeTail) else ""
        "$head…$tail"
    } else {
        base
    }
    return if (ext != null) "$shortBase.$ext" else shortBase
}

fun resolveAiImportToolActivity(
    toolCall: AiToolCall,
    attachmentsById: Map<String, AiAttachmentMeta>,
): AiImportToolActivity {
    val args = parseArgumentsObject(toolCall.function.arguments)
    val attachmentId = args?.trimmedString("attachment_id")
    val meta = attachmentId?.let(attachmentsById::get)
    return when (toolCall.function.name) {
        AiImportToolDefinitions.TOOL_READ_DOCUMENT -> AiImportToolActivity.ReadingDocument(
            attachmentName = meta?.displayName,
            documentKind = meta?.documentKind,
            attachmentId = attachmentId,
        )

        AiImportToolDefinitions.TOOL_INSPECT_VISUAL_PAGES -> AiImportToolActivity.InspectingVisual(
            attachmentName = meta?.displayName,
            sourceKind = meta?.sourceKind,
            documentKind = meta?.documentKind,
            attachmentId = attachmentId,
            cropBox = (args?.get("crop_box") as? JsonObject)?.let(::parseAiNormalizedCropBox),
            pages = (args?.get("pages") as? JsonArray)?.let(::parseVisualPageList),
        )

        AiImportToolDefinitions.TOOL_LIST_LESSON_TIME_TEMPLATES ->
            AiImportToolActivity.ReadingLessonTimeTemplates

        AiImportToolDefinitions.TOOL_GET_LESSON_TIME_TEMPLATE ->
            AiImportToolActivity.ReadingLessonTimeTemplate(
                templateName = args?.trimmedString("template_name"),
            )

        AiImportToolDefinitions.TOOL_ASK_USER ->
            AiImportToolActivity.AskingUser(question = args?.trimmedString("question"))

        AiImportToolDefinitions.TOOL_SUBMIT_TIMETABLE ->
            AiImportToolActivity.SubmittingTimetable

        else -> AiImportToolActivity.Other(toolCall.function.name)
    }
}

internal fun parseAiNormalizedCropBox(obj: JsonObject): AiNormalizedCropBox? {
    val x = (obj["x"] as? JsonPrimitive)?.floatOrNull ?: return null
    val y = (obj["y"] as? JsonPrimitive)?.floatOrNull ?: return null
    val w = (obj["width"] as? JsonPrimitive)?.floatOrNull ?: return null
    val h = (obj["height"] as? JsonPrimitive)?.floatOrNull ?: return null
    if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) return null
    if (x < 0f || y < 0f || w < MIN_VISUAL_CROP_SIZE || h < MIN_VISUAL_CROP_SIZE) return null
    if (x >= 1f || y >= 1f) return null
    val clampedW = minOf(w, 1f - x)
    val clampedH = minOf(h, 1f - y)
    if (clampedW < MIN_VISUAL_CROP_SIZE || clampedH < MIN_VISUAL_CROP_SIZE) return null
    return AiNormalizedCropBox(x = x, y = y, width = clampedW, height = clampedH)
}

fun resolveAiVisualCropRegion(cropBox: AiNormalizedCropBox): AiVisualCropRegion {
    val centerX = cropBox.x + cropBox.width / 2f
    val centerY = cropBox.y + cropBox.height / 2f
    val col = when {
        cropBox.width >= FULL_SPAN_THRESHOLD -> 1
        centerX < LEFT_REGION_BOUNDARY -> 0
        centerX > RIGHT_REGION_BOUNDARY -> 2
        else -> 1
    }
    val row = when {
        cropBox.height >= FULL_SPAN_THRESHOLD -> 1
        centerY < TOP_REGION_BOUNDARY -> 0
        centerY > BOTTOM_REGION_BOUNDARY -> 2
        else -> 1
    }
    return when (row) {
        0 -> when (col) {
            0 -> AiVisualCropRegion.TopLeft
            2 -> AiVisualCropRegion.TopRight
            else -> AiVisualCropRegion.Top
        }
        2 -> when (col) {
            0 -> AiVisualCropRegion.BottomLeft
            2 -> AiVisualCropRegion.BottomRight
            else -> AiVisualCropRegion.Bottom
        }
        else -> when (col) {
            0 -> AiVisualCropRegion.Left
            2 -> AiVisualCropRegion.Right
            else -> AiVisualCropRegion.Center
        }
    }
}

private fun parseVisualPageList(arr: JsonArray): List<Int>? {
    if (arr.isEmpty() || arr.size > MAX_ACTIVITY_VISUAL_PAGES) return null
    val pages = ArrayList<Int>(arr.size)
    for (item in arr) {
        val page = (item as? JsonPrimitive)?.intOrNull ?: return null
        if (page < 1) return null
        pages += page
    }
    return pages
}

private fun parseArgumentsObject(argumentsJson: String): JsonObject? =
    runCatching {
        ApiJson.parseToJsonElement(argumentsJson) as? JsonObject
    }.getOrNull()

private fun JsonObject.trimmedString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private fun AiDocumentKind.defaultExtension(): String = when (this) {
    AiDocumentKind.Word -> "docx"
    AiDocumentKind.Excel -> "xlsx"
    AiDocumentKind.Csv -> "csv"
    AiDocumentKind.Pdf -> "pdf"
    AiDocumentKind.Html -> "html"
    AiDocumentKind.Text -> "txt"
    AiDocumentKind.Markdown -> "md"
}

private const val DEFAULT_SHORT_NAME_HEAD_CHARS = 3
private const val DEFAULT_SHORT_NAME_TAIL_CHARS = 3
private const val MAX_EXTENSION_LENGTH = 10
internal const val MIN_VISUAL_CROP_SIZE = 0.05f
private const val MAX_ACTIVITY_VISUAL_PAGES = 5
private const val FULL_SPAN_THRESHOLD = 0.78f
private const val LEFT_REGION_BOUNDARY = 0.40f
private const val RIGHT_REGION_BOUNDARY = 0.60f
private const val TOP_REGION_BOUNDARY = 0.38f
private const val BOTTOM_REGION_BOUNDARY = 0.62f
