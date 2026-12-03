package com.star.schedule.feature.importing.ai.domain.parser

import java.util.zip.ZipException
import org.w3c.dom.Element

/**
 * 纯 Kotlin `.xlsx` 解析器（基于 `ZipInputStream` + DOM XML，零第三方依赖）。
 *
 * 读取 `sharedStrings.xml`、`workbook.xml`、`workbook.xml.rels` 与各工作表的 `sheetData`/`mergeCells`，
 * 按工作表输出保留 `rowspan` 与 `colspan` 的精简 HTML `<table>`。
 */
internal object XlsxTableParser {

    fun parse(zipBytes: ByteArray): DocumentParseResult {
        val entries = try {
            readZipEntriesBounded(zipBytes) { name ->
                name == "xl/sharedStrings.xml" ||
                    name == "xl/workbook.xml" ||
                    name == "xl/_rels/workbook.xml.rels" ||
                    (name.startsWith("xl/worksheets/") && name.endsWith(".xml"))
            }
        } catch (err: ZipSizeLimitExceededException) {
            return DocumentParseResult.Failed(err.message ?: "表格压缩包过大")
        } catch (err: ZipException) {
            return DocumentParseResult.Failed("无效的 XLSX 压缩文件：${err.message ?: "无法解压"}")
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val sheetTargets = resolveSheetTargets(
            workbookBytes = entries["xl/workbook.xml"],
            relsBytes = entries["xl/_rels/workbook.xml.rels"],
            availableEntries = entries.keys,
        )
        if (sheetTargets.isEmpty()) {
            return DocumentParseResult.Failed("XLSX 文件中未找到任何工作表")
        }

        val sections = ArrayList<ParsedDocumentSection>()
        val warnings = ArrayList<String>()
        for ((sheetName, entryPath) in sheetTargets) {
            val sheetBytes = entries[entryPath] ?: continue
            val parsedSheet = parseWorksheet(sheetBytes, sharedStrings)
            if (parsedSheet.truncated) {
                warnings += "工作表「${sheetName ?: entryPath}」行列数超过限制，已截断超出部分"
            }
            if (parsedSheet.htmlTable.isNotEmpty()) {
                sections += ParsedDocumentSection(
                    title = sheetName,
                    content = parsedSheet.htmlTable,
                )
            }
        }

        if (sections.isEmpty()) {
            return DocumentParseResult.Failed("XLSX 工作表中未提取到有效单元格内容")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "XLSX",
                sections = sections,
                warnings = warnings,
            ),
        )
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val doc = runCatching { parseXmlSafely(bytes) }.getOrNull() ?: return emptyList()
        val sst = doc.documentElement ?: return emptyList()
        return sst.childElements("si").map { si -> extractRichText(si) }
    }

    private fun extractRichText(container: Element): String {
        val directTexts = container.childElements("t")
        if (directTexts.isNotEmpty()) {
            return directTexts.joinToString("") { it.textContent.orEmpty() }
        }
        val runs = container.childElements("r")
        if (runs.isEmpty()) return container.textContent.orEmpty()
        return buildString {
            for (run in runs) {
                for (t in run.childElements("t")) {
                    append(t.textContent.orEmpty())
                }
            }
        }
    }

    private fun resolveSheetTargets(
        workbookBytes: ByteArray?,
        relsBytes: ByteArray?,
        availableEntries: Set<String>,
    ): List<Pair<String?, String>> {
        val relMap = HashMap<String, String>()
        if (relsBytes != null) {
            runCatching { parseXmlSafely(relsBytes) }.getOrNull()?.documentElement?.let { root ->
                for (rel in root.childElements("Relationship")) {
                    val id = rel.getAttribute("Id")
                    val target = rel.getAttribute("Target")
                    if (id.isNotBlank() && target.isNotBlank()) {
                        val normalized = normalizeWorkbookTarget(target)
                        relMap[id] = normalized
                    }
                }
            }
        }

        val ordered = ArrayList<Pair<String?, String>>()
        if (workbookBytes != null) {
            runCatching { parseXmlSafely(workbookBytes) }.getOrNull()?.documentElement?.let { wb ->
                val sheetsContainer = wb.childElements("sheets").firstOrNull()
                val sheetElements = sheetsContainer?.childElements("sheet").orEmpty()
                sheetElements.forEachIndexed { index, el ->
                    val name = el.getAttribute("name").takeIf { it.isNotBlank() }
                    val relId = el.attrByLocalName("id")
                    val target = relId?.let { relMap[it] } ?: "xl/worksheets/sheet${index + 1}.xml"
                    if (target in availableEntries) {
                        ordered += name to target
                    }
                }
            }
        }
        if (ordered.isNotEmpty()) return ordered

        return availableEntries
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sortedBy { path ->
                Regex("""(\d+)\.xml$""").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
            }
            .map { path -> null to path }
    }

    private fun normalizeWorkbookTarget(target: String): String {
        val cleaned = target.replace('\\', '/')
        return when {
            cleaned.startsWith("/xl/") -> cleaned.removePrefix("/")
            cleaned.startsWith("xl/") -> cleaned
            cleaned.startsWith("/") -> cleaned.removePrefix("/")
            else -> "xl/${cleaned.removePrefix("./")}"
        }
    }

    private data class ParsedWorksheet(
        val htmlTable: String,
        val truncated: Boolean,
    )

    private fun parseWorksheet(
        bytes: ByteArray,
        sharedStrings: List<String>,
    ): ParsedWorksheet {
        val doc = runCatching { parseXmlSafely(bytes) }.getOrNull()
            ?: return ParsedWorksheet("", false)
        val root = doc.documentElement ?: return ParsedWorksheet("", false)

        val spans = HashMap<Pair<Int, Int>, CellSpan>()
        root.childElements("mergeCells").firstOrNull()?.let { mergeContainer ->
            for (mergeEl in mergeContainer.childElements("mergeCell")) {
                val ref = mergeEl.getAttribute("ref")
                val range = parseCellRange(ref) ?: continue
                if (range.startRow < DocumentParserLimits.MAX_GRID_ROWS &&
                    range.startCol < DocumentParserLimits.MAX_GRID_COLS
                ) {
                    spans[range.startRow to range.startCol] = CellSpan(
                        rowSpan = range.endRow - range.startRow + 1,
                        colSpan = range.endCol - range.startCol + 1,
                    )
                }
            }
        }

        val sheetData = root.childElements("sheetData").firstOrNull()
            ?: return ParsedWorksheet("", false)
        val rowMap = LinkedHashMap<Int, MutableMap<Int, String>>()
        var maxRow = -1
        var maxCol = -1
        var truncated = false
        var sequentialRow = 0

        for (rowEl in sheetData.childElements("row")) {
            val rowIdx = rowEl.getAttribute("r").toIntOrNull()?.minus(1) ?: sequentialRow
            sequentialRow = rowIdx + 1
            if (rowIdx < 0) continue
            if (rowIdx >= DocumentParserLimits.MAX_GRID_ROWS) {
                truncated = true
                continue
            }

            val cols = rowMap.getOrPut(rowIdx) { HashMap() }
            var sequentialCol = 0
            for (cellEl in rowEl.childElements("c")) {
                val cellRef = cellEl.getAttribute("r")
                val parsedRef = if (cellRef.isNotBlank()) parseCellCoord(cellRef) else null
                val colIdx = parsedRef?.second ?: sequentialCol
                sequentialCol = colIdx + 1
                if (colIdx < 0) continue
                if (colIdx >= DocumentParserLimits.MAX_GRID_COLS) {
                    truncated = true
                    continue
                }

                val value = extractCellValue(cellEl, sharedStrings)
                if (value.isNotEmpty()) {
                    cols[colIdx] = value
                    if (rowIdx > maxRow) maxRow = rowIdx
                    if (colIdx > maxCol) maxCol = colIdx
                }
            }
        }

        for ((coord, span) in spans) {
            maxRow = maxOf(maxRow, coord.first + span.rowSpan - 1)
            maxCol = maxOf(maxCol, coord.second + span.colSpan - 1)
        }
        if (maxRow < 0 || maxCol < 0) return ParsedWorksheet("", truncated)

        val cappedRows = (maxRow + 1).coerceAtMost(DocumentParserLimits.MAX_GRID_ROWS)
        val cappedCols = (maxCol + 1).coerceAtMost(DocumentParserLimits.MAX_GRID_COLS)
        val grid = List(cappedRows) { r ->
            val cols = rowMap[r]
            List(cappedCols) { c -> cols?.get(c).orEmpty() }
        }
        return ParsedWorksheet(
            htmlTable = renderCompactHtmlTable(grid = grid, spans = spans),
            truncated = truncated,
        )
    }

    private fun extractCellValue(
        cellEl: Element,
        sharedStrings: List<String>,
    ): String {
        val type = cellEl.getAttribute("t")
        return when (type) {
            "s" -> {
                val idx = cellEl.childElements("v").firstOrNull()?.textContent?.trim()?.toIntOrNull()
                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
            }
            "inlineStr" -> {
                cellEl.childElements("is").firstOrNull()?.let(::extractRichText).orEmpty()
            }
            "b" -> {
                when (cellEl.childElements("v").firstOrNull()?.textContent?.trim()) {
                    "1" -> "TRUE"
                    "0" -> "FALSE"
                    else -> ""
                }
            }
            else -> cellEl.childElements("v").firstOrNull()?.textContent?.trim().orEmpty()
        }
    }

    private data class CellRange(
        val startRow: Int,
        val startCol: Int,
        val endRow: Int,
        val endCol: Int,
    )

    private fun parseCellRange(ref: String): CellRange? {
        val parts = ref.split(':')
        if (parts.size != 2) return null
        val start = parseCellCoord(parts[0]) ?: return null
        val end = parseCellCoord(parts[1]) ?: return null
        if (end.first < start.first || end.second < start.second) return null
        return CellRange(start.first, start.second, end.first, end.second)
    }

    internal fun parseCellCoord(ref: String): Pair<Int, Int>? {
        val trimmed = ref.trim()
        if (trimmed.isEmpty()) return null
        var col = 0
        var idx = 0
        while (idx < trimmed.length) {
            val ch = trimmed[idx].uppercaseChar()
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
                idx++
            } else {
                break
            }
        }
        if (col <= 0 || idx >= trimmed.length) return null
        val row = trimmed.substring(idx).toIntOrNull() ?: return null
        if (row <= 0) return null
        return (row - 1) to (col - 1)
    }
}
