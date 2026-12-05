package com.star.schedule.feature.importing.ai.domain.parser

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * 解析国内教务系统导出“Word 课表”常见的两种文本封装伪 `.doc` 格式：
 * 1. **MHTML 单文件网页**（`MIME-Version: 1.0` + `Multipart/Related`，内含 `Quoted-Printable` 或 `Base64` 编码的 HTML 课表）；
 * 2. **RTF 富文本**（`{\rtf1...`，内含 `\trowd` / `\cell` / `\row` 表格与十六进制字节及十进制 Unicode 控制字转义）。
 */
internal object LegacyWordTextParser {

    fun parseMhtml(rawBytes: ByteArray): DocumentParseResult {
        val asciiText = String(rawBytes, StandardCharsets.ISO_8859_1)
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        val headerEnd = asciiText.indexOf("\n\n")
        if (headerEnd < 0) {
            return DocumentParseResult.Failed("MHTML 文档头部格式不完整")
        }
        val topHeaders = parseMimeHeaders(asciiText.substring(0, headerEnd))
        val contentType = topHeaders["content-type"].orEmpty()
        val boundary = extractBoundary(contentType)

        val htmlTexts = ArrayList<String>()
        if (boundary != null) {
            val delimiter = "--$boundary"
            val parts = asciiText.substring(headerEnd + 2).split(delimiter)
            for (part in parts) {
                val trimmed = part.trimStart('\n')
                if (trimmed.isEmpty() || trimmed.startsWith("--")) continue
                val partHeaderEnd = trimmed.indexOf("\n\n")
                if (partHeaderEnd < 0) continue
                val partHeaders = parseMimeHeaders(trimmed.substring(0, partHeaderEnd))
                val partType = partHeaders["content-type"].orEmpty().lowercase()
                if ("text/html" !in partType && "application/xhtml" !in partType) continue

                val bodyRaw = trimmed.substring(partHeaderEnd + 2)
                val decodedBytes = decodeMimeBody(
                    rawBody = bodyRaw,
                    transferEncoding = partHeaders["content-transfer-encoding"].orEmpty(),
                )
                val charset = extractCharset(partType)
                val html = if (charset != null) {
                    String(decodedBytes, charset)
                } else {
                    TextEncodingDecoder.decode(decodedBytes)
                }
                if (html.isNotBlank()) htmlTexts += html
            }
        } else if ("text/html" in contentType.lowercase()) {
            val bodyBytes = decodeMimeBody(
                rawBody = asciiText.substring(headerEnd + 2),
                transferEncoding = topHeaders["content-transfer-encoding"].orEmpty(),
            )
            val charset = extractCharset(contentType)
            val html = if (charset != null) String(bodyBytes, charset) else TextEncodingDecoder.decode(bodyBytes)
            if (html.isNotBlank()) htmlTexts += html
        }

        if (htmlTexts.isEmpty()) {
            return DocumentParseResult.Failed("MHTML 文档中未找到 HTML 课表内容")
        }

        val combinedHtml = htmlTexts.joinToString("\n")
        return when (val res = HtmlAndSpreadsheetXmlParser.parseHtml(combinedHtml)) {
            is DocumentParseResult.Success -> DocumentParseResult.Success(
                res.document.copy(formatLabel = "MHTML (Word)"),
            )
            else -> res
        }
    }

    fun parseRtf(rawBytes: ByteArray): DocumentParseResult {
        val raw = String(rawBytes, StandardCharsets.ISO_8859_1)
        if (!raw.trimStart().startsWith("{\\rtf", ignoreCase = true)) {
            return DocumentParseResult.Failed("不是合法的 RTF 文档")
        }

        var ansiCharset: Charset = GB18030_CHARSET
        ANSICPG_REGEX.find(raw.take(512))?.groupValues?.get(1)?.toIntOrNull()?.let { cp ->
            ansiCharset = when (cp) {
                936, 54936 -> GB18030_CHARSET
                950 -> runCatching { Charset.forName("Big5") }.getOrDefault(GB18030_CHARSET)
                65001 -> StandardCharsets.UTF_8
                else -> GB18030_CHARSET
            }
        }

        val blocks = ArrayList<String>()
        val currentTable = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val textBuf = StringBuilder()
        val byteRun = ByteArrayOutputStream(32)

        fun flushByteRun() {
            if (byteRun.size() > 0) {
                textBuf.append(String(byteRun.toByteArray(), ansiCharset))
                byteRun.reset()
            }
        }

        fun flushTable() {
            if (currentRow.isNotEmpty()) {
                if (currentRow.any { it.isNotBlank() }) {
                    currentTable += currentRow.toList()
                }
                currentRow.clear()
            }
            if (currentTable.isNotEmpty()) {
                val html = renderCompactHtmlTable(grid = currentTable)
                if (html.isNotEmpty()) blocks += html
                currentTable.clear()
            }
        }

        data class GroupState(val ucSkip: Int, val ignored: Boolean)
        val stack = ArrayDeque<GroupState>()
        var ucSkip = 1
        var ignored = false
        var skipFallbackChars = 0

        var i = 0
        val len = raw.length
        while (i < len) {
            val ch = raw[i]
            when (ch) {
                '{' -> {
                    flushByteRun()
                    stack.addLast(GroupState(ucSkip, ignored))
                    // 检查是否为 {\* 扩展可忽略组
                    if (i + 2 < len && raw[i + 1] == '\\' && raw[i + 2] == '*') {
                        ignored = true
                        i += 3
                        continue
                    }
                    i++
                }

                '}' -> {
                    flushByteRun()
                    val popped = stack.removeLastOrNull()
                    if (popped != null) {
                        ucSkip = popped.ucSkip
                        ignored = popped.ignored
                    }
                    i++
                }

                '\\' -> {
                    if (i + 1 >= len) break
                    val next = raw[i + 1]
                    if (next == '\'') {
                        // \'xx 十六进制字节（连续 \'xx 合并解码以完整还原双字节 GBK 汉字）
                        if (i + 3 < len) {
                            val hex = raw.substring(i + 2, i + 4)
                            val b = hex.toIntOrNull(16)
                            if (b != null) {
                                if (!ignored) {
                                    if (skipFallbackChars > 0) {
                                        skipFallbackChars--
                                    } else {
                                        byteRun.write(b)
                                    }
                                }
                                i += 4
                                continue
                            }
                        }
                        i += 2
                    } else if (next == '\\' || next == '{' || next == '}') {
                        flushByteRun()
                        if (!ignored) {
                            if (skipFallbackChars > 0) skipFallbackChars-- else textBuf.append(next)
                        }
                        i += 2
                    } else if (next == '~') {
                        flushByteRun()
                        if (!ignored && skipFallbackChars == 0) textBuf.append(' ')
                        i += 2
                    } else if (next == '\n' || next == '\r') {
                        flushByteRun()
                        if (!ignored) textBuf.append('\n')
                        i += 2
                    } else if (next.isLetter()) {
                        flushByteRun()
                        var wEnd = i + 1
                        while (wEnd < len && raw[wEnd].isLetter()) wEnd++
                        val word = raw.substring(i + 1, wEnd)

                        var pEnd = wEnd
                        if (pEnd < len && (raw[pEnd] == '-' || raw[pEnd].isDigit())) {
                            pEnd++
                            while (pEnd < len && raw[pEnd].isDigit()) pEnd++
                        }
                        val param = if (pEnd > wEnd) raw.substring(wEnd, pEnd).toIntOrNull() else null
                        if (pEnd < len && raw[pEnd] == ' ') pEnd++

                        if (word in IGNORED_RTF_DESTINATIONS) {
                            ignored = true
                        } else if (!ignored) {
                            when (word) {
                                "uc" -> ucSkip = (param ?: 1).coerceIn(0, 16)
                                "u" -> {
                                    if (param != null) {
                                        val codeUnit = param and 0xFFFF
                                        textBuf.append(codeUnit.toChar())
                                        skipFallbackChars = ucSkip
                                    }
                                }
                                "cell", "nestcell" -> {
                                    currentRow += textBuf.toString().trim()
                                    textBuf.setLength(0)
                                }
                                "row", "nestrow" -> {
                                    val tail = textBuf.toString().trim()
                                    textBuf.setLength(0)
                                    if (tail.isNotEmpty()) currentRow += tail
                                    if (currentRow.isNotEmpty()) {
                                        currentTable += currentRow.toList()
                                        currentRow.clear()
                                    }
                                }
                                "par", "sect" -> {
                                    if (currentRow.isNotEmpty()) {
                                        textBuf.append('\n')
                                    } else {
                                        val para = textBuf.toString().trim()
                                        textBuf.setLength(0)
                                        if (para.isNotEmpty()) {
                                            flushTable()
                                            blocks += para
                                        }
                                    }
                                }
                                "line" -> textBuf.append('\n')
                                "tab" -> textBuf.append('\t')
                            }
                        }
                        i = pEnd
                    } else {
                        flushByteRun()
                        i += 2
                    }
                }

                '\r', '\n' -> {
                    i++
                }

                else -> {
                    flushByteRun()
                    if (!ignored) {
                        if (skipFallbackChars > 0) {
                            skipFallbackChars--
                        } else {
                            textBuf.append(ch)
                        }
                    }
                    i++
                }
            }
        }

        flushByteRun()
        val tail = textBuf.toString().trim()
        if (tail.isNotEmpty()) {
            flushTable()
            blocks += tail
        } else {
            flushTable()
        }

        if (blocks.isEmpty()) {
            return DocumentParseResult.Failed("RTF 文档中未提取到有效文本或表格内容")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "RTF",
                sections = listOf(
                    ParsedDocumentSection(
                        title = null,
                        content = blocks.joinToString("\n\n"),
                    ),
                ),
            ),
        )
    }

    private fun parseMimeHeaders(headerBlock: String): Map<String, String> {
        val unfolded = headerBlock.replace(Regex("\n[ \t]+"), " ")
        val map = HashMap<String, String>()
        for (line in unfolded.split('\n')) {
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                map[key] = value
            }
        }
        return map
    }

    private fun extractBoundary(contentType: String): String? =
        BOUNDARY_REGEX.find(contentType)?.let { m ->
            m.groupValues[1].ifEmpty { m.groupValues[2] }.trim().takeIf { it.isNotEmpty() }
        }

    private fun extractCharset(contentType: String): Charset? {
        val raw = CHARSET_REGEX.find(contentType)?.let { m ->
            m.groupValues[1].ifEmpty { m.groupValues[2] }.trim()
        } ?: return null
        return runCatching {
            if (raw.equals("gb2312", ignoreCase = true) || raw.equals("gbk", ignoreCase = true)) {
                GB18030_CHARSET
            } else {
                Charset.forName(raw)
            }
        }.getOrNull()
    }

    private fun decodeMimeBody(rawBody: String, transferEncoding: String): ByteArray {
        val enc = transferEncoding.trim().lowercase()
        return when {
            enc == "quoted-printable" -> decodeQuotedPrintable(rawBody)
            enc == "base64" -> {
                val cleaned = rawBody.filterNot { it.isWhitespace() }
                runCatching { Base64.getMimeDecoder().decode(cleaned) }
                    .getOrElse { rawBody.toByteArray(StandardCharsets.ISO_8859_1) }
            }
            else -> rawBody.toByteArray(StandardCharsets.ISO_8859_1)
        }
    }

    internal fun decodeQuotedPrintable(input: String): ByteArray {
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '=') {
                if (i + 1 < input.length && input[i + 1] == '\n') {
                    i += 2
                    continue
                }
                if (i + 2 < input.length && input[i + 1] == '\r' && input[i + 2] == '\n') {
                    i += 3
                    continue
                }
                if (i + 2 < input.length) {
                    val hi = Character.digit(input[i + 1], 16)
                    val lo = Character.digit(input[i + 2], 16)
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
            }
            out.write(c.code and 0xFF)
            i++
        }
        return out.toByteArray()
    }

    private val GB18030_CHARSET: Charset = runCatching { Charset.forName("GB18030") }
        .getOrElse { Charset.forName("GBK") }
    private val ANSICPG_REGEX = Regex("""\\ansicpg(\d+)""")
    private val BOUNDARY_REGEX = Regex("""boundary\s*=\s*(?:"([^"]+)"|([^;\s]+))""", RegexOption.IGNORE_CASE)
    private val CHARSET_REGEX = Regex("""charset\s*=\s*(?:"([^"]+)"|([^;\s]+))""", RegexOption.IGNORE_CASE)
    private val IGNORED_RTF_DESTINATIONS = setOf(
        "fonttbl",
        "colortbl",
        "stylesheet",
        "info",
        "pict",
        "object",
        "header",
        "footer",
        "headerl",
        "headerr",
        "footerl",
        "footerr",
        "shpinst",
        "Xmlopen",
    )
}
