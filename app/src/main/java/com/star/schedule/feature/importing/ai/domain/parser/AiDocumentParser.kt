package com.star.schedule.feature.importing.ai.domain.parser

import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import java.util.zip.ZipInputStream
import java.io.ByteArrayInputStream

/**
 * 端侧零重库文档解析统一入口：
 * 按文件头魔数与内部特征嗅探分派，防止“教务系统 HTML 伪 `.xls`”或改名后缀导致的解析失败。
 */
object AiDocumentParser {

    fun parse(
        bytes: ByteArray,
        displayName: String? = null,
        hintedKind: AiDocumentKind? = null,
    ): DocumentParseResult {
        if (bytes.isEmpty()) {
            return DocumentParseResult.Failed("文件内容为空")
        }

        if (isPdfMagic(bytes)) {
            return DocumentParseResult.RequiresVisual(
                formatLabel = "PDF",
                message = "PDF 课表包含二维网格排版，请通过视觉页面工具渲染查看后识别。",
            )
        }

        if (isOle2BinaryMagic(bytes)) {
            val isLikelyDoc = hintedKind == AiDocumentKind.Word ||
                displayName?.lowercase()?.endsWith(".doc") == true
            val format = if (isLikelyDoc) "DOC (旧版二进制)" else "XLS (旧版二进制)"
            return DocumentParseResult.UnsupportedBinary(
                formatLabel = format,
                message = "「${displayName ?: format}」是旧版二进制 Office 文件，暂不支持离线直读。请在 WPS / Excel 中另存为 .xlsx / .docx 或截图后导入。",
            )
        }

        if (isZipMagic(bytes)) {
            val zipSignature = sniffOoxmlKind(bytes)
            return when (zipSignature) {
                OoxmlKind.Xlsx -> XlsxTableParser.parse(bytes)
                OoxmlKind.Docx -> DocxDocumentParser.parse(bytes)
                OoxmlKind.Unknown -> when (hintedKind) {
                    AiDocumentKind.Word -> DocxDocumentParser.parse(bytes)
                    AiDocumentKind.Excel -> XlsxTableParser.parse(bytes)
                    else -> DocumentParseResult.Failed("无法识别该压缩文档的内容结构")
                }
            }
        }

        val decoded = TextEncodingDecoder.decode(bytes)
        val trimmedPrefix = decoded.trimStart().take(2048).lowercase()
        return when {
            looksLikeSpreadsheetXml(trimmedPrefix) -> HtmlAndSpreadsheetXmlParser.parseSpreadsheetXml(bytes)
            looksLikeHtml(trimmedPrefix) -> HtmlAndSpreadsheetXmlParser.parseHtml(decoded)
            hintedKind == AiDocumentKind.Csv -> PlainTextAndCsvParser.parseCsv(bytes)
            hintedKind == AiDocumentKind.Excel -> {
                if (looksLikeCsv(decoded)) {
                    PlainTextAndCsvParser.parseCsv(bytes)
                } else {
                    PlainTextAndCsvParser.parsePlainText(bytes, "表格文本")
                }
            }
            hintedKind == AiDocumentKind.Markdown -> PlainTextAndCsvParser.parsePlainText(bytes, "Markdown")
            else -> PlainTextAndCsvParser.parsePlainText(bytes, "纯文本")
        }
    }

    private enum class OoxmlKind { Xlsx, Docx, Unknown }

    private fun sniffOoxmlKind(bytes: ByteArray): OoxmlKind {
        return runCatching {
            var hasXl = false
            var hasWord = false
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    when {
                        name == "word/document.xml" || name.startsWith("word/") -> hasWord = true
                        name == "xl/workbook.xml" || name.startsWith("xl/worksheets/") -> hasXl = true
                    }
                    zis.closeEntry()
                    if (hasXl || hasWord) break
                }
            }
            when {
                hasXl -> OoxmlKind.Xlsx
                hasWord -> OoxmlKind.Docx
                else -> OoxmlKind.Unknown
            }
        }.getOrDefault(OoxmlKind.Unknown)
    }

    private fun isZipMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte()) &&
            (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte() || bytes[3] == 0x08.toByte())

    private fun isOle2BinaryMagic(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0xD0.toByte() &&
            bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() &&
            bytes[3] == 0xE0.toByte() &&
            bytes[4] == 0xA1.toByte() &&
            bytes[5] == 0xB1.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0xE1.toByte()

    private fun isPdfMagic(bytes: ByteArray): Boolean {
        var i = 0
        while (i < bytes.size && i < 16 && (bytes[i] == 0x20.toByte() || bytes[i] == 0x09.toByte() || bytes[i] == 0x0A.toByte() || bytes[i] == 0x0D.toByte())) {
            i++
        }
        if (i + 5 > bytes.size) return false
        return bytes[i] == '%'.code.toByte() &&
            bytes[i + 1] == 'P'.code.toByte() &&
            bytes[i + 2] == 'D'.code.toByte() &&
            bytes[i + 3] == 'F'.code.toByte() &&
            bytes[i + 4] == '-'.code.toByte()
    }

    private fun looksLikeSpreadsheetXml(lowerPrefix: String): Boolean =
        ("<workbook" in lowerPrefix && ("<worksheet" in lowerPrefix || "schemas-microsoft-com:office:spreadsheet" in lowerPrefix))

    private fun looksLikeHtml(lowerPrefix: String): Boolean =
        lowerPrefix.startsWith("<!doctype html") ||
            lowerPrefix.startsWith("<html") ||
            "<table" in lowerPrefix ||
            "<meta " in lowerPrefix && "<html" in lowerPrefix

    private fun looksLikeCsv(text: String): Boolean {
        val sampleLines = text.lineSequence().filter { it.isNotBlank() }.take(5).toList()
        if (sampleLines.size < 2) return false
        return sampleLines.count { ',' in it } >= 2
    }
}
