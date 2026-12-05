package com.star.schedule.feature.importing.ai.domain.parser

import java.util.zip.ZipException
import org.w3c.dom.Element

/**
 * 纯 Kotlin `.docx` 解析器（基于 `ZipInputStream` + DOM XML，零第三方依赖）。
 *
 * 按正文流顺序提取段落文本及 `<w:tbl>` 表格，保留 `gridSpan`（colspan）与 `vMerge`（rowspan）。
 */
internal object DocxDocumentParser {

    fun parse(zipBytes: ByteArray): DocumentParseResult {
        val entries = try {
            readZipEntriesBounded(zipBytes, wantedNames = setOf("word/document.xml"))
        } catch (err: ZipSizeLimitExceededException) {
            return DocumentParseResult.Failed(err.message ?: "Word 文档解压后过大")
        } catch (err: ZipException) {
            return DocumentParseResult.Failed("无效的 DOCX 压缩文件：${err.message ?: "无法解压"}")
        }

        val docBytes = entries["word/document.xml"]
            ?: return DocumentParseResult.Failed("DOCX 中未找到 word/document.xml")
        val doc = runCatching { parseXmlSafely(docBytes) }.getOrElse { err ->
            return DocumentParseResult.Failed("DOCX XML 解析失败：${err.message ?: "格式异常"}")
        }
        val body = doc.documentElement?.childElements("body")?.firstOrNull()
            ?: return DocumentParseResult.Failed("DOCX 中未找到正文体")

        val blocks = ArrayList<String>()
        collectBodyBlocks(body, blocks)

        if (blocks.isEmpty()) {
            return DocumentParseResult.Failed("DOCX 中未提取到文本或表格内容")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "DOCX",
                sections = listOf(
                    ParsedDocumentSection(
                        title = null,
                        content = blocks.joinToString("\n\n"),
                    ),
                ),
            ),
        )
    }

    /**
     * 解析教务系统常见的伪 `.doc` —— Word 2003 WordprocessingML XML（`<w:wordDocument>`）。
     */
    fun parseWord2003Xml(xmlBytes: ByteArray): DocumentParseResult {
        val doc = runCatching { parseXmlSafely(xmlBytes) }.getOrElse { err ->
            return DocumentParseResult.Failed("Word XML 解析失败：${err.message ?: "格式异常"}")
        }
        val body = doc.documentElement?.childElements("body")?.firstOrNull()
            ?: return DocumentParseResult.Failed("Word XML 中未找到 w:body 节点")

        val blocks = ArrayList<String>()
        collectBodyBlocks(body, blocks)
        if (blocks.isEmpty()) {
            return DocumentParseResult.Failed("Word XML 中未提取到文本或表格内容")
        }
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "Word XML",
                sections = listOf(
                    ParsedDocumentSection(
                        title = null,
                        content = blocks.joinToString("\n\n"),
                    ),
                ),
            ),
        )
    }

    private fun collectBodyBlocks(container: Element, blocks: MutableList<String>) {
        for (child in container.childElements()) {
            when (child.localTagName()) {
                "p" -> {
                    val text = extractParagraphText(child).trim()
                    if (text.isNotEmpty()) {
                        blocks += text
                    }
                }
                "tbl" -> {
                    val tableHtml = extractTableHtml(child)
                    if (tableHtml.isNotEmpty()) {
                        blocks += tableHtml
                    }
                }
                // Word 2003 XML 常将段落与表格包裹在 wx:sect / wx:sub-section / sdtContent 内
                "sect", "sub-section", "sdt", "sdtContent" -> {
                    collectBodyBlocks(child, blocks)
                }
            }
        }
    }

    private fun extractTableHtml(tblEl: Element): String {
        val grid = ArrayList<MutableList<String>>()
        val spans = HashMap<Pair<Int, Int>, CellSpan>()
        val activeVerticalMerges = HashMap<Int, Pair<Int, Int>>() // col -> (anchorRow, colSpan)

        var rowIdx = 0
        for (trEl in tblEl.childElements("tr")) {
            if (rowIdx >= DocumentParserLimits.MAX_GRID_ROWS) break
            val rowList = mutableListOf<String>()
            var colIdx = 0

            for (tcEl in trEl.childElements("tc")) {
                if (colIdx >= DocumentParserLimits.MAX_GRID_COLS) break
                val tcPr = tcEl.childElements("tcPr").firstOrNull()
                val colSpan = tcPr?.childElements("gridSpan")?.firstOrNull()
                    ?.attrByLocalName("val")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                // DOCX 使用 vMerge，Word 2003 XML 使用全小写 vmerge
                val vMergeEl = tcPr?.childElements()?.firstOrNull {
                    it.localTagName().equals("vMerge", ignoreCase = true)
                }
                val vMergeVal = vMergeEl?.attrByLocalName("val")
                val cellText = extractCellText(tcEl)

                while (rowList.size < colIdx) {
                    rowList.add("")
                }

                if (vMergeEl != null && !vMergeVal.equals("restart", ignoreCase = true)) {
                    // 向下继续合并：把文本附加到起始格（若继续格也有残留文字），同时扩增起始格 rowSpan。
                    val anchor = activeVerticalMerges[colIdx]
                    if (anchor != null) {
                        val anchorRow = anchor.first
                        if (cellText.isNotEmpty()) {
                            val prevText = grid[anchorRow].getOrNull(colIdx).orEmpty()
                            if (prevText.isEmpty()) {
                                grid[anchorRow][colIdx] = cellText
                            } else if (cellText != prevText) {
                                grid[anchorRow][colIdx] = "$prevText\n$cellText"
                            }
                        }
                        val existingSpan = spans[anchorRow to colIdx] ?: CellSpan(1, anchor.second)
                        spans[anchorRow to colIdx] = CellSpan(
                            rowSpan = (rowIdx - anchorRow + 1),
                            colSpan = existingSpan.colSpan,
                        )
                    }
                    repeat(colSpan) { rowList.add("") }
                } else {
                    if (vMergeEl != null && vMergeVal.equals("restart", ignoreCase = true)) {
                        activeVerticalMerges[colIdx] = rowIdx to colSpan
                    } else {
                        for (c in colIdx until (colIdx + colSpan)) {
                            activeVerticalMerges.remove(c)
                        }
                    }
                    if (colSpan > 1) {
                        spans[rowIdx to colIdx] = CellSpan(rowSpan = 1, colSpan = colSpan)
                    }
                    rowList.add(cellText)
                    repeat(colSpan - 1) { rowList.add("") }
                }
                colIdx += colSpan
            }

            grid.add(rowList)
            rowIdx++
        }

        return renderCompactHtmlTable(grid = grid, spans = spans)
    }

    private fun extractCellText(tcEl: Element): String {
        val lines = ArrayList<String>()
        for (child in tcEl.childElements()) {
            when (child.localTagName()) {
                "p" -> {
                    val pText = extractParagraphText(child).trim()
                    if (pText.isNotEmpty()) lines += pText
                }
                "tbl" -> {
                    // 嵌套表平铺文本行，避免破坏外层网格结构
                    for (nestedRow in child.childElements("tr")) {
                        val rowText = nestedRow.childElements("tc")
                            .map { extractCellText(it) }
                            .filter { it.isNotEmpty() }
                            .joinToString(" | ")
                        if (rowText.isNotEmpty()) lines += rowText
                    }
                }
            }
        }
        return lines.joinToString("\n")
    }

    private fun extractParagraphText(node: Element): String {
        val sb = StringBuilder()
        appendTextNodes(node, sb)
        return sb.toString()
    }

    private fun appendTextNodes(element: Element, sb: StringBuilder) {
        for (child in element.childElements()) {
            when (child.localTagName()) {
                "t", "delText", "instrText" -> sb.append(child.textContent.orEmpty())
                "tab" -> sb.append('\t')
                "br", "cr" -> sb.append('\n')
                "pPr", "rPr" -> Unit
                else -> appendTextNodes(child, sb)
            }
        }
    }
}
