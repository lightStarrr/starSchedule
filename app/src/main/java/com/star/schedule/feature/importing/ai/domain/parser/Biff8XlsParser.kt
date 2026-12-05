package com.star.schedule.feature.importing.ai.domain.parser

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 纯 Kotlin 旧版二进制 `.xls`（Excel 97–2003 BIFF8 及早期 BIFF5/7）表格解析器。
 *
 * 支持 `CODEPAGE`、`BOUNDSHEET`、`SST`（含跨 `CONTINUE` 截断续接与富文本/拼音扩展跳过）、
 * `FORMAT`/`XF` 时间数值还原、`LABELSST`/`LABEL`/`RSTRING`/`RK`/`MULRK`/`NUMBER`/`FORMULA`
 * 以及 `MERGEDCELLS` 合并单元格，输出与 `.xlsx` 一致的精简 HTML `<table>`。
 */
internal object Biff8XlsParser {

    fun parse(ole: Ole2CompoundFile): DocumentParseResult {
        val stream = try {
            ole.readStream("Workbook", "WORKBOOK", "Book", "BOOK")
        } catch (err: ZipSizeLimitExceededException) {
            return DocumentParseResult.Failed(err.message ?: "XLS 工作簿流体积超过安全上限")
        } ?: return DocumentParseResult.Failed("OLE2 容器中未找到 Workbook/Book 工作簿流")

        if (stream.size < 8) {
            return DocumentParseResult.Failed("XLS 工作簿流内容过短")
        }

        val records = readRecordsWithContinues(stream)
        if (records.isEmpty()) {
            return DocumentParseResult.Failed("XLS 工作簿中未读取到有效 BIFF 记录")
        }

        var isBiff8 = true
        var ansiCharset: Charset = GB18030_CHARSET
        val boundSheets = ArrayList<BoundSheetInfo>()
        var sst: List<String> = emptyList()
        val customFormats = HashMap<Int, String>()
        val xfFormatIds = ArrayList<Int>()

        // 1) 解析第 1 个子流（Workbook Globals: BOF(0x0005) .. EOF(0x000A)）
        var idx = 0
        var inGlobals = false
        while (idx < records.size) {
            val rec = records[idx]
            when (rec.id) {
                REC_BOF -> {
                    val data = rec.firstChunk
                    if (data.size >= 4) {
                        val ver = data.u16le(0)
                        val dt = data.u16le(2)
                        if (dt == BOF_TYPE_WORKBOOK_GLOBALS) {
                            inGlobals = true
                            isBiff8 = ver >= 0x0600
                        } else if (inGlobals) {
                            break
                        }
                    }
                }

                REC_EOF -> {
                    if (inGlobals) {
                        idx++
                        break
                    }
                }

                REC_CODEPAGE -> {
                    if (inGlobals && rec.firstChunk.size >= 2) {
                        ansiCharset = resolveCodepageCharset(rec.firstChunk.u16le(0))
                    }
                }

                REC_BOUNDSHEET -> {
                    if (inGlobals) {
                        parseBoundSheet(rec.firstChunk, isBiff8, ansiCharset)?.let { boundSheets += it }
                    }
                }

                REC_FORMAT -> {
                    if (inGlobals) {
                        parseFormatRecord(rec, isBiff8, ansiCharset)?.let { (fmtIdx, fmtStr) ->
                            customFormats[fmtIdx] = fmtStr
                        }
                    }
                }

                REC_XF -> {
                    if (inGlobals && rec.firstChunk.size >= 4) {
                        xfFormatIds += rec.firstChunk.u16le(2)
                    }
                }

                REC_SST -> {
                    if (inGlobals) {
                        sst = parseSst(rec.chunks, ansiCharset)
                    }
                }
            }
            idx++
        }

        // 2) 按偏移或顺序定位各个可见 Worksheet 子流
        val recordIndexByOffset = HashMap<Int, Int>(records.size * 2)
        records.forEachIndexed { rIdx, r -> recordIndexByOffset[r.streamOffset] = rIdx }

        data class SheetStart(val name: String?, val startRecordIdx: Int)
        val sheetStarts = ArrayList<SheetStart>()

        for (bs in boundSheets) {
            if (bs.sheetType != 0) continue // 仅解析普通工作表（跳过宏表/图表）
            if (bs.visibility == 2) continue // 跳过 VeryHidden 系统隐藏表
            val startRecIdx = recordIndexByOffset[bs.bofOffset]
            if (startRecIdx != null) {
                sheetStarts += SheetStart(bs.name.takeIf { it.isNotBlank() }, startRecIdx)
            }
        }

        if (sheetStarts.isEmpty()) {
            // 回退：扫描后续所有类型为 Worksheet(0x0010) 的顶层 BOF
            var scanIdx = idx
            var sheetSeq = 1
            while (scanIdx < records.size) {
                val r = records[scanIdx]
                if (r.id == REC_BOF && r.firstChunk.size >= 4 && r.firstChunk.u16le(2) == BOF_TYPE_WORKSHEET) {
                    sheetStarts += SheetStart("Sheet$sheetSeq", scanIdx)
                    sheetSeq++
                }
                scanIdx++
            }
        }

        if (sheetStarts.isEmpty()) {
            return DocumentParseResult.Failed("XLS 文件中未找到可读取的工作表")
        }

        val sections = ArrayList<ParsedDocumentSection>()
        val warnings = ArrayList<String>()

        for (sheetStart in sheetStarts) {
            val parsed = parseWorksheetSubstream(
                records = records,
                startIdx = sheetStart.startRecordIdx,
                isBiff8 = isBiff8,
                ansiCharset = ansiCharset,
                sst = sst,
                xfFormatIds = xfFormatIds,
                customFormats = customFormats,
            )
            if (parsed.truncated) {
                warnings += "工作表「${sheetStart.name ?: "未命名"}」行列数超出上限，已截断超出部分"
            }
            if (parsed.htmlTable.isNotEmpty()) {
                sections += ParsedDocumentSection(
                    title = sheetStart.name,
                    content = parsed.htmlTable,
                )
            }
        }

        if (sections.isEmpty()) {
            return DocumentParseResult.Failed("XLS 工作表中未提取到有效单元格内容")
        }

        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "XLS",
                sections = sections,
                warnings = warnings,
            ),
        )
    }

    private data class BiffRecord(
        val id: Int,
        val streamOffset: Int,
        val chunks: List<ByteArray>,
    ) {
        val firstChunk: ByteArray get() = chunks.firstOrNull() ?: EMPTY_BYTES
    }

    private data class BoundSheetInfo(
        val bofOffset: Int,
        val visibility: Int,
        val sheetType: Int,
        val name: String,
    )

    private data class ParsedSheetResult(
        val htmlTable: String,
        val truncated: Boolean,
    )

    private fun readRecordsWithContinues(stream: ByteArray): List<BiffRecord> {
        val result = ArrayList<BiffRecord>()
        var pos = 0
        while (pos + 4 <= stream.size) {
            val recOffset = pos
            val recId = stream.u16le(pos)
            val recLen = stream.u16le(pos + 2)
            if (recId == 0 && recLen == 0) break
            pos += 4
            val actualLen = recLen.coerceAtMost(stream.size - pos)
            if (actualLen < 0) break
            val mainChunk = stream.copyOfRange(pos, pos + actualLen)
            pos += actualLen

            if (recId == REC_CONTINUE && result.isNotEmpty()) {
                val prev = result.removeAt(result.lastIndex)
                result += prev.copy(chunks = prev.chunks + mainChunk)
            } else {
                result += BiffRecord(
                    id = recId,
                    streamOffset = recOffset,
                    chunks = listOf(mainChunk),
                )
            }
        }
        return result
    }

    private fun parseBoundSheet(
        data: ByteArray,
        isBiff8: Boolean,
        ansiCharset: Charset,
    ): BoundSheetInfo? {
        if (data.size < 8) return null
        val bofPos = data.s32le(0)
        val visibility = data[4].toInt() and 0xFF
        val sheetType = data[5].toInt() and 0xFF
        val cch = data[6].toInt() and 0xFF
        val name = if (isBiff8) {
            if (data.size < 8) "" else readShortUnicodeString(data, offset = 7, charCount = cch, ansiCharset = ansiCharset)
        } else {
            val avail = (data.size - 7).coerceAtLeast(0)
            String(data, 7, cch.coerceAtMost(avail), ansiCharset)
        }
        return BoundSheetInfo(
            bofOffset = bofPos,
            visibility = visibility,
            sheetType = sheetType,
            name = name.trim(),
        )
    }

    private fun parseFormatRecord(
        rec: BiffRecord,
        isBiff8: Boolean,
        ansiCharset: Charset,
    ): Pair<Int, String>? {
        val data = rec.firstChunk
        if (data.size < 4) return null
        val fmtIdx = data.u16le(0)
        val fmtStr = if (isBiff8) {
            if (data.size < 5) return null
            val cursor = BiffChunkedCursor(rec.chunks)
            cursor.skipBytes(2)
            cursor.readXlUnicodeString(ansiCharset)
        } else {
            val byteLen = data[2].toInt() and 0xFF
            val avail = (data.size - 3).coerceAtLeast(0)
            String(data, 3, byteLen.coerceAtMost(avail), ansiCharset)
        }
        return fmtIdx to fmtStr
    }

    private fun parseSst(
        chunks: List<ByteArray>,
        ansiCharset: Charset,
    ): List<String> {
        val first = chunks.firstOrNull() ?: return emptyList()
        if (first.size < 8) return emptyList()
        val uniqueCount = first.s32le(4).coerceIn(0, 200_000)
        if (uniqueCount == 0) return emptyList()

        val cursor = BiffChunkedCursor(chunks)
        cursor.skipBytes(8)
        val result = ArrayList<String>(uniqueCount.coerceAtMost(16_384))
        for (i in 0 until uniqueCount) {
            if (!cursor.hasRemaining()) break
            result += cursor.readXlUnicodeString(ansiCharset)
        }
        return result
    }

    private fun parseWorksheetSubstream(
        records: List<BiffRecord>,
        startIdx: Int,
        isBiff8: Boolean,
        ansiCharset: Charset,
        sst: List<String>,
        xfFormatIds: List<Int>,
        customFormats: Map<Int, String>,
    ): ParsedSheetResult {
        val rowMap = LinkedHashMap<Int, MutableMap<Int, String>>()
        val spans = HashMap<Pair<Int, Int>, CellSpan>()
        var maxRow = -1
        var maxCol = -1
        var truncated = false
        var nestedBofDepth = 0
        var pendingFormulaStringCoord: Pair<Int, Int>? = null

        fun putCell(row: Int, col: Int, text: String) {
            if (row < 0 || col < 0) return
            if (row >= DocumentParserLimits.MAX_GRID_ROWS || col >= DocumentParserLimits.MAX_GRID_COLS) {
                truncated = true
                return
            }
            val cleaned = text.replace("\r\n", "\n").replace('\r', '\n').trim()
            if (cleaned.isEmpty()) return
            rowMap.getOrPut(row) { HashMap() }[col] = cleaned
            if (row > maxRow) maxRow = row
            if (col > maxCol) maxCol = col
        }

        var idx = startIdx + 1
        while (idx < records.size) {
            val rec = records[idx]
            if (rec.id == REC_BOF) {
                nestedBofDepth++
                idx++
                continue
            }
            if (rec.id == REC_EOF) {
                if (nestedBofDepth > 0) {
                    nestedBofDepth--
                    idx++
                    continue
                } else {
                    break
                }
            }
            if (nestedBofDepth > 0) {
                idx++
                continue
            }

            val data = rec.firstChunk
            if (rec.id != REC_STRING) {
                pendingFormulaStringCoord = null
            }

            when (rec.id) {
                REC_LABELSST -> {
                    if (data.size >= 10) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        val sstIdx = data.s32le(6)
                        val str = sst.getOrNull(sstIdx).orEmpty()
                        putCell(row, col, str)
                    }
                }

                REC_LABEL -> {
                    if (data.size >= 8) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        val str = if (isBiff8) {
                            val cursor = BiffChunkedCursor(rec.chunks)
                            cursor.skipBytes(6)
                            cursor.readXlUnicodeString(ansiCharset)
                        } else {
                            val byteLen = data.u16le(6)
                            val avail = (data.size - 8).coerceAtLeast(0)
                            String(data, 8, byteLen.coerceAtMost(avail), ansiCharset)
                        }
                        putCell(row, col, str)
                    }
                }

                REC_RSTRING -> {
                    if (data.size >= 8) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        val cursor = BiffChunkedCursor(rec.chunks)
                        cursor.skipBytes(6)
                        val str = cursor.readXlUnicodeString(ansiCharset)
                        putCell(row, col, str)
                    }
                }

                REC_NUMBER -> {
                    if (data.size >= 14) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        val xf = data.u16le(4)
                        val num = Double.fromBits(data.s64le(6))
                        putCell(row, col, formatBiffNumber(num, xf, xfFormatIds, customFormats))
                    }
                }

                REC_RK -> {
                    if (data.size >= 10) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        val xf = data.u16le(4)
                        val num = decodeRkNumber(data.s32le(6))
                        putCell(row, col, formatBiffNumber(num, xf, xfFormatIds, customFormats))
                    }
                }

                REC_MULRK -> {
                    if (data.size >= 10) {
                        val row = data.u16le(0)
                        val firstCol = data.u16le(2)
                        val lastCol = data.u16le(data.size - 2)
                        val count = ((data.size - 6) / 6).coerceAtMost((lastCol - firstCol + 1).coerceAtLeast(0))
                        for (k in 0 until count) {
                            val off = 4 + k * 6
                            val xf = data.u16le(off)
                            val num = decodeRkNumber(data.s32le(off + 2))
                            putCell(row, firstCol + k, formatBiffNumber(num, xf, xfFormatIds, customFormats))
                        }
                    }
                }

                REC_BOOLERR -> {
                    if (data.size >= 8 && data[7].toInt() == 0) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        putCell(row, col, if (data[6].toInt() != 0) "TRUE" else "FALSE")
                    }
                }

                REC_FORMULA -> {
                    if (data.size >= 14) {
                        val row = data.u16le(0)
                        val col = data.u16le(2)
                        val xf = data.u16le(4)
                        val marker = data.u16le(12)
                        if (marker == 0xFFFF) {
                            val fType = data[6].toInt() and 0xFF
                            if (fType == 0) {
                                pendingFormulaStringCoord = row to col
                            } else if (fType == 1) {
                                putCell(row, col, if (data[8].toInt() != 0) "TRUE" else "FALSE")
                            }
                        } else {
                            val num = Double.fromBits(data.s64le(6))
                            putCell(row, col, formatBiffNumber(num, xf, xfFormatIds, customFormats))
                        }
                    }
                }

                REC_STRING -> {
                    val coord = pendingFormulaStringCoord
                    pendingFormulaStringCoord = null
                    if (coord != null && data.isNotEmpty()) {
                        val str = if (isBiff8) {
                            BiffChunkedCursor(rec.chunks).readXlUnicodeString(ansiCharset)
                        } else if (data.size >= 2) {
                            val len = data.u16le(0)
                            String(data, 2, len.coerceAtMost(data.size - 2), ansiCharset)
                        } else {
                            ""
                        }
                        putCell(coord.first, coord.second, str)
                    }
                }

                REC_MERGEDCELLS -> {
                    parseMergedCells(rec.chunks, spans)
                }
            }
            idx++
        }

        for ((coord, span) in spans) {
            if (coord.first < DocumentParserLimits.MAX_GRID_ROWS &&
                coord.second < DocumentParserLimits.MAX_GRID_COLS
            ) {
                maxRow = maxOf(maxRow, (coord.first + span.rowSpan - 1).coerceAtMost(DocumentParserLimits.MAX_GRID_ROWS - 1))
                maxCol = maxOf(maxCol, (coord.second + span.colSpan - 1).coerceAtMost(DocumentParserLimits.MAX_GRID_COLS - 1))
            }
        }
        if (maxRow < 0 || maxCol < 0) return ParsedSheetResult("", truncated)

        val cappedRows = (maxRow + 1).coerceAtMost(DocumentParserLimits.MAX_GRID_ROWS)
        val cappedCols = (maxCol + 1).coerceAtMost(DocumentParserLimits.MAX_GRID_COLS)
        val grid = List(cappedRows) { r ->
            val cols = rowMap[r]
            List(cappedCols) { c -> cols?.get(c).orEmpty() }
        }
        return ParsedSheetResult(
            htmlTable = renderCompactHtmlTable(grid = grid, spans = spans),
            truncated = truncated,
        )
    }

    private fun parseMergedCells(
        chunks: List<ByteArray>,
        spans: MutableMap<Pair<Int, Int>, CellSpan>,
    ) {
        for (chunk in chunks) {
            if (chunk.size < 2) continue
            val count = chunk.u16le(0)
            var off = 2
            var i = 0
            while (i < count && off + 8 <= chunk.size) {
                val r1 = chunk.u16le(off)
                val r2 = chunk.u16le(off + 2)
                val c1 = chunk.u16le(off + 4)
                val c2 = chunk.u16le(off + 6)
                if (r2 >= r1 && c2 >= c1 &&
                    r1 < DocumentParserLimits.MAX_GRID_ROWS &&
                    c1 < DocumentParserLimits.MAX_GRID_COLS &&
                    (r2 > r1 || c2 > c1)
                ) {
                    spans[r1 to c1] = CellSpan(
                        rowSpan = r2 - r1 + 1,
                        colSpan = c2 - c1 + 1,
                    )
                }
                off += 8
                i++
            }
        }
    }

    private fun readShortUnicodeString(
        data: ByteArray,
        offset: Int,
        charCount: Int,
        ansiCharset: Charset,
    ): String {
        if (charCount <= 0 || offset >= data.size) return ""
        val flags = data[offset].toInt() and 0xFF
        val highByte = (flags and 0x01) != 0
        val start = offset + 1
        if (start >= data.size) return ""
        return if (highByte) {
            val byteLen = (charCount * 2).coerceAtMost((data.size - start) and 0x7FFFFFFE)
            String(data, start, byteLen, StandardCharsets.UTF_16LE)
        } else {
            val byteLen = charCount.coerceAtMost(data.size - start)
            // BIFF8 压缩字符集定义为 ISO-8859-1（低字节为 U+0000..U+00FF），若存在高位非 ASCII 兼容回退
            String(data, start, byteLen, StandardCharsets.ISO_8859_1)
        }
    }

    internal fun decodeRkNumber(rk: Int): Double {
        val raw = if ((rk and 0x02) != 0) {
            (rk shr 2).toDouble()
        } else {
            val bits = (rk.toLong() and -4L) shl 32
            Double.fromBits(bits)
        }
        return if ((rk and 0x01) != 0) raw / 100.0 else raw
    }

    private fun formatBiffNumber(
        value: Double,
        xfIndex: Int,
        xfFormatIds: List<Int>,
        customFormats: Map<Int, String>,
    ): String {
        if (!value.isFinite()) return ""
        val fmtId = xfFormatIds.getOrNull(xfIndex)
        if (fmtId != null && isTimeOnlyFormat(fmtId, customFormats[fmtId]) && value >= 0.0 && value < 1.0) {
            val totalMinutes = (value * 1440.0).roundToInt().coerceIn(0, 1439)
            val hh = totalMinutes / 60
            val mm = totalMinutes % 60
            return "%02d:%02d".format(hh, mm)
        }
        val rounded = value.roundToLong()
        return if (abs(value - rounded.toDouble()) < 1e-9) {
            rounded.toString()
        } else {
            value.toBigDecimal().stripTrailingZeros().toPlainString()
        }
    }

    private fun isTimeOnlyFormat(fmtId: Int, customPattern: String?): Boolean {
        if (fmtId in 18..21 || fmtId in 45..47) return true
        if (customPattern.isNullOrBlank()) return false
        val cleaned = customPattern.lowercase()
            .replace(QUOTED_TEXT_REGEX, "")
            .replace(COLOR_BRACKET_REGEX, "")
        return 'h' in cleaned && 'm' in cleaned && 'y' !in cleaned && 'd' !in cleaned
    }

    private fun resolveCodepageCharset(codepage: Int): Charset = when (codepage) {
        936, 54936 -> GB18030_CHARSET
        950 -> runCatching { Charset.forName("Big5") }.getOrDefault(GB18030_CHARSET)
        1200 -> StandardCharsets.UTF_16LE
        65001 -> StandardCharsets.UTF_8
        else -> GB18030_CHARSET
    }

    /**
     * 严格遵循 `[MS-XLS]` §2.5.293 `XLUnicodeRichExtendedString` 跨 `CONTINUE` 块游标：
     * 字符串正文跨块时首字节携带新压缩标志（`0x00` 单字节 / `0x01` UTF-16LE），
     * 而富文本格式段与东亚拼音扩展段跨块时直接拼接原始字节。
     */
    private class BiffChunkedCursor(
        private val chunks: List<ByteArray>,
    ) {
        private var chunkIdx = 0
        private var offsetInChunk = 0

        fun hasRemaining(): Boolean {
            advanceEmptyChunks()
            return chunkIdx < chunks.size
        }

        fun skipBytes(count: Int) {
            var rem = count
            while (rem > 0 && hasRemaining()) {
                val cur = chunks[chunkIdx]
                val avail = cur.size - offsetInChunk
                val step = minOf(rem, avail)
                offsetInChunk += step
                rem -= step
                if (offsetInChunk >= cur.size) {
                    chunkIdx++
                    offsetInChunk = 0
                }
            }
        }

        fun readU8(): Int {
            if (!hasRemaining()) return 0
            val b = chunks[chunkIdx][offsetInChunk].toInt() and 0xFF
            offsetInChunk++
            return b
        }

        fun readU16(): Int = readU8() or (readU8() shl 8)

        fun readS32(): Int =
            readU8() or (readU8() shl 8) or (readU8() shl 16) or (readU8() shl 24)

        fun readXlUnicodeString(ansiCharset: Charset): String {
            if (!hasRemaining()) return ""
            val cch = readU16()
            val flags = readU8()
            var isUtf16 = (flags and 0x01) != 0
            val hasExt = (flags and 0x04) != 0
            val hasRich = (flags and 0x08) != 0

            val richRunCount = if (hasRich) readU16() else 0
            val extByteCount = if (hasExt) readS32().coerceAtLeast(0) else 0

            val sb = StringBuilder(cch.coerceAtMost(4096))
            var charsLeft = cch
            while (charsLeft > 0 && hasRemaining()) {
                val cur = chunks[chunkIdx]
                var availBytes = cur.size - offsetInChunk
                if (availBytes <= 0) {
                    chunkIdx++
                    offsetInChunk = 0
                    if (!hasRemaining()) break
                    // 跨 CONTINUE 块续读正文字符时，新块第 1 字节是新的压缩位标志
                    isUtf16 = (readU8() and 0x01) != 0
                    continue
                }

                if (isUtf16) {
                    val charsInThisChunk = minOf(charsLeft, availBytes / 2)
                    if (charsInThisChunk > 0) {
                        val byteLen = charsInThisChunk * 2
                        sb.append(String(cur, offsetInChunk, byteLen, StandardCharsets.UTF_16LE))
                        offsetInChunk += byteLen
                        charsLeft -= charsInThisChunk
                    } else {
                        // 罕见边界：块尾仅剩 1 字节，跨块组合 1 个 UTF-16 字符
                        val lo = readU8()
                        val hi = readU8()
                        sb.append(((hi shl 8) or lo).toChar())
                        charsLeft--
                    }
                } else {
                    val charsInThisChunk = minOf(charsLeft, availBytes)
                    // BIFF8 单字节压缩段为 ISO-8859-1（U+0000..U+00FF 低位直映）
                    for (k in 0 until charsInThisChunk) {
                        sb.append((cur[offsetInChunk + k].toInt() and 0xFF).toChar())
                    }
                    offsetInChunk += charsInThisChunk
                    charsLeft -= charsInThisChunk
                }

                if (charsLeft > 0 && offsetInChunk >= cur.size) {
                    chunkIdx++
                    offsetInChunk = 0
                    if (!hasRemaining()) break
                    isUtf16 = (readU8() and 0x01) != 0
                }
            }

            if (richRunCount > 0) {
                skipBytes(richRunCount * 4)
            }
            if (extByteCount > 0) {
                skipBytes(extByteCount)
            }
            @Suppress("UNUSED_PARAMETER")
            val ignored = ansiCharset
            return sb.toString()
        }

        private fun advanceEmptyChunks() {
            while (chunkIdx < chunks.size && offsetInChunk >= chunks[chunkIdx].size) {
                chunkIdx++
                offsetInChunk = 0
            }
        }
    }

    private val EMPTY_BYTES = ByteArray(0)
    private val GB18030_CHARSET: Charset = runCatching { Charset.forName("GB18030") }
        .getOrElse { Charset.forName("GBK") }
    private val QUOTED_TEXT_REGEX = Regex(""""[^"]*"""")
    private val COLOR_BRACKET_REGEX = Regex("""\[[^\]]*]""")

    private const val REC_FORMULA = 0x0006
    private const val REC_EOF = 0x000A
    private const val REC_CONTINUE = 0x003C
    private const val REC_CODEPAGE = 0x0042
    private const val REC_BOUNDSHEET = 0x0085
    private const val REC_MULRK = 0x00BD
    private const val REC_RSTRING = 0x00D6
    private const val REC_XF = 0x00E0
    private const val REC_MERGEDCELLS = 0x00E5
    private const val REC_SST = 0x00FC
    private const val REC_LABELSST = 0x00FD
    private const val REC_NUMBER = 0x0203
    private const val REC_LABEL = 0x0204
    private const val REC_BOOLERR = 0x0205
    private const val REC_STRING = 0x0207
    private const val REC_RK = 0x027E
    private const val REC_FORMAT = 0x041E
    private const val REC_BOF = 0x0809

    private const val BOF_TYPE_WORKBOOK_GLOBALS = 0x0005
    private const val BOF_TYPE_WORKSHEET = 0x0010
}
