package com.star.schedule.feature.importing.ai.domain

/** AI 识别导入页支持的文档类型。 */
enum class AiDocumentKind {
    Word,
    Excel,
    Csv,
    Pdf,
    Html,
    Text,
    Markdown,
}

/** 仅放行 Word / Excel / CSV / PDF / HTML / TXT / MD 的精确 MIME 类型列表，不包含通配符。 */
val AI_SUPPORTED_DOCUMENT_MIME_TYPES: Array<String> = arrayOf(
    "application/msword",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.ms-excel",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "text/csv",
    "text/comma-separated-values",
    "application/csv",
    "application/pdf",
    "text/html",
    "application/xhtml+xml",
    "text/plain",
    "text/markdown",
    "text/x-markdown",
)

private val KNOWN_DOCUMENT_EXTENSIONS = setOf(
    "doc",
    "docx",
    "xls",
    "xlsx",
    "csv",
    "pdf",
    "html",
    "htm",
    "xhtml",
    "mhtml",
    "mht",
    "txt",
    "md",
    "markdown",
)

/**
 * 识别文档所属的受支持类型。
 *
 * 优先按文件名扩展名白名单判定，避免系统将 `.log`/`.json` 等归入 `text/plain` 后被误收；
 * 仅在无法提取扩展名时回退到精确 MIME 类型匹配。
 */
fun resolveAiDocumentKind(
    displayName: String?,
    mimeType: String?,
): AiDocumentKind? {
    val extension = extractExtension(displayName)
    if (extension != null) {
        return when (extension) {
            "doc", "docx" -> AiDocumentKind.Word
            "xls", "xlsx" -> AiDocumentKind.Excel
            "csv" -> AiDocumentKind.Csv
            "pdf" -> AiDocumentKind.Pdf
            "html", "htm", "xhtml", "mhtml", "mht" -> AiDocumentKind.Html
            "txt" -> AiDocumentKind.Text
            "md", "markdown" -> AiDocumentKind.Markdown
            else -> null
        }
    }

    val normalizedMime = mimeType
        ?.lowercase()
        ?.substringBefore(';')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null

    return when (normalizedMime) {
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        -> AiDocumentKind.Word

        "vnd.ms-excel",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        -> AiDocumentKind.Excel

        "text/csv",
        "text/comma-separated-values",
        "application/csv",
        -> AiDocumentKind.Csv

        "application/pdf" -> AiDocumentKind.Pdf
        "text/html", "application/xhtml+xml" -> AiDocumentKind.Html
        "text/plain" -> AiDocumentKind.Text
        "text/markdown", "text/x-markdown" -> AiDocumentKind.Markdown
        else -> null
    }
}

/** 返回小纸片展示的类型角标文本。 */
fun resolveAiDocumentBadge(
    kind: AiDocumentKind,
    displayName: String?,
): String {
    val extension = extractExtension(displayName)
    return when (kind) {
        AiDocumentKind.Word -> if (extension == "doc") "DOC" else "DOCX"
        AiDocumentKind.Excel -> if (extension == "xls") "XLS" else "XLSX"
        AiDocumentKind.Csv -> "CSV"
        AiDocumentKind.Pdf -> "PDF"
        AiDocumentKind.Html -> "HTML"
        AiDocumentKind.Text -> "TXT"
        AiDocumentKind.Markdown -> "MD"
    }
}

/** 提取适合在小纸片底部展示的简短文件名（去除已知文档扩展名）。 */
fun resolveAiDocumentShortTitle(
    displayName: String?,
    fallback: String,
): String {
    val trimmed = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: return fallback
    val dotIndex = trimmed.lastIndexOf('.')
    if (dotIndex > 0 && dotIndex < trimmed.lastIndex) {
        val ext = trimmed.substring(dotIndex + 1).lowercase()
        if (ext in KNOWN_DOCUMENT_EXTENSIONS) {
            val baseName = trimmed.substring(0, dotIndex).trim()
            if (baseName.isNotEmpty()) return baseName
        }
    }
    return trimmed
}

private fun extractExtension(displayName: String?): String? {
    val trimmed = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val dotIndex = trimmed.lastIndexOf('.')
    if (dotIndex < 0 || dotIndex >= trimmed.lastIndex) return null
    return trimmed.substring(dotIndex + 1).lowercase().takeIf { it.isNotEmpty() }
}
