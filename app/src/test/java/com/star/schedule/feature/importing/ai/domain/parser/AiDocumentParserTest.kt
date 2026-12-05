package com.star.schedule.feature.importing.ai.domain.parser

import com.star.schedule.feature.importing.ai.domain.AiDocumentKind
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDocumentParserTest {

    @Test
    fun `decodes UTF-8 BOM, UTF-16LE BOM and falls back to GB18030 for legacy CSV`() {
        val utf8BomCsv = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "课程,时间\n\"高等数学, 上册\",1-2节".toByteArray(StandardCharsets.UTF_8)
        val bomRes = AiDocumentParser.parse(utf8BomCsv, "schedule.csv", AiDocumentKind.Csv)
            as DocumentParseResult.Success
        assertTrue(bomRes.document.sections.single().content.contains("<td>高等数学, 上册</td>"))

        val gbText = "星期,课程\n周一,\"大学英语\n外语楼\""
        val gbBytes = gbText.toByteArray(Charset.forName("GB18030"))
        val gbRes = AiDocumentParser.parse(gbBytes, "gbk.csv", AiDocumentKind.Csv)
            as DocumentParseResult.Success
        val html = gbRes.document.sections.single().content
        assertTrue(html.contains("<td>周一</td>"))
        assertTrue(html.contains("<td>大学英语\n外语楼</td>"))
    }

    @Test
    fun `parses fake xls HTML table preserving rowspan, colspan and cleaning styles`() {
        val fakeXlsHtml = """
            <!DOCTYPE html>
            <html>
            <head>
              <style>.cell { color: red; }</style>
              <script>console.log("ignored")</script>
            </head>
            <body>
              <h2>2026春个人课表</h2>
              <table border="1" style="width:100%">
                <tr><th>节次</th><th>周一</th><th>周二</th></tr>
                <tr>
                  <td>1</td>
                  <td rowspan="2" style="color:blue">高等数学<br/>1-16周 教A201</td>
                  <td colspan=1>英语</td>
                </tr>
                <tr>
                  <td>2</td>
                  <td>体育</td>
                </tr>
              </table>
            </body>
            </html>
        """.trimIndent().toByteArray(Charset.forName("GB18030"))

        val result = AiDocumentParser.parse(fakeXlsHtml, "export.xls", AiDocumentKind.Excel)
            as DocumentParseResult.Success
        val content = result.document.sections.single().content
        assertTrue(content.contains("2026春个人课表"))
        assertTrue(!content.contains("color:blue"))
        assertTrue(!content.contains("ignored"))
        assertTrue(content.contains("""<td rowspan="2">高等数学"""))
        assertTrue(content.contains("<td>体育</td>"))

        val fragmentHtml = "<div><table><tr><th>周一</th></tr><tr><td>离散数学 1-16周</td></tr></table></div>"
            .toByteArray(Charsets.UTF_8)
        val htmlKindResult = AiDocumentParser.parse(fragmentHtml, "fragment.html", AiDocumentKind.Html)
            as DocumentParseResult.Success
        assertTrue(htmlKindResult.document.sections.single().content.contains("<td>离散数学 1-16周</td>"))
    }

    @Test
    fun `parses Excel 2003 SpreadsheetML XML with MergeDown and Index`() {
        val xmlBytes = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
                      xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
              <Worksheet ss:Name="春季课表">
                <Table>
                  <Row>
                    <Cell><Data ss:Type="String">节次</Data></Cell>
                    <Cell><Data ss:Type="String">周一</Data></Cell>
                  </Row>
                  <Row>
                    <Cell><Data ss:Type="Number">1</Data></Cell>
                    <Cell ss:MergeDown="1"><Data ss:Type="String">线代</Data></Cell>
                  </Row>
                  <Row>
                    <Cell><Data ss:Type="Number">2</Data></Cell>
                  </Row>
                </Table>
              </Worksheet>
            </Workbook>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val result = AiDocumentParser.parse(xmlBytes, "legacy.xls", AiDocumentKind.Excel)
            as DocumentParseResult.Success
        assertEquals("春季课表", result.document.sections.single().title)
        val table = result.document.sections.single().content
        assertTrue(table.contains("""<td rowspan="2">线代</td>"""))
        assertTrue(table.contains("<td>2</td>"))
    }

    @Test
    fun `parses multi-sheet XLSX with sharedStrings, mergeCells and AA coordinates even when renamed as xls`() {
        val xlsxBytes = buildZipBytes(
            "xl/sharedStrings.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <si><t>节次</t></si>
                  <si><t>周一</t></si>
                  <si><r><t>物理</t></r><r><t>实验</t></r></si>
                  <si><t>远列课程</t></si>
                </sst>
            """.trimIndent(),
            "xl/workbook.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>
                    <sheet name="主课表" sheetId="1" r:id="rId1"/>
                    <sheet name="作息时间" sheetId="2" r:id="rId2"/>
                  </sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Target="/xl/worksheets/sheet2.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1" t="s"><v>1</v></c>
                    </row>
                    <row r="2">
                      <c r="A2"><v>1</v></c>
                      <c r="B2" t="s"><v>2</v></c>
                      <c r="AA2" t="s"><v>3</v></c>
                    </row>
                    <row r="3">
                      <c r="A3"><v>2</v></c>
                    </row>
                  </sheetData>
                  <mergeCells count="1">
                    <mergeCell ref="B2:B3"/>
                  </mergeCells>
                </worksheet>
            """.trimIndent(),
            "xl/worksheets/sheet2.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="inlineStr"><is><t>第1节</t></is></c>
                      <c r="B1" t="str"><v>08:00-08:45</v></c>
                    </row>
                  </sheetData>
                </worksheet>
            """.trimIndent(),
        )

        val result = AiDocumentParser.parse(xlsxBytes, "renamed.xls", AiDocumentKind.Excel)
            as DocumentParseResult.Success
        assertEquals("XLSX", result.document.formatLabel)
        assertEquals(2, result.document.sections.size)
        assertEquals("主课表", result.document.sections[0].title)
        assertTrue(result.document.sections[0].content.contains("""<td rowspan="2">物理实验</td>"""))
        assertTrue(result.document.sections[0].content.contains("<td>远列课程</td>"))
        assertEquals("作息时间", result.document.sections[1].title)
        assertTrue(result.document.sections[1].content.contains("<td>08:00-08:45</td>"))

        assertEquals(1 to 26, XlsxTableParser.parseCellCoord("AA2"))
    }

    @Test
    fun `parses DOCX paragraphs and table with gridSpan and vMerge`() {
        val docxBytes = buildZipBytes(
            "word/document.xml" to """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>计算机学院课表</w:t></w:r></w:p>
                    <w:tbl>
                      <w:tr>
                        <w:tc><w:p><w:r><w:t>节次</w:t></w:r></w:p></w:tc>
                        <w:tc><w:tcPr><w:gridSpan w:val="2"/></w:tcPr><w:p><w:r><w:t>周中课程</w:t></w:r></w:p></w:tc>
                      </w:tr>
                      <w:tr>
                        <w:tc><w:p><w:r><w:t>1</w:t></w:r></w:p></w:tc>
                        <w:tc><w:tcPr><w:vMerge w:val="restart"/></w:tcPr><w:p><w:r><w:t>操作系统</w:t></w:r></w:p></w:tc>
                        <w:tc><w:p><w:r><w:t>编译原理</w:t></w:r></w:p></w:tc>
                      </w:tr>
                      <w:tr>
                        <w:tc><w:p><w:r><w:t>2</w:t></w:r></w:p></w:tc>
                        <w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc>
                        <w:tc><w:p><w:r><w:t>数据结构</w:t></w:r></w:p></w:tc>
                      </w:tr>
                    </w:tbl>
                  </w:body>
                </w:document>
            """.trimIndent(),
        )

        val result = AiDocumentParser.parse(docxBytes, "timetable.docx", AiDocumentKind.Word)
            as DocumentParseResult.Success
        val content = result.document.sections.single().content
        assertTrue(content.contains("计算机学院课表"))
        assertTrue(content.contains("""<td colspan="2">周中课程</td>"""))
        assertTrue(content.contains("""<td rowspan="2">操作系统</td>"""))
        assertTrue(content.contains("<td>数据结构</td>"))
    }

    @Test
    fun `parses OLE2 binary XLS with SST CONTINUE split, time format, RK numbers and MERGEDCELLS`() {
        val wbStream = buildSampleBiff8WorkbookStream()
        val oleBytes = buildOle2Container(
            listOf("Workbook" to wbStream),
        )

        // 即使后缀被错误命名为 .doc，也应按内部 Workbook 流准确识别为 XLS
        val result = AiDocumentParser.parse(oleBytes, "exported_by_jiaowu.doc", AiDocumentKind.Word)
            as DocumentParseResult.Success
        assertEquals("XLS", result.document.formatLabel)
        val section = result.document.sections.single()
        assertEquals("个人课表", section.title)
        val html = section.content
        assertTrue("Expected colspan=3 header in: $html", html.contains("""<td colspan="3">2025-2026学年课表</td>"""))
        assertTrue("Expected time formatted cell 08:00 in: $html", html.contains("<td>08:00</td>"))
        assertTrue("Expected CONTINUE-split Chinese string in: $html", html.contains("基于Java的Web应用程序开发◇张老师"))
        assertTrue("Expected RK integer cell 1 in: $html", html.contains("<td>1</td>"))
    }

    @Test
    fun `parses OLE2 binary DOC with Piece Table, PapxFkp TTP empty middle cells and field codes`() {
        val (wordDocBytes, table1Bytes) = buildSampleBinaryDocStreams()
        val oleBytes = buildOle2Container(
            listOf(
                "WordDocument" to wordDocBytes,
                "1Table" to table1Bytes,
            ),
        )

        val result = AiDocumentParser.parse(oleBytes, "student_schedule.doc", AiDocumentKind.Word)
            as DocumentParseResult.Success
        assertEquals("DOC", result.document.formatLabel)
        val content = result.document.sections.single().content
        assertTrue("Expected title paragraph in: $content", content.contains("计算机系个人课表"))
        assertTrue("Expected visible field result without field instruction in: $content", !content.contains("HYPERLINK"))
        assertTrue("Expected visible field display text in: $content", content.contains("教务系统导出"))
        // 验证带空单元格的行（第三大节 | 空 | Java项目开发）未被误拆行
        assertTrue(
            "Expected empty middle cell preserved in same row: $content",
            content.contains("<tr><td>第三大节</td><td></td><td>Java应用项目开发</td></tr>"),
        )
    }

    @Test
    fun `parses Word 2003 XML, MHTML quoted-printable GBK and RTF pseudo-doc tables`() {
        // 1. Word 2003 WordprocessingML XML (.doc)
        val word2003Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <?mso-application progid="Word.Document"?>
            <w:wordDocument xmlns:w="http://schemas.microsoft.com/office/word/2003/wordml"
                            xmlns:wx="http://schemas.microsoft.com/office/word/2003/auxHint">
              <w:body>
                <wx:sect>
                  <w:p><w:r><w:t>2026春季WordXML课表</w:t></w:r></w:p>
                  <w:tbl>
                    <w:tr>
                      <w:tc><w:p><w:r><w:t>第一大节</w:t></w:r></w:p></w:tc>
                      <w:tc><w:tcPr><w:vmerge w:val="restart"/></w:tcPr><w:p><w:r><w:t>软件工程</w:t></w:r></w:p></w:tc>
                    </w:tr>
                    <w:tr>
                      <w:tc><w:p><w:r><w:t>第二大节</w:t></w:r></w:p></w:tc>
                      <w:tc><w:tcPr><w:vmerge/></w:tcPr><w:p/></w:tc>
                    </w:tr>
                  </w:tbl>
                </wx:sect>
              </w:body>
            </w:wordDocument>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val xmlRes = AiDocumentParser.parse(word2003Xml, "schedule.doc", AiDocumentKind.Word)
            as DocumentParseResult.Success
        assertEquals("Word XML", xmlRes.document.formatLabel)
        assertTrue(xmlRes.document.sections.single().content.contains("""<td rowspan="2">软件工程</td>"""))

        // 2. MHTML (.doc) with GBK Quoted-Printable HTML table
        val gbkHtml = "<html><body><table><tr><td>星期一</td><td>高等数学A</td></tr></table></body></html>"
        val qpBody = gbkHtml.toByteArray(Charset.forName("GB18030"))
            .joinToString("") { b -> "=%02X".format(b.toInt() and 0xFF) }
        val mhtmlBytes = """
            MIME-Version: 1.0
            Content-Type: multipart/related; boundary="----=_NextPart_001"

            ------=_NextPart_001
            Content-Type: text/html; charset="gb2312"
            Content-Transfer-Encoding: quoted-printable

            $qpBody
            ------=_NextPart_001--
        """.trimIndent().toByteArray(StandardCharsets.US_ASCII)

        val mhtmlRes = AiDocumentParser.parse(mhtmlBytes, "mhtml_export.doc", AiDocumentKind.Word)
            as DocumentParseResult.Success
        assertEquals("MHTML (Word)", mhtmlRes.document.formatLabel)
        assertTrue(mhtmlRes.document.sections.single().content.contains("<td>高等数学A</td>"))

        // 3. RTF (.doc) with fonttbl ignored group, GBK \'xx hex escapes and \trowd...\cell...\row
        val gbkCourseHex = "大学物理".toByteArray(Charset.forName("GB18030"))
            .joinToString("") { b -> "\\'%02x".format(b.toInt() and 0xFF) }
        val rtfBytes = (
            "{\\rtf1\\ansi\\ansicpg936{\\fonttbl{\\f0 SimSun;}}" +
                "\\pard 2026\\u26149?\\par" +
                "\\trowd \\intbl 1-2\\cell $gbkCourseHex\\cell \\row}"
            ).toByteArray(StandardCharsets.US_ASCII)

        val rtfRes = AiDocumentParser.parse(rtfBytes, "rtf_export.doc", AiDocumentKind.Word)
            as DocumentParseResult.Success
        assertEquals("RTF", rtfRes.document.formatLabel)
        val rtfContent = rtfRes.document.sections.single().content
        assertTrue(!rtfContent.contains("SimSun"))
        assertTrue(rtfContent.contains("2026春"))
        assertTrue(rtfContent.contains("<tr><td>1-2</td><td>大学物理</td></tr>"))
    }

    @Test
    fun `handles truncated or unknown OLE2 container and PDF magic bytes explicitly`() {
        val truncatedOle2 = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
            0, 0,
        )
        val truncatedResult = AiDocumentParser.parse(truncatedOle2, "broken.xls", AiDocumentKind.Excel)
        assertTrue(truncatedResult is DocumentParseResult.Failed)

        val unknownOle2 = buildOle2Container(listOf("PowerPoint Document" to ByteArray(512)))
        val unknownResult = AiDocumentParser.parse(unknownOle2, "slides.ppt", AiDocumentKind.Word)
        assertTrue(unknownResult is DocumentParseResult.UnsupportedBinary)

        val pdfBytes = "%PDF-1.7\n...".toByteArray(StandardCharsets.US_ASCII)
        val pdfResult = AiDocumentParser.parse(pdfBytes, "schedule.pdf", AiDocumentKind.Pdf)
        assertTrue(pdfResult is DocumentParseResult.RequiresVisual)
    }

    private fun buildZipBytes(vararg entries: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    /**
     * 构造合法的 512B 扇区 OLE2 复合文档容器（测试专用，所有流均 >= 4096B 走常规 FAT 链）。
     */
    private fun buildOle2Container(streams: List<Pair<String, ByteArray>>): ByteArray {
        val paddedStreams = streams.map { (name, data) ->
            val minLen = maxOf(data.size, 4096)
            val rounded = ((minLen + 511) / 512) * 512
            name to data.copyOf(rounded) to data.size
        }

        val sectorList = ArrayList<ByteArray>()
        val streamStartSectors = ArrayList<Int>()
        for ((pair, _) in paddedStreams) {
            val bytes = pair.second
            streamStartSectors += sectorList.size
            for (s in 0 until (bytes.size / 512)) {
                sectorList += bytes.copyOfRange(s * 512, (s + 1) * 512)
            }
        }

        // 构造 Directory 扇区（Root Entry + 各流目录项，每扇区 4 项）
        val totalEntries = 1 + paddedStreams.size
        val dirSectorCount = (totalEntries + 3) / 4
        val dirStartSector = sectorList.size
        val dirBytes = ByteArray(dirSectorCount * 512)

        fun writeDirEntry(entryIdx: Int, name: String, objType: Int, startSec: Int, size: Int) {
            val base = entryIdx * 128
            val nameUtf16 = name.toByteArray(StandardCharsets.UTF_16LE)
            System.arraycopy(nameUtf16, 0, dirBytes, base, nameUtf16.size)
            writeU16(dirBytes, base + 64, nameUtf16.size + 2)
            dirBytes[base + 66] = objType.toByte()
            dirBytes[base + 67] = 1 // black node
            writeS32(dirBytes, base + 68, -1)
            writeS32(dirBytes, base + 72, -1)
            writeS32(dirBytes, base + 76, if (objType == 5 && paddedStreams.isNotEmpty()) 1 else -1)
            writeS32(dirBytes, base + 116, startSec)
            writeS32(dirBytes, base + 120, size)
        }

        writeDirEntry(0, "Root Entry", 5, -2, 0)
        paddedStreams.forEachIndexed { idx, (pair, origSize) ->
            writeDirEntry(idx + 1, pair.first, 2, streamStartSectors[idx], origSize)
        }
        for (s in 0 until dirSectorCount) {
            sectorList += dirBytes.copyOfRange(s * 512, (s + 1) * 512)
        }

        // 构造单扇区 FAT
        val fatSectorIndex = sectorList.size
        val fatBytes = ByteArray(512) { 0xFF.toByte() } // 默认 FREESECT = -1
        var secCursor = 0
        for ((pair, _) in paddedStreams) {
            val count = pair.second.size / 512
            for (k in 0 until count) {
                val next = if (k == count - 1) -2 else (secCursor + 1)
                writeS32(fatBytes, secCursor * 4, next)
                secCursor++
            }
        }
        for (k in 0 until dirSectorCount) {
            val next = if (k == dirSectorCount - 1) -2 else (secCursor + 1)
            writeS32(fatBytes, secCursor * 4, next)
            secCursor++
        }
        writeS32(fatBytes, fatSectorIndex * 4, -3) // FATSECT = -3
        sectorList += fatBytes

        // 构造 512B Header
        val header = ByteArray(512)
        val magic = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
        )
        System.arraycopy(magic, 0, header, 0, 8)
        writeU16(header, 24, 0x003E)
        writeU16(header, 26, 0x0003)
        writeU16(header, 28, 0xFFFE)
        writeU16(header, 30, 9) // 512B sector
        writeU16(header, 32, 6) // 64B mini-sector
        writeS32(header, 44, 1) // 1 FAT sector
        writeS32(header, 48, dirStartSector)
        writeS32(header, 56, 4096) // cutoff
        writeS32(header, 60, -2)
        writeS32(header, 64, 0)
        writeS32(header, 68, -2)
        writeS32(header, 72, 0)
        for (i in 0 until 109) {
            writeS32(header, 76 + i * 4, if (i == 0) fatSectorIndex else -1)
        }

        val out = ByteArrayOutputStream(512 * (1 + sectorList.size))
        out.write(header)
        sectorList.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun buildSampleBiff8WorkbookStream(): ByteArray {
        val globals = ByteArrayOutputStream()
        fun rec(id: Int, payload: ByteArray, target: ByteArrayOutputStream = globals) {
            val h = ByteArray(4)
            writeU16(h, 0, id)
            writeU16(h, 2, payload.size)
            target.write(h)
            target.write(payload)
        }

        // Workbook Globals BOF (0x0809)
        rec(0x0809, ByteArray(16).also { writeU16(it, 0, 0x0600); writeU16(it, 2, 0x0005) })
        // XF[0]: 일반格式 (ifmt = 0); XF[1]: 时间格式 (ifmt = 20 -> "h:mm")
        rec(0x00E0, ByteArray(20).also { writeU16(it, 2, 0) })
        rec(0x00E0, ByteArray(20).also { writeU16(it, 2, 20) })

        // 占位计算 BOUNDSHEET 的 bofOffset：先构造 SST + CONTINUE + EOF，再回填偏移
        val sstChunk1 = ByteArrayOutputStream()
        val hdr8 = ByteArray(8)
        writeS32(hdr8, 0, 2)
        writeS32(hdr8, 4, 2) // 2 个唯一字符串
        sstChunk1.write(hdr8)
        // String 0: "2025-2026学年课表" (完整在首块)
        val s0 = "2025-2026学年课表"
        val s0Bytes = s0.toByteArray(StandardCharsets.UTF_16LE)
        sstChunk1.write(byteArrayOf((s0.length and 0xFF).toByte(), (s0.length ushr 8).toByte(), 0x01))
        sstChunk1.write(s0Bytes)
        // String 1: "基于Java的Web应用程序开发◇张老师" -> 故意拆成首块前 6 个字符 + CONTINUE 后段字符，且附带 1 个 RichRun (4B)
        val s1 = "基于Java的Web应用程序开发◇张老师"
        val s1PartA = s1.substring(0, 6).toByteArray(StandardCharsets.UTF_16LE)
        val s1PartB = s1.substring(6).toByteArray(StandardCharsets.UTF_16LE)
        sstChunk1.write(byteArrayOf((s1.length and 0xFF).toByte(), (s1.length ushr 8).toByte(), 0x09)) // fHighByte(1) | fRichSt(8)
        sstChunk1.write(byteArrayOf(0x01, 0x00)) // cRun = 1
        sstChunk1.write(s1PartA)

        val sstContinue = ByteArrayOutputStream()
        sstContinue.write(0x01) // CONTINUE 首字节新压缩标志 = UTF-16LE
        sstContinue.write(s1PartB)
        sstContinue.write(byteArrayOf(0, 0, 0, 0)) // 4B Formatting Run

        val sheetName = "个人课表"
        val sheetNameUtf16 = sheetName.toByteArray(StandardCharsets.UTF_16LE)
        val boundSheetLen = 8 + sheetNameUtf16.size
        val globalsPrefixLen = globals.size()
        val sheetBofOffset = globalsPrefixLen +
            (4 + boundSheetLen) +
            (4 + sstChunk1.size()) +
            (4 + sstContinue.size()) +
            4 // EOF

        val bsPayload = ByteArray(boundSheetLen)
        writeS32(bsPayload, 0, sheetBofOffset)
        bsPayload[4] = 0 // visible
        bsPayload[5] = 0 // worksheet
        bsPayload[6] = sheetName.length.toByte()
        bsPayload[7] = 0x01 // UTF-16LE
        System.arraycopy(sheetNameUtf16, 0, bsPayload, 8, sheetNameUtf16.size)
        rec(0x0085, bsPayload)
        rec(0x00FC, sstChunk1.toByteArray())
        rec(0x003C, sstContinue.toByteArray())
        rec(0x000A, ByteArray(0))

        // Worksheet Substream
        rec(0x0809, ByteArray(16).also { writeU16(it, 0, 0x0600); writeU16(it, 2, 0x0010) })
        // Row 0, Col 0: LABELSST -> s0 ("2025-2026学年课表")
        rec(0x00FD, ByteArray(10).also { writeU16(it, 0, 0); writeU16(it, 2, 0); writeS32(it, 6, 0) })
        // Row 1, Col 0: RK integer 1 -> ((1 shl 2) or 0x02)
        rec(0x027E, ByteArray(10).also { writeU16(it, 0, 1); writeU16(it, 2, 0); writeU16(it, 4, 0); writeS32(it, 6, (1 shl 2) or 0x02) })
        // Row 1, Col 1: NUMBER 8/24 = 0.3333333333333333 with XF=1 (time format -> "08:00")
        rec(0x0203, ByteArray(14).also {
            writeU16(it, 0, 1)
            writeU16(it, 2, 1)
            writeU16(it, 4, 1) // XF 1
            writeS64(it, 6, (8.0 / 24.0).toBits())
        })
        // Row 1, Col 2: LABELSST -> s1 ("基于Java的Web应用程序开发◇张老师")
        rec(0x00FD, ByteArray(10).also { writeU16(it, 0, 1); writeU16(it, 2, 2); writeS32(it, 6, 1) })
        // MERGEDCELLS: Row 0..0, Col 0..2 (colspan = 3)
        rec(0x00E5, ByteArray(10).also {
            writeU16(it, 0, 1)
            writeU16(it, 2, 0)
            writeU16(it, 4, 0)
            writeU16(it, 6, 0)
            writeU16(it, 8, 2)
        })
        rec(0x000A, ByteArray(0))
        return globals.toByteArray()
    }

    private fun buildSampleBinaryDocStreams(): Pair<ByteArray, ByteArray> {
        // 正文包含：标题段落 + 带域代码的说明段落 + 含空中间格的 1 行 3 列表格
        val para1 = "计算机系个人课表\r"
        val para2 = "\u0013HYPERLINK \"https://jw.edu.cn\"\u0014教务系统导出\u0015\r"
        val rowCell1 = "第三大节\u0007"
        val rowCell2Empty = "\u0007"
        val rowCell3 = "Java应用项目开发\u0007"
        val rowTtp = "\u0007" // 该段落打上 sprmPFTtp (0x2417) 标记
        val fullText = para1 + para2 + rowCell1 + rowCell2Empty + rowCell3 + rowTtp
        val textUtf16 = fullText.toByteArray(StandardCharsets.UTF_16LE)

        // WordDocument 布局：
        // 0..511: FIB (512B)
        // 512..1023: 正文 UTF-16LE
        // 1024..1535: PapxFkp 页 (pn = 2)
        val wordDoc = ByteArray(1536)
        writeU16(wordDoc, 0, 0xA5EC) // wIdent
        writeU16(wordDoc, 0x000A, 0x0200) // fWhichTblStm = 1 -> "1Table"
        writeS32(wordDoc, 0x0018, 512) // fcMin
        writeS32(wordDoc, 0x001C, 512 + textUtf16.size) // fcMac
        writeU16(wordDoc, 32, 14) // csw = 14 -> lwCountOffset = 62
        writeU16(wordDoc, 62, 22) // cslw = 22 -> lwStart = 64, fcLcbCountOffset = 152
        writeS32(wordDoc, 64 + 12, fullText.length) // ccpText
        writeU16(wordDoc, 152, 93) // cbRgFcLcb = 93 -> fcLcbStart = 154

        System.arraycopy(textUtf16, 0, wordDoc, 512, textUtf16.size)

        // 构造 PapxFkp 页 (offset = 1024, pn = 2)：标记最后一个 \u0007 (TTP) 段落为 sprmPFTtp = 1
        val pageOff = 1024
        val ttpStartFc = 512 + (fullText.length - 1) * 2
        val ttpEndFc = 512 + fullText.length * 2
        wordDoc[pageOff + 511] = 1 // cpara = 1
        writeS32(wordDoc, pageOff + 0, ttpStartFc)
        writeS32(wordDoc, pageOff + 4, ttpEndFc)
        // bx[0] 位于 pageOff + 8 (13 字节)，首字节 bOffset = 100 -> papxOff = pageOff + 200
        wordDoc[pageOff + 8] = 100
        val papxOff = pageOff + 200
        // cb = 3 -> total bytes = 6 -> istd(2B) + sprmPFTtp(2B: 0x2417) + val(1B: 1)
        wordDoc[papxOff] = 3
        writeU16(wordDoc, papxOff + 1, 0) // istd
        writeU16(wordDoc, papxOff + 3, 0x2417) // sprmPFTtp
        wordDoc[papxOff + 5] = 1

        // 构造 1Table 流：
        // [0..11]: PlcfBtePapx (2 个 fc + 1 个 pn=2 = 12B)
        // [12..32]: Clx (Pcdt: 0x02 + lcb=16 + cp[0]=0, cp[1]=len + Pcd(8B, fc=512 UTF-16LE))
        val table1 = ByteArray(64)
        writeS32(table1, 0, 512)
        writeS32(table1, 4, ttpEndFc)
        writeS32(table1, 8, 2) // pn = 2 -> offset 1024

        val clxOff = 12
        table1[clxOff] = 0x02 // Pcdt
        writeS32(table1, clxOff + 1, 16) // lcbPcd = 4*(1+1) + 8*1 = 16
        writeS32(table1, clxOff + 5, 0) // cp[0]
        writeS32(table1, clxOff + 9, fullText.length) // cp[1]
        // Pcd (8B at clxOff + 13): bytes [2..5] = fc (512, bit 30 = 0 => UTF-16LE)
        writeS32(table1, clxOff + 13 + 2, 512)

        val fcLcbStart = 154
        // Pair 13: PlcfBtePapx
        writeS32(wordDoc, fcLcbStart + 13 * 8, 0)
        writeS32(wordDoc, fcLcbStart + 13 * 8 + 4, 12)
        // Pair 33: Clx
        writeS32(wordDoc, fcLcbStart + 33 * 8, clxOff)
        writeS32(wordDoc, fcLcbStart + 33 * 8 + 4, 21)

        return wordDoc to table1
    }

    private fun writeU16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeS32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeS64(buf: ByteArray, offset: Int, value: Long) {
        writeS32(buf, offset, value.toInt())
        writeS32(buf, offset + 4, (value ushr 32).toInt())
    }
}
