package com.star.schedule.feature.importing.ai.domain.parser

/**
 * 纯文本（TXT / MD）与 RFC-4180 CSV 解析器。
 */
internal object PlainTextAndCsvParser {

    fun parsePlainText(
        bytes: ByteArray,
        formatLabel: String,
    ): DocumentParseResult {
        val text = TextEncodingDecoder.decode(bytes)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(EXCESS_BLANK_LINES_REGEX, "\n\n")
            .trim()
        if (text.isEmpty()) {
            return DocumentParseResult.Failed("文件内容为空")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = formatLabel,
                sections = listOf(ParsedDocumentSection(title = null, content = text)),
            ),
        )
    }

    fun parseCsv(bytes: ByteArray): DocumentParseResult {
        val text = TextEncodingDecoder.decode(bytes)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        if (text.isBlank()) {
            return DocumentParseResult.Failed("CSV 文件内容为空")
        }

        val rows = parseCsvRows(text)
        val tableHtml = renderCompactHtmlTable(grid = rows)
        if (tableHtml.isEmpty()) {
            return DocumentParseResult.Failed("CSV 中未解析出有效表格数据")
        }

        val warnings = if (rows.size > DocumentParserLimits.MAX_GRID_ROWS) {
            listOf("表格行数超过 ${DocumentParserLimits.MAX_GRID_ROWS} 行，已截断尾部行")
        } else {
            emptyList()
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "CSV",
                sections = listOf(ParsedDocumentSection(title = null, content = tableHtml)),
                warnings = warnings,
            ),
        )
    }

    internal fun parseCsvRows(input: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        val n = input.length

        while (i < n) {
            val ch = input[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < n && input[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> if (cell.isEmpty()) inQuotes = true else cell.append(ch)
                    ',' -> {
                        currentRow.add(cell.toString())
                        cell.setLength(0)
                    }
                    '\n' -> {
                        currentRow.add(cell.toString())
                        cell.setLength(0)
                        if (currentRow.any { it.isNotBlank() }) {
                            rows.add(currentRow.toList())
                        }
                        currentRow.clear()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }

        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            if (currentRow.any { it.isNotBlank() }) {
                rows.add(currentRow.toList())
            }
        }
        return rows
    }

    private val EXCESS_BLANK_LINES_REGEX = Regex("""\n{3,}""")
}
