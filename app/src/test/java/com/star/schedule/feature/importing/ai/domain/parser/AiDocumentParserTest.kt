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
    fun `detects OLE2 binary and PDF magic bytes explicitly`() {
        val ole2 = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
            0, 0,
        )
        val oleResult = AiDocumentParser.parse(ole2, "old.xls", AiDocumentKind.Excel)
        assertTrue(oleResult is DocumentParseResult.UnsupportedBinary)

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
}
