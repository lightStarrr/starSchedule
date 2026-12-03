package com.star.schedule.feature.importing.ai.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.star.schedule.feature.ai.domain.AiChatRequestValidator
import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import com.star.schedule.feature.importing.ai.domain.parser.AiDocumentParser
import com.star.schedule.feature.importing.ai.domain.parser.DocumentParseResult
import com.star.schedule.feature.importing.ai.domain.parser.DocumentParserLimits
import com.star.schedule.feature.importing.ai.domain.parser.ParsedDocument
import com.star.schedule.feature.importing.ai.domain.parser.readStreamBounded
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentMeta
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentSourceKind
import com.star.schedule.feature.importing.ai.domain.tool.AiAttachmentToolbox
import com.star.schedule.feature.importing.ai.domain.tool.AiNormalizedCropBox
import com.star.schedule.feature.importing.ai.domain.tool.AiReadDocumentResult
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderedVisualImage
import com.star.schedule.feature.importing.ai.domain.tool.AiRenderVisualResult
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface AiAttachmentInput {
    val uri: Uri
    val displayName: String?

    data class Photo(
        override val uri: Uri,
        override val displayName: String? = null,
    ) : AiAttachmentInput

    data class Document(
        override val uri: Uri,
        override val displayName: String?,
        val kind: AiDocumentKind,
    ) : AiAttachmentInput
}

/**
 * 基于 Android `ContentResolver`、`ImageDecoder` 与系统 `PdfRenderer` 的零第三方依赖附件工具箱。
 *
 * 在单次识别会话内缓存文档解析结果与媒体元信息，并通过互斥锁串行化重解码，支持并发 Tool Calls。
 */
class AndroidAiAttachmentToolbox(
    context: Context,
    inputs: List<AiAttachmentInput>,
    private val maxSingleImageBytes: Int = DEFAULT_MAX_JPEG_BYTES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AiAttachmentToolbox {

    private val appContext = context.applicationContext
    private val entries: List<Entry> = inputs.mapIndexed { index, input ->
        val sourceKind = when (input) {
            is AiAttachmentInput.Photo -> AiAttachmentSourceKind.Photo
            is AiAttachmentInput.Document -> if (input.kind == AiDocumentKind.Pdf) {
                AiAttachmentSourceKind.Pdf
            } else {
                AiAttachmentSourceKind.Document
            }
        }
        Entry(
            id = "att_${index + 1}",
            input = input,
            sourceKind = sourceKind,
        )
    }
    private val entryById = entries.associateBy { it.id }

    private val cacheMutex = Mutex()
    private val metaCache = HashMap<String, AiAttachmentMeta>()
    private val parseCache = HashMap<String, DocumentParseResult>()

    override suspend fun listAttachments(): List<AiAttachmentMeta> = withContext(ioDispatcher) {
        entries.map { entry -> inspectEntryMeta(entry) }
    }

    override suspend fun readDocument(
        attachmentId: String,
        sheetName: String?,
        offsetChars: Int,
        maxChars: Int,
    ): AiReadDocumentResult = withContext(ioDispatcher) {
        val entry = entryById[attachmentId]
            ?: return@withContext AiReadDocumentResult.Error("未找到附件 $attachmentId")

        if (entry.sourceKind == AiAttachmentSourceKind.Photo) {
            return@withContext AiReadDocumentResult.Error("照片附件不支持文本读取，请直接看图或调用 inspect_visual_pages 局部放大。")
        }

        val parseResult = getOrParseDocument(entry)
        when (parseResult) {
            is DocumentParseResult.RequiresVisual ->
                AiReadDocumentResult.Error(parseResult.message)

            is DocumentParseResult.UnsupportedBinary ->
                AiReadDocumentResult.Error(parseResult.message)

            is DocumentParseResult.Failed ->
                AiReadDocumentResult.Error(parseResult.message)

            is DocumentParseResult.Success -> sliceDocument(
                document = parseResult.document,
                sheetName = sheetName,
                offsetChars = offsetChars,
                maxChars = maxChars,
            )
        }
    }

    override suspend fun renderVisualPages(
        attachmentId: String,
        pages: List<Int>?,
        cropBox: AiNormalizedCropBox?,
    ): AiRenderVisualResult = withContext(ioDispatcher) {
        val entry = entryById[attachmentId]
            ?: return@withContext AiRenderVisualResult.Error("未找到附件 $attachmentId")

        return@withContext when (entry.sourceKind) {
            AiAttachmentSourceKind.Photo -> renderPhotoEntry(entry, pages, cropBox)
            AiAttachmentSourceKind.Pdf -> renderPdfEntry(entry, pages, cropBox)
            AiAttachmentSourceKind.Document ->
                AiRenderVisualResult.Error("「${resolveDisplayName(entry)}」是文档/表格附件，请调用 read_document 读取结构化内容。")
        }
    }

    private suspend fun inspectEntryMeta(entry: Entry): AiAttachmentMeta {
        cacheMutex.withLock {
            metaCache[entry.id]?.let { return it }
        }
        val displayName = resolveDisplayName(entry)
        val meta = when (entry.sourceKind) {
            AiAttachmentSourceKind.Photo -> {
                val bounds = queryImageBounds(entry.input.uri)
                AiAttachmentMeta(
                    attachmentId = entry.id,
                    displayName = displayName,
                    sourceKind = AiAttachmentSourceKind.Photo,
                    widthPx = bounds?.first,
                    heightPx = bounds?.second,
                )
            }

            AiAttachmentSourceKind.Pdf -> {
                val pages = queryPdfPageCount(entry.input.uri)
                AiAttachmentMeta(
                    attachmentId = entry.id,
                    displayName = displayName,
                    sourceKind = AiAttachmentSourceKind.Pdf,
                    documentKind = AiDocumentKind.Pdf,
                    pageCount = pages,
                    note = if (pages == null) "无法读取 PDF 页数" else null,
                )
            }

            AiAttachmentSourceKind.Document -> {
                val docKind = (entry.input as AiAttachmentInput.Document).kind
                when (val parsed = getOrParseDocument(entry)) {
                    is DocumentParseResult.Success -> {
                        val doc = parsed.document
                        val sheets = doc.sections.mapNotNull { it.title }
                        val totalChars = doc.sections.sumOf { section ->
                            val header = section.title?.let { "### $it\n".length } ?: 0
                            header + section.content.length
                        }
                        AiAttachmentMeta(
                            attachmentId = entry.id,
                            displayName = displayName,
                            sourceKind = AiAttachmentSourceKind.Document,
                            documentKind = docKind,
                            sheetNames = sheets,
                            totalChars = totalChars,
                            note = doc.warnings.firstOrNull(),
                        )
                    }

                    is DocumentParseResult.RequiresVisual -> AiAttachmentMeta(
                        attachmentId = entry.id,
                        displayName = displayName,
                        sourceKind = AiAttachmentSourceKind.Pdf,
                        documentKind = docKind,
                        pageCount = queryPdfPageCount(entry.input.uri),
                        note = parsed.message,
                    )

                    is DocumentParseResult.UnsupportedBinary -> AiAttachmentMeta(
                        attachmentId = entry.id,
                        displayName = displayName,
                        sourceKind = AiAttachmentSourceKind.Document,
                        documentKind = docKind,
                        note = parsed.message,
                    )

                    is DocumentParseResult.Failed -> AiAttachmentMeta(
                        attachmentId = entry.id,
                        displayName = displayName,
                        sourceKind = AiAttachmentSourceKind.Document,
                        documentKind = docKind,
                        note = parsed.message,
                    )
                }
            }
        }
        cacheMutex.withLock {
            metaCache[entry.id] = meta
        }
        return meta
    }

    private suspend fun getOrParseDocument(entry: Entry): DocumentParseResult {
        cacheMutex.withLock {
            parseCache[entry.id]?.let { return it }
        }
        val displayName = resolveDisplayName(entry)
        val docKind = (entry.input as? AiAttachmentInput.Document)?.kind
        val result = runCatching {
            val bytes = appContext.contentResolver.openInputStream(entry.input.uri)?.use { stream ->
                readStreamBounded(stream, DocumentParserLimits.MAX_RAW_FILE_BYTES)
            } ?: return@runCatching DocumentParseResult.Failed("无法打开文件「$displayName」")

            AiDocumentParser.parse(
                bytes = bytes,
                displayName = displayName,
                hintedKind = docKind,
            )
        }.getOrElse { err ->
            DocumentParseResult.Failed("读取「$displayName」失败：${err.message ?: "未知错误"}")
        }
        cacheMutex.withLock {
            parseCache[entry.id] = result
        }
        return result
    }

    private fun sliceDocument(
        document: ParsedDocument,
        sheetName: String?,
        offsetChars: Int,
        maxChars: Int,
    ): AiReadDocumentResult {
        val availableSheets = document.sections.mapNotNull { it.title }
        val fullText: String
        val sectionTitle: String?

        if (sheetName != null) {
            val matched = document.sections.firstOrNull { section ->
                section.title?.equals(sheetName, ignoreCase = true) == true
            } ?: return AiReadDocumentResult.Error(
                if (availableSheets.isNotEmpty()) {
                    "未找到工作表「$sheetName」，可选工作表：${availableSheets.joinToString("、")}"
                } else {
                    "该文档不包含按名称区分的工作表，请不要传 sheet_name"
                },
            )
            sectionTitle = matched.title
            fullText = matched.content
        } else {
            sectionTitle = document.sections.singleOrNull()?.title
            fullText = document.sections.joinToString("\n\n") { section ->
                if (section.title != null) "### ${section.title}\n${section.content}" else section.content
            }
        }

        val total = fullText.length
        if (offsetChars >= total) {
            return AiReadDocumentResult.Success(
                sectionTitle = sectionTitle,
                content = "",
                offsetChars = offsetChars,
                returnedChars = 0,
                totalChars = total,
                hasMore = false,
                availableSheets = availableSheets,
                warnings = document.warnings,
            )
        }
        val end = (offsetChars + maxChars).coerceAtMost(total)
        val slice = fullText.substring(offsetChars, end)
        return AiReadDocumentResult.Success(
            sectionTitle = sectionTitle,
            content = slice,
            offsetChars = offsetChars,
            returnedChars = slice.length,
            totalChars = total,
            hasMore = end < total,
            availableSheets = availableSheets,
            warnings = document.warnings,
        )
    }

    private fun renderPhotoEntry(
        entry: Entry,
        pages: List<Int>?,
        cropBox: AiNormalizedCropBox?,
    ): AiRenderVisualResult {
        if (pages != null && pages.any { it != 1 }) {
            return AiRenderVisualResult.Error("照片附件只有第 1 页")
        }
        val displayName = resolveDisplayName(entry)
        return runCatching {
            val source = ImageDecoder.createSource(appContext.contentResolver, entry.input.uri)
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val maxSourceEdge = maxOf(info.size.width, info.size.height)
                val targetLimit = if (cropBox != null) MAX_CROP_DECODE_EDGE_PX else MAX_VISUAL_EDGE_PX
                if (maxSourceEdge > targetLimit && maxSourceEdge > 0) {
                    val ratio = targetLimit.toFloat() / maxSourceEdge
                    decoder.setTargetSize(
                        (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                        (info.size.height * ratio).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            val encoded = cropScaleAndEncodeJpeg(decoded, cropBox)
            val label = if (cropBox != null) "$displayName（局部放大）" else displayName
            AiRenderVisualResult.Success(
                images = listOf(
                    AiRenderedVisualImage(
                        attachmentId = entry.id,
                        label = label,
                        mimeType = MIME_JPEG,
                        jpegBytes = encoded.bytes,
                        widthPx = encoded.widthPx,
                        heightPx = encoded.heightPx,
                    ),
                ),
            )
        }.getOrElse { err ->
            AiRenderVisualResult.Error("图片解码失败：${err.message ?: "未知错误"}")
        }
    }

    private fun renderPdfEntry(
        entry: Entry,
        pages: List<Int>?,
        cropBox: AiNormalizedCropBox?,
    ): AiRenderVisualResult {
        val displayName = resolveDisplayName(entry)
        return runCatching {
            val pfd = appContext.contentResolver.openFileDescriptor(entry.input.uri, "r")
                ?: return@runCatching AiRenderVisualResult.Error("无法打开 PDF「$displayName」")

            pfd.use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val pageCount = renderer.pageCount
                    if (pageCount <= 0) {
                        return@runCatching AiRenderVisualResult.Error("PDF「$displayName」没有可渲染的页面")
                    }
                    val targetPages = (pages ?: listOf(1)).distinct()
                    val invalid = targetPages.firstOrNull { it !in 1..pageCount }
                    if (invalid != null) {
                        return@runCatching AiRenderVisualResult.Error(
                            "页码 $invalid 超出范围，「$displayName」共 $pageCount 页",
                        )
                    }

                    val images = targetPages.map { oneBasedPage ->
                        renderer.openPage(oneBasedPage - 1).use { page ->
                            val maxEdge = maxOf(page.width, page.height).coerceAtLeast(1)
                            val desiredLongEdge = if (cropBox != null) {
                                val minBoxDim = minOf(cropBox.width, cropBox.height).coerceAtLeast(0.1f)
                                (MAX_VISUAL_EDGE_PX / minBoxDim).roundToInt().coerceIn(MAX_VISUAL_EDGE_PX, MAX_PDF_CROP_RENDER_EDGE_PX)
                            } else {
                                MAX_VISUAL_EDGE_PX
                            }
                            val scale = desiredLongEdge.toFloat() / maxEdge
                            val renderW = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val renderH = (page.height * scale).roundToInt().coerceAtLeast(1)

                            val bitmap = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                            val encoded = cropScaleAndEncodeJpeg(bitmap, cropBox)
                            val suffix = if (cropBox != null) " 第${oneBasedPage}页（局部放大）" else " 第${oneBasedPage}页"
                            AiRenderedVisualImage(
                                attachmentId = entry.id,
                                label = "$displayName$suffix",
                                mimeType = MIME_JPEG,
                                jpegBytes = encoded.bytes,
                                widthPx = encoded.widthPx,
                                heightPx = encoded.heightPx,
                            )
                        }
                    }
                    AiRenderVisualResult.Success(
                        images = images,
                        note = "共 $pageCount 页",
                    )
                }
            }
        }.getOrElse { err ->
            AiRenderVisualResult.Error("PDF 渲染失败：${err.message ?: "未知错误"}")
        }
    }

    private data class EncodedJpeg(
        val bytes: ByteArray,
        val widthPx: Int,
        val heightPx: Int,
    )

    private fun cropScaleAndEncodeJpeg(
        source: Bitmap,
        cropBox: AiNormalizedCropBox?,
    ): EncodedJpeg {
        var cropped: Bitmap = source
        var scaled: Bitmap = source
        try {
            if (cropBox != null) {
                val left = (cropBox.x * source.width).roundToInt().coerceIn(0, (source.width - 1).coerceAtLeast(0))
                val top = (cropBox.y * source.height).roundToInt().coerceIn(0, (source.height - 1).coerceAtLeast(0))
                val cropW = (cropBox.width * source.width).roundToInt().coerceIn(1, source.width - left)
                val cropH = (cropBox.height * source.height).roundToInt().coerceIn(1, source.height - top)
                cropped = Bitmap.createBitmap(source, left, top, cropW, cropH)
            }

            val maxEdge = maxOf(cropped.width, cropped.height)
            scaled = if (maxEdge > MAX_VISUAL_EDGE_PX && maxEdge > 0) {
                val ratio = MAX_VISUAL_EDGE_PX.toFloat() / maxEdge
                Bitmap.createScaledBitmap(
                    cropped,
                    (cropped.width * ratio).roundToInt().coerceAtLeast(1),
                    (cropped.height * ratio).roundToInt().coerceAtLeast(1),
                    true,
                )
            } else {
                cropped
            }

            val out = ByteArrayOutputStream()
            for (quality in JPEG_QUALITY_STEPS) {
                out.reset()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= maxSingleImageBytes) break
            }
            return EncodedJpeg(
                bytes = out.toByteArray(),
                widthPx = scaled.width,
                heightPx = scaled.height,
            )
        } finally {
            if (scaled !== cropped && !scaled.isRecycled) {
                scaled.recycle()
            }
            if (cropped !== source && !cropped.isRecycled) {
                cropped.recycle()
            }
            if (!source.isRecycled) {
                source.recycle()
            }
        }
    }

    private fun queryImageBounds(uri: Uri): Pair<Int, Int>? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        }
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }.getOrNull()

    private fun queryPdfPageCount(uri: Uri): Int? = runCatching {
        appContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer -> renderer.pageCount }
        }
    }.getOrNull()

    private fun resolveDisplayName(entry: Entry): String {
        val explicit = entry.input.displayName?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit
        return runCatching {
            appContext.contentResolver.query(
                entry.input.uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: entry.input.uri.lastPathSegment ?: entry.id
    }

    private data class Entry(
        val id: String,
        val input: AiAttachmentInput,
        val sourceKind: AiAttachmentSourceKind,
    )

    private companion object {
        const val MIME_JPEG = "image/jpeg"
        const val MAX_VISUAL_EDGE_PX = 1600
        const val MAX_CROP_DECODE_EDGE_PX = 3200
        const val MAX_PDF_CROP_RENDER_EDGE_PX = 2800
        const val DEFAULT_MAX_JPEG_BYTES = AiChatRequestValidator.DEFAULT_MAX_IMAGE_BYTES - 256 * 1024
        val JPEG_QUALITY_STEPS = intArrayOf(82, 68, 52)
    }
}
