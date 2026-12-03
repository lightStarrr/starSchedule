package com.star.schedule.feature.importing.ai.domain.parser

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

data class ParsedDocumentSection(
    val title: String?,
    val content: String,
)

data class ParsedDocument(
    val formatLabel: String,
    val sections: List<ParsedDocumentSection>,
    val warnings: List<String> = emptyList(),
)

sealed interface DocumentParseResult {
    data class Success(val document: ParsedDocument) : DocumentParseResult
    data class RequiresVisual(val formatLabel: String, val message: String) : DocumentParseResult
    data class UnsupportedBinary(val formatLabel: String, val message: String) : DocumentParseResult
    data class Failed(val message: String) : DocumentParseResult
}

internal object DocumentParserLimits {
    const val MAX_RAW_FILE_BYTES = 16 * 1024 * 1024
    const val MAX_ZIP_ENTRY_BYTES = 10 * 1024 * 1024
    const val MAX_ZIP_TOTAL_BYTES = 24 * 1024 * 1024
    const val MAX_GRID_ROWS = 500
    const val MAX_GRID_COLS = 64
}

internal class CellSpan(
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
)

/**
 * 将二维单元格矩阵渲染为极简 HTML `<table>`，剥离所有样式仅保留跨行/跨列语义。
 */
internal fun renderCompactHtmlTable(
    grid: List<List<String>>,
    spans: Map<Pair<Int, Int>, CellSpan> = emptyMap(),
    headerRowCount: Int = 0,
): String {
    if (grid.isEmpty()) return ""
    var maxRow = -1
    var maxCol = -1
    for (r in grid.indices) {
        val row = grid[r]
        for (c in row.indices) {
            val span = spans[r to c]
            val hasSpan = span != null && (span.rowSpan > 1 || span.colSpan > 1)
            if (row[c].isNotBlank() || hasSpan) {
                if (r > maxRow) maxRow = r
                val spanEndCol = c + ((span?.colSpan ?: 1) - 1)
                if (spanEndCol > maxCol) maxCol = spanEndCol
                val spanEndRow = r + ((span?.rowSpan ?: 1) - 1)
                if (spanEndRow > maxRow) maxRow = spanEndRow
            }
        }
    }
    if (maxRow < 0 || maxCol < 0) return ""

    val cappedRows = (maxRow + 1).coerceAtMost(DocumentParserLimits.MAX_GRID_ROWS)
    val cappedCols = (maxCol + 1).coerceAtMost(DocumentParserLimits.MAX_GRID_COLS)
    val covered = Array(cappedRows) { BooleanArray(cappedCols) }

    val sb = StringBuilder(cappedRows * cappedCols * 16)
    sb.append("<table>\n")
    for (r in 0 until cappedRows) {
        val tag = if (r < headerRowCount) "th" else "td"
        sb.append("  <tr>")
        val row = grid.getOrNull(r)
        for (c in 0 until cappedCols) {
            if (covered[r][c]) continue
            val rawSpan = spans[r to c]
            val rowSpan = (rawSpan?.rowSpan ?: 1).coerceIn(1, cappedRows - r)
            val colSpan = (rawSpan?.colSpan ?: 1).coerceIn(1, cappedCols - c)
            for (dr in 0 until rowSpan) {
                for (dc in 0 until colSpan) {
                    if (dr != 0 || dc != 0) {
                        covered[r + dr][c + dc] = true
                    }
                }
            }
            sb.append('<').append(tag)
            if (rowSpan > 1) sb.append(" rowspan=\"").append(rowSpan).append('"')
            if (colSpan > 1) sb.append(" colspan=\"").append(colSpan).append('"')
            sb.append('>')
            val cellText = row?.getOrNull(c).orEmpty().trim()
            sb.append(escapeHtmlCell(cellText))
            sb.append("</").append(tag).append('>')
        }
        sb.append("</tr>\n")
    }
    sb.append("</table>")
    return sb.toString()
}

internal fun escapeHtmlCell(text: String): String {
    if (text.isEmpty()) return ""
    val sb = StringBuilder(text.length + 8)
    for (ch in text) {
        when (ch) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

internal class ZipSizeLimitExceededException(message: String) : IllegalStateException(message)

/**
 * 读取已知或未知长度流，超出 [maxBytes] 时抛 [ZipSizeLimitExceededException]。
 */
internal fun readStreamBounded(
    input: InputStream,
    maxBytes: Int,
): ByteArray {
    val buffer = ByteArray(8192)
    val output = ByteArrayOutputStream()
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        total += read
        if (total > maxBytes) {
            throw ZipSizeLimitExceededException("文件或压缩条目体积超过安全上限（${maxBytes / (1024 * 1024)} MiB）")
        }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

internal fun readZipEntriesBounded(
    zipBytes: ByteArray,
    wantedNames: Set<String>? = null,
    namePredicate: ((String) -> Boolean)? = null,
): Map<String, ByteArray> {
    val entries = LinkedHashMap<String, ByteArray>()
    var cumulativeBytes = 0L
    ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
        while (true) {
            val entry = zis.nextEntry ?: break
            val name = entry.name.replace('\\', '/').trimStart('/')
            val shouldRead = !entry.isDirectory && (
                (wantedNames != null && name in wantedNames) ||
                    (namePredicate != null && namePredicate(name)) ||
                    (wantedNames == null && namePredicate == null)
                )
            if (shouldRead) {
                val entryBytes = readStreamBounded(zis, DocumentParserLimits.MAX_ZIP_ENTRY_BYTES)
                cumulativeBytes += entryBytes.size
                if (cumulativeBytes > DocumentParserLimits.MAX_ZIP_TOTAL_BYTES) {
                    throw ZipSizeLimitExceededException("压缩包解压总大小超过安全上限")
                }
                entries[name] = entryBytes
            }
            zis.closeEntry()
        }
    }
    return entries
}

internal fun parseXmlSafely(bytes: ByteArray): Document {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { isXIncludeAware = false }
        runCatching { isExpandEntityReferences = false }
    }
    val builder = factory.newDocumentBuilder()
    return builder.parse(ByteArrayInputStream(bytes))
}

internal fun Node.childElements(localName: String? = null): List<Element> {
    val list = ArrayList<Element>()
    var cur = firstChild
    while (cur != null) {
        if (cur is Element) {
            val name = cur.localName ?: cur.nodeName.substringAfter(':')
            if (localName == null || name == localName) {
                list.add(cur)
            }
        }
        cur = cur.nextSibling
    }
    return list
}

internal fun Element.localTagName(): String =
    localName ?: nodeName.substringAfter(':')

internal fun Element.attrByLocalName(localName: String): String? {
    val exact = getAttribute(localName)
    if (exact.isNotEmpty()) return exact
    val attrs = attributes
    for (i in 0 until attrs.length) {
        val item = attrs.item(i)
        val itemLocal = item.localName ?: item.nodeName.substringAfter(':')
        if (itemLocal == localName) return item.nodeValue
    }
    return null
}
