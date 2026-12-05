package com.star.schedule.feature.importing.ai.domain.parser

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * 纯 Kotlin 旧版二进制 `.doc`（Word 97–2003 `[MS-DOC]`）解析器。
 *
 * 通过读取 `WordDocument` 流中的 `FIB` 头与 `1Table`/`0Table` 流中的 `Clx`（Piece Table）提取正文字符流，
 * 并结合 `PlcfBtePapx` 段落属性页（`PapxFkp` 中的 `sprmPFTtp = 0x2417`）精确识别表格行结束符与空单元格，
 * 将 Word 表格还原为精简 HTML `<table>`、将普通段落与域结果还原为有序纯文本。
 */
internal object DocBinaryParser {

    fun parse(ole: Ole2CompoundFile): DocumentParseResult {
        val wordDoc = try {
            ole.readStream("WordDocument", "WORDDOCUMENT")
        } catch (err: ZipSizeLimitExceededException) {
            return DocumentParseResult.Failed(err.message ?: "DOC 正文流体积超过安全上限")
        } ?: return DocumentParseResult.Failed("OLE2 容器中未找到 WordDocument 流")

        if (wordDoc.size < 68) {
            return DocumentParseResult.Failed("DOC WordDocument 流头部损坏")
        }

        val wIdent = wordDoc.u16le(0)
        if (wIdent != 0xA5EC && wIdent != 0xA5DC) {
            return DocumentParseResult.Failed("不支持的二进制 Word 版本标识：0x${wIdent.toString(16)}")
        }

        val flags = wordDoc.u16le(0x000A)
        if ((flags and 0x0100) != 0) {
            return DocumentParseResult.Failed("该 Word 文档设有密码加密，无法离线读取")
        }

        // Word 6.0 / 95 简版头回退提取
        if (wIdent == 0xA5DC) {
            return parseWord95Fallback(wordDoc)
        }

        // 动态计算 FibRgW97 / FibRgLw97 / FibRgFcLcb97 偏移（兼容不同版本 FIB 扩展表长度）
        val csw = wordDoc.u16le(32)
        val lwCountOffset = 32 + 2 + csw * 2
        if (lwCountOffset + 2 > wordDoc.size) {
            return DocumentParseResult.Failed("DOC FIB 结构异常（FibRgW 越界）")
        }
        val cslw = wordDoc.u16le(lwCountOffset)
        val lwStart = lwCountOffset + 2
        val fcLcbCountOffset = lwStart + cslw * 4
        if (lwStart + 16 > wordDoc.size || fcLcbCountOffset + 2 > wordDoc.size) {
            return DocumentParseResult.Failed("DOC FIB 结构异常（FibRgLw 越界）")
        }

        val ccpText = wordDoc.s32le(lwStart + 12).coerceAtLeast(0)
        val cbRgFcLcb = wordDoc.u16le(fcLcbCountOffset)
        val fcLcbStart = fcLcbCountOffset + 2

        val use1Table = (flags and 0x0200) != 0
        val primaryTableName = if (use1Table) "1Table" else "0Table"
        val fallbackTableName = if (use1Table) "0Table" else "1Table"
        val tableStream = try {
            ole.readStream(primaryTableName, fallbackTableName)
        } catch (err: ZipSizeLimitExceededException) {
            return DocumentParseResult.Failed(err.message ?: "DOC 表格流体积超过安全上限")
        }

        // 读取 PlcfBtePapx（第 13 对 fc/lcb），提取所有表格行结束段落（fTtp = true）在 WordDocument 中的结束字节偏移
        val ttpParaEndFcSet: Set<Int> = if (tableStream != null && cbRgFcLcb > 13 && fcLcbStart + 14 * 8 <= wordDoc.size) {
            val fcPapx = wordDoc.s32le(fcLcbStart + 13 * 8)
            val lcbPapx = wordDoc.s32le(fcLcbStart + 13 * 8 + 4)
            extractTtpParagraphEndOffsets(wordDoc, tableStream, fcPapx, lcbPapx)
        } else {
            emptySet()
        }

        // 读取 Clx Piece Table（第 33 对 fc/lcb）解码各文本片段及其对应的 WordDocument 字节偏移
        val pieces: List<DecodedPiece> = if (tableStream != null && cbRgFcLcb > 33 && fcLcbStart + 34 * 8 <= wordDoc.size) {
            val fcClx = wordDoc.s32le(fcLcbStart + 33 * 8)
            val lcbClx = wordDoc.s32le(fcLcbStart + 33 * 8 + 4)
            readClxPieces(wordDoc, tableStream, fcClx, lcbClx, ccpText)
        } else {
            emptyList()
        }

        val charStream = if (pieces.isNotEmpty()) {
            flattenPieces(pieces, ccpText)
        } else {
            // 极端缺失 Clx 时按 FIB fcMin..fcMac 回退读取
            val fcMin = wordDoc.s32le(0x0018).coerceIn(0, wordDoc.size)
            val fcMac = wordDoc.s32le(0x001C).coerceIn(fcMin, wordDoc.size)
            val text = TextEncodingDecoder.decode(wordDoc.copyOfRange(fcMin, fcMac))
            CharStreamWithOffsets(text = text, endByteOffsets = IntArray(text.length) { -1 })
        }

        val blocks = buildStructuredBlocks(charStream, ttpParaEndFcSet)
        if (blocks.isEmpty()) {
            return DocumentParseResult.Failed("DOC 文档中未提取到有效文本或表格内容")
        }

        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "DOC",
                sections = listOf(
                    ParsedDocumentSection(
                        title = null,
                        content = blocks.joinToString("\n\n"),
                    ),
                ),
            ),
        )
    }

    private fun parseWord95Fallback(wordDoc: ByteArray): DocumentParseResult {
        if (wordDoc.size < 0x20) return DocumentParseResult.Failed("Word 95 文档内容过短")
        val fcMin = wordDoc.s32le(0x0018).coerceIn(0, wordDoc.size)
        val fcMac = wordDoc.s32le(0x001C).coerceIn(fcMin, wordDoc.size)
        if (fcMac <= fcMin) return DocumentParseResult.Failed("Word 95 正文区间为空")
        val rawSlice = wordDoc.copyOfRange(fcMin, fcMac)
        val text = String(rawSlice, GB18030_CHARSET)
        val blocks = buildStructuredBlocks(
            CharStreamWithOffsets(text, IntArray(text.length) { -1 }),
            emptySet(),
        )
        if (blocks.isEmpty()) return DocumentParseResult.Failed("Word 95 文档未提取到有效内容")
        return DocumentParseResult.Success(
            ParsedDocument(
                formatLabel = "DOC",
                sections = listOf(ParsedDocumentSection(title = null, content = blocks.joinToString("\n\n"))),
            ),
        )
    }

    private data class DecodedPiece(
        val text: String,
        val endByteOffsets: IntArray,
    )

    private class CharStreamWithOffsets(
        val text: String,
        val endByteOffsets: IntArray,
    )

    private fun readClxPieces(
        wordDoc: ByteArray,
        tableStream: ByteArray,
        fcClx: Int,
        lcbClx: Int,
        ccpText: Int,
    ): List<DecodedPiece> {
        if (fcClx < 0 || lcbClx <= 0 || fcClx + lcbClx > tableStream.size) return emptyList()
        var pos = fcClx
        val end = fcClx + lcbClx

        // 跳过可选的 RgPrc (clxt == 0x01)
        while (pos < end && (tableStream[pos].toInt() and 0xFF) == 0x01) {
            if (pos + 3 > end) return emptyList()
            val cbGrpprl = tableStream.s16le(pos + 1).coerceAtLeast(0)
            pos += 3 + cbGrpprl
        }

        // 定位 Pcdt (clxt == 0x02)
        if (pos + 5 > end || (tableStream[pos].toInt() and 0xFF) != 0x02) return emptyList()
        val lcbPcd = tableStream.s32le(pos + 1)
        pos += 5
        if (lcbPcd < 16 || pos + lcbPcd > end) return emptyList()

        // PlcPcd: (n + 1) 个 4B CP + n 个 8B Pcd => lcbPcd = 4 * (n + 1) + 8 * n = 12 * n + 4
        val pieceCount = (lcbPcd - 4) / 12
        if (pieceCount <= 0) return emptyList()

        val cpOffsets = IntArray(pieceCount + 1) { idx ->
            tableStream.s32le(pos + idx * 4)
        }
        val pcdStart = pos + (pieceCount + 1) * 4

        val pieces = ArrayList<DecodedPiece>(pieceCount)
        var accumulatedCp = 0
        val targetMaxCp = if (ccpText > 0) ccpText else Int.MAX_VALUE

        for (i in 0 until pieceCount) {
            if (accumulatedCp >= targetMaxCp) break
            val cpStart = cpOffsets[i]
            val cpEnd = cpOffsets[i + 1]
            val fullCharCount = (cpEnd - cpStart).coerceAtLeast(0)
            if (fullCharCount == 0) continue

            val neededChars = minOf(fullCharCount, targetMaxCp - accumulatedCp)
            val pcdOff = pcdStart + i * 8
            val rawFc = tableStream.s32le(pcdOff + 2)
            val isCompressed = (rawFc and 0x40000000) != 0
            val fcValue = rawFc and 0x3FFFFFFF

            if (isCompressed) {
                // [MS-DOC] §2.8.35：fCompressed = 1 时真实文件偏移为 fc / 2，每字符 1 字节 CP1252
                val byteStart = fcValue ushr 1
                val avail = (wordDoc.size - byteStart).coerceAtLeast(0)
                val count = minOf(neededChars, avail)
                if (count > 0) {
                    val chars = CharArray(count)
                    val endOffsets = IntArray(count)
                    for (k in 0 until count) {
                        val b = wordDoc[byteStart + k].toInt() and 0xFF
                        chars[k] = decodeCp1252Byte(b)
                        endOffsets[k] = byteStart + k + 1
                    }
                    pieces += DecodedPiece(String(chars), endOffsets)
                }
            } else {
                // fCompressed = 0 时每 UTF-16 代码单元 2 字节 UTF-16LE
                val byteStart = fcValue
                val availChars = ((wordDoc.size - byteStart).coerceAtLeast(0)) / 2
                val count = minOf(neededChars, availChars)
                if (count > 0) {
                    val str = String(wordDoc, byteStart, count * 2, StandardCharsets.UTF_16LE)
                    val endOffsets = IntArray(str.length) { k -> byteStart + (k + 1) * 2 }
                    pieces += DecodedPiece(str, endOffsets)
                }
            }
            accumulatedCp += neededChars
        }
        return pieces
    }

    private fun flattenPieces(
        pieces: List<DecodedPiece>,
        ccpText: Int,
    ): CharStreamWithOffsets {
        val totalLen = pieces.sumOf { it.text.length }
        val cappedLen = if (ccpText > 0) minOf(totalLen, ccpText) else totalLen
        val sb = StringBuilder(cappedLen)
        val offsets = IntArray(cappedLen)
        var cursor = 0
        for (piece in pieces) {
            val copyCount = minOf(piece.text.length, cappedLen - cursor)
            if (copyCount <= 0) break
            sb.append(piece.text, 0, copyCount)
            System.arraycopy(piece.endByteOffsets, 0, offsets, cursor, copyCount)
            cursor += copyCount
        }
        return CharStreamWithOffsets(sb.toString(), offsets)
    }

    /**
     * 扫描 `PlcfBtePapx` 指向的所有 512B `PapxFkp` 页，找出带有 `sprmPFTtp (0x2417)` 或
     * `sprmPFInnerTtp (0x244C)` 标记的表格行结束段落，返回其段落末尾字节偏移 `fcEnd` 集合。
     */
    private fun extractTtpParagraphEndOffsets(
        wordDoc: ByteArray,
        tableStream: ByteArray,
        fcPlcfBtePapx: Int,
        lcbPlcfBtePapx: Int,
    ): Set<Int> {
        if (fcPlcfBtePapx < 0 || lcbPlcfBtePapx < 12 || fcPlcfBtePapx + lcbPlcfBtePapx > tableStream.size) {
            return emptySet()
        }
        // PlcBtePapx: (n + 1) 个 4B fc + n 个 4B PnBtePapx => lcb = 8 * n + 4
        val count = (lcbPlcfBtePapx - 4) / 8
        if (count <= 0) return emptySet()

        val ttpEnds = HashSet<Int>()
        val pnStart = fcPlcfBtePapx + (count + 1) * 4
        for (i in 0 until count) {
            val pn = tableStream.s32le(pnStart + i * 4) and 0x003FFFFF
            val pageOff = pn * 512
            if (pageOff < 0 || pageOff + 512 > wordDoc.size) continue

            val cpara = wordDoc[pageOff + 511].toInt() and 0xFF
            if (cpara <= 0 || (cpara + 1) * 4 + cpara * 13 > 511) continue
            val bxBase = pageOff + (cpara + 1) * 4

            for (p in 0 until cpara) {
                val fcEnd = wordDoc.s32le(pageOff + (p + 1) * 4)
                val bOffset = wordDoc[bxBase + p * 13].toInt() and 0xFF
                if (bOffset == 0) continue
                val papxOff = pageOff + bOffset * 2
                if (papxOff >= pageOff + 511) continue

                val cb = wordDoc[papxOff].toInt() and 0xFF
                val (grpprlStart, grpprlLen) = if (cb == 0) {
                    if (papxOff + 2 > pageOff + 511) continue
                    val cb2 = wordDoc[papxOff + 1].toInt() and 0xFF
                    // istd 占 2B，grpprl 紧随其后
                    (papxOff + 4) to (cb2 * 2 - 2)
                } else {
                    (papxOff + 3) to (cb * 2 - 3)
                }

                if (grpprlLen > 0 && grpprlStart + grpprlLen <= pageOff + 511) {
                    if (containsTtpSprm(wordDoc, grpprlStart, grpprlStart + grpprlLen)) {
                        ttpEnds.add(fcEnd)
                    }
                }
            }
        }
        return ttpEnds
    }

    private fun containsTtpSprm(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Boolean {
        var pos = start
        var isTtp = false
        while (pos + 2 <= end) {
            val sprm = bytes.u16le(pos)
            pos += 2
            val spra = (sprm ushr 13) and 0x07
            val operandLen = when (spra) {
                0, 1 -> 1
                2, 4, 5 -> 2
                3 -> 4
                7 -> 3
                6 -> {
                    if (sprm == 0xD608) {
                        if (pos + 2 > end) break
                        bytes.u16le(pos) + 1
                    } else {
                        if (pos >= end) break
                        val len = bytes[pos].toInt() and 0xFF
                        if (sprm == 0xC615 && len == 255) {
                            break
                        } else {
                            1 + len
                        }
                    }
                }
                else -> break
            }
            if (pos + operandLen > end) break
            if (sprm == SPRM_PF_TTP || sprm == SPRM_PF_INNER_TTP) {
                isTtp = (bytes[pos].toInt() and 0xFF) != 0
            }
            pos += operandLen
        }
        return isTtp
    }

    /**
     * 将 Word 字符流按 `0x07`（单元格/行结束）、`0x0D`（段落结束）与域代码（`0x13..0x14..0x15`）
     * 还原为有序的纯文本段落与 `<table>` 块。
     */
    private fun buildStructuredBlocks(
        stream: CharStreamWithOffsets,
        ttpParaEndFcSet: Set<Int>,
    ): List<String> {
        val blocks = ArrayList<String>()
        val currentTable = ArrayList<List<String>>()
        val currentRow = ArrayList<String>()
        val buf = StringBuilder()

        // 域代码过滤：0x13(Field Begin) .. 0x14(Field Separator) 之间为指令名（如 HYPERLINK），跳过；
        // 0x14 .. 0x15(Field End) 之间为可见显示文本，保留。
        var fieldInstructionDepth = 0
        val hasExplicitTtp = ttpParaEndFcSet.isNotEmpty()

        fun flushTableIfAny() {
            if (currentRow.isNotEmpty()) {
                if (currentRow.any { it.isNotBlank() }) {
                    currentTable += currentRow.toList()
                }
                currentRow.clear()
            }
            if (currentTable.isNotEmpty()) {
                val html = renderCompactHtmlTable(grid = currentTable)
                if (html.isNotEmpty()) {
                    blocks += html
                }
                currentTable.clear()
            }
        }

        val text = stream.text
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when (ch) {
                '\u0013' -> {
                    fieldInstructionDepth++
                }
                '\u0014' -> {
                    if (fieldInstructionDepth > 0) fieldInstructionDepth--
                }
                '\u0015' -> {
                    if (fieldInstructionDepth > 0) fieldInstructionDepth--
                }
                '\u0007' -> {
                    val endFc = stream.endByteOffsets.getOrElse(i) { -1 }
                    val isExplicitRowEnd = hasExplicitTtp && endFc in ttpParaEndFcSet
                    val cellVal = buf.toString().trim()
                    buf.setLength(0)

                    if (isExplicitRowEnd) {
                        // 当前 \u0007 本身就是行终止符 TTP（前面若无单独文本则直接封行）
                        if (cellVal.isNotEmpty()) {
                            currentRow += cellVal
                        }
                        if (currentRow.isNotEmpty()) {
                            currentTable += currentRow.toList()
                            currentRow.clear()
                        }
                    } else if (!hasExplicitTtp && cellVal.isEmpty() && currentRow.isNotEmpty() &&
                        (i + 1 >= text.length || text[i + 1] != '\u0007')
                    ) {
                        // 无 PapxFkp 元信息时的启发式行结束：非空行末尾紧跟的单个行尾 \u0007
                        currentTable += currentRow.toList()
                        currentRow.clear()
                    } else {
                        currentRow += cellVal
                    }
                }
                '\r', '\u000C' -> {
                    if (fieldInstructionDepth <= 0) {
                        val para = buf.toString().trim()
                        buf.setLength(0)
                        if (currentRow.isNotEmpty() || currentTable.isNotEmpty()) {
                            // 若刚离开表格区域进入普通段落，先把已积累的表格刷出
                            if (para.isNotEmpty()) {
                                flushTableIfAny()
                                blocks += para
                            } else if (currentRow.isEmpty()) {
                                flushTableIfAny()
                            }
                        } else if (para.isNotEmpty()) {
                            blocks += para
                        }
                    }
                }
                '\u000B', '\n' -> {
                    if (fieldInstructionDepth <= 0) {
                        buf.append('\n')
                    }
                }
                '\t' -> {
                    if (fieldInstructionDepth <= 0) {
                        buf.append('\t')
                    }
                }
                else -> {
                    if (fieldInstructionDepth <= 0 && (ch >= ' ' || ch > '\u007F') && ch != '\u0001' && ch != '\u0008') {
                        buf.append(ch)
                    }
                }
            }
            i++
        }

        val tail = buf.toString().trim()
        if (tail.isNotEmpty()) {
            flushTableIfAny()
            blocks += tail
        } else {
            flushTableIfAny()
        }

        return blocks
    }

    private fun decodeCp1252Byte(b: Int): Char = when (b) {
        0x80 -> '\u20AC'
        0x82 -> '\u201A'
        0x83 -> '\u0192'
        0x84 -> '\u201E'
        0x85 -> '\u2026'
        0x86 -> '\u2020'
        0x87 -> '\u2021'
        0x88 -> '\u02C6'
        0x89 -> '\u2030'
        0x8A -> '\u0160'
        0x8B -> '\u2039'
        0x8C -> '\u0152'
        0x8E -> '\u017D'
        0x91 -> '\u2018'
        0x92 -> '\u2019'
        0x93 -> '\u201C'
        0x94 -> '\u201D'
        0x95 -> '\u2022'
        0x96 -> '\u2013'
        0x97 -> '\u2014'
        0x98 -> '\u02DC'
        0x99 -> '\u2122'
        0x9A -> '\u0161'
        0x9B -> '\u203A'
        0x9C -> '\u0153'
        0x9E -> '\u017E'
        0x9F -> '\u0178'
        else -> b.toChar()
    }

    private val GB18030_CHARSET: Charset = runCatching { Charset.forName("GB18030") }
        .getOrElse { Charset.forName("GBK") }

    private const val SPRM_PF_TTP = 0x2417
    private const val SPRM_PF_INNER_TTP = 0x244C
}
