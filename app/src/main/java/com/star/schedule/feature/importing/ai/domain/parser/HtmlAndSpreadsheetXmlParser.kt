package com.star.schedule.feature.importing.ai.domain.parser

import org.w3c.dom.Element

/**
 * 解析国内高校教务系统常见的“伪 `.xls`”格式（HTML `<table>` 或 Excel 2003 SpreadsheetML XML）。
 */
internal object HtmlAndSpreadsheetXmlParser {

    fun parseHtml(rawHtml: String): DocumentParseResult {
        val cleaned = rawHtml
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(COMMENT_REGEX, "")
            .replace(SCRIPT_STYLE_REGEX, "")

        val blocks = ArrayList<String>()
        var cursor = 0
        for (match in TABLE_BLOCK_REGEX.findAll(cleaned)) {
            val before = stripHtmlToText(cleaned.substring(cursor, match.range.first))
            if (before.isNotEmpty()) {
                blocks.add(before)
            }
            val tableHtml = extractSingleHtmlTable(match.value)
            if (tableHtml.isNotEmpty()) {
                blocks.add(tableHtml)
            }
            cursor = match.range.last + 1
        }
        val tail = stripHtmlToText(cleaned.substring(cursor))
        if (tail.isNotEmpty()) {
            blocks.add(tail)
        }

        if (blocks.isEmpty()) {
            return DocumentParseResult.Failed("HTML 表格文档中未提取到有效内容")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "HTML 表格",
                sections = listOf(
                    ParsedDocumentSection(
                        title = null,
                        content = blocks.joinToString("\n\n"),
                    ),
                ),
            ),
        )
    }

    fun parseSpreadsheetXml(bytes: ByteArray): DocumentParseResult {
        val document = runCatching { parseXmlSafely(bytes) }.getOrElse { err ->
            return DocumentParseResult.Failed("XML 表格解析失败：${err.message ?: "格式异常"}")
        }
        val root = document.documentElement
        val worksheets = root.childElements("Worksheet")
        if (worksheets.isEmpty()) {
            return DocumentParseResult.Failed("SpreadsheetML 中未找到工作表")
        }

        val sections = ArrayList<ParsedDocumentSection>()
        for (sheet in worksheets) {
            val sheetName = sheet.attrByLocalName("Name")?.takeIf { it.isNotBlank() }
            val table = sheet.childElements("Table").firstOrNull() ?: continue
            val grid = ArrayList<MutableList<String>>()
            val spans = HashMap<Pair<Int, Int>, CellSpan>()
            val occupied = HashSet<Pair<Int, Int>>()

            var currentRowIdx = 0
            for (rowEl in table.childElements("Row")) {
                val explicitRow = rowEl.attrByLocalName("Index")?.toIntOrNull()
                if (explicitRow != null && explicitRow >= 1) {
                    currentRowIdx = explicitRow - 1
                }
                if (currentRowIdx >= DocumentParserLimits.MAX_GRID_ROWS) break
                while (grid.size <= currentRowIdx) {
                    grid.add(mutableListOf())
                }

                var currentColIdx = 0
                for (cellEl in rowEl.childElements("Cell")) {
                    val explicitCol = cellEl.attrByLocalName("Index")?.toIntOrNull()
                    if (explicitCol != null && explicitCol >= 1) {
                        currentColIdx = explicitCol - 1
                    } else {
                        while ((currentRowIdx to currentColIdx) in occupied) {
                            currentColIdx++
                        }
                    }
                    if (currentColIdx >= DocumentParserLimits.MAX_GRID_COLS) continue

                    val mergeAcross = cellEl.attrByLocalName("MergeAcross")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val mergeDown = cellEl.attrByLocalName("MergeDown")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val colSpan = (mergeAcross + 1).coerceAtLeast(1)
                    val rowSpan = (mergeDown + 1).coerceAtLeast(1)
                    if (rowSpan > 1 || colSpan > 1) {
                        spans[currentRowIdx to currentColIdx] = CellSpan(rowSpan = rowSpan, colSpan = colSpan)
                        for (dr in 0 until rowSpan) {
                            for (dc in 0 until colSpan) {
                                if (dr != 0 || dc != 0) {
                                    occupied.add((currentRowIdx + dr) to (currentColIdx + dc))
                                }
                            }
                        }
                    }

                    val cellValue = extractSpreadsheetCellText(cellEl)
                    val rowList = grid[currentRowIdx]
                    while (rowList.size <= currentColIdx) {
                        rowList.add("")
                    }
                    rowList[currentColIdx] = cellValue
                    currentColIdx += colSpan
                }
                currentRowIdx++
            }

            val html = renderCompactHtmlTable(grid = grid, spans = spans)
            if (html.isNotEmpty()) {
                sections.add(ParsedDocumentSection(title = sheetName, content = html))
            }
        }

        if (sections.isEmpty()) {
            return DocumentParseResult.Failed("XML 表格中未提取到有效单元格内容")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "Excel XML",
                sections = sections,
            ),
        )
    }

    private fun extractSpreadsheetCellText(cellEl: Element): String {
        val data = cellEl.childElements("Data").firstOrNull() ?: return cellEl.textContent.orEmpty().trim()
        return data.textContent.orEmpty().replace("\r\n", "\n").trim()
    }

    private fun extractSingleHtmlTable(tableHtml: String): String {
        val grid = ArrayList<MutableList<String>>()
        val spans = HashMap<Pair<Int, Int>, CellSpan>()
        val occupied = HashSet<Pair<Int, Int>>()

        var rowIdx = 0
        for (rowMatch in TR_REGEX.findAll(tableHtml)) {
            if (rowIdx >= DocumentParserLimits.MAX_GRID_ROWS) break
            val rowInner = rowMatch.groupValues[1]
            val cellMatches = TD_TH_REGEX.findAll(rowInner).toList()
            if (cellMatches.isEmpty()) continue

            val rowList = mutableListOf<String>()
            var colIdx = 0
            for (cellMatch in cellMatches) {
                while ((rowIdx to colIdx) in occupied) {
                    rowList.add("")
                    colIdx++
                }
                if (colIdx >= DocumentParserLimits.MAX_GRID_COLS) break

                val attrs = cellMatch.groupValues[2]
                val body = stripHtmlToText(cellMatch.groupValues[3])
                val rowSpan = parseSpanAttr(ROWSPAN_ATTR_REGEX, attrs)
                val colSpan = parseSpanAttr(COLSPAN_ATTR_REGEX, attrs)
                if (rowSpan > 1 || colSpan > 1) {
                    spans[rowIdx to colIdx] = CellSpan(rowSpan = rowSpan, colSpan = colSpan)
                    for (dr in 0 until rowSpan) {
                        for (dc in 0 until colSpan) {
                            if (dr != 0 || dc != 0) {
                                occupied.add((rowIdx + dr) to (colIdx + dc))
                            }
                        }
                    }
                }
                rowList.add(body)
                colIdx++
            }
            if (rowList.any { it.isNotBlank() } || spans.keys.any { it.first == rowIdx }) {
                grid.add(rowList)
                rowIdx++
            }
        }
        return renderCompactHtmlTable(grid = grid, spans = spans)
    }

    private fun parseSpanAttr(regex: Regex, attrs: String): Int {
        val match = regex.find(attrs) ?: return 1
        val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { match.groupValues[3] }
        return raw.toIntOrNull()?.coerceIn(1, 64) ?: 1
    }

    internal fun stripHtmlToText(html: String): String {
        if (html.isBlank()) return ""
        val withNewlines = html
            .replace(BR_REGEX, "\n")
            .replace(BLOCK_CLOSE_REGEX, "\n")
        val withoutTags = TAG_REGEX.replace(withNewlines, "")
        return decodeHtmlEntities(withoutTags)
            .split('\n')
            .map { line -> line.replace(HORIZONTAL_SPACE_REGEX, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun decodeHtmlEntities(input: String): String {
        if ('&' !in input) return input
        return ENTITY_REGEX.replace(input) { match ->
            val entity = match.groupValues[1]
            when {
                entity.equals("nbsp", ignoreCase = true) -> " "
                entity.equals("lt", ignoreCase = true) -> "<"
                entity.equals("gt", ignoreCase = true) -> ">"
                entity.equals("amp", ignoreCase = true) -> "&"
                entity.equals("quot", ignoreCase = true) -> "\""
                entity.equals("apos", ignoreCase = true) || entity == "#39" -> "'"
                entity.startsWith("#x", ignoreCase = true) -> {
                    entity.substring(2).toIntOrNull(16)?.let { code ->
                        if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else null
                    } ?: match.value
                }
                entity.startsWith("#") -> {
                    entity.substring(1).toIntOrNull()?.let { code ->
                        if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else null
                    } ?: match.value
                }
                else -> match.value
            }
        }
    }

    private val COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
    private val SCRIPT_STYLE_REGEX = Regex("""<(script|style)\b[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
    private val TABLE_BLOCK_REGEX = Regex("""<table\b[^>]*>[\s\S]*?</table>""", RegexOption.IGNORE_CASE)
    private val TR_REGEX = Regex("""<tr\b[^>]*>([\s\S]*?)</tr>""", RegexOption.IGNORE_CASE)
    private val TD_TH_REGEX = Regex("""<(td|th)\b([^>]*)>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE)
    private val ROWSPAN_ATTR_REGEX = Regex("""\browspan\s*=\s*(?:"(\d+)"|'(\d+)'|(\d+))""", RegexOption.IGNORE_CASE)
    private val COLSPAN_ATTR_REGEX = Regex("""\bcolspan\s*=\s*(?:"(\d+)"|'(\d+)'|(\d+))""", RegexOption.IGNORE_CASE)
    private val BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val BLOCK_CLOSE_REGEX = Regex("""</(?:p|div|li|h[1-6]|section|header|footer|caption|tr)>""", RegexOption.IGNORE_CASE)
    private val TAG_REGEX = Regex("""<[^>]+>""")
    private val HORIZONTAL_SPACE_REGEX = Regex("""[ \t\u00A0]+""")
    private val ENTITY_REGEX = Regex("""&([#a-zA-Z0-9]+);""")
}
