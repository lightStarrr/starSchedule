package com.star.schedule.feature.importing.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiDocumentKindTest {

    @Test
    fun `resolveAiDocumentKind supports all seven document categories by extension`() {
        assertEquals(AiDocumentKind.Word, resolveAiDocumentKind("schedule.doc", null))
        assertEquals(AiDocumentKind.Word, resolveAiDocumentKind("Schedule.DOCX", "application/octet-stream"))
        assertEquals(AiDocumentKind.Excel, resolveAiDocumentKind("term.xls", null))
        assertEquals(AiDocumentKind.Excel, resolveAiDocumentKind("TERM.XLSX", null))
        assertEquals(AiDocumentKind.Csv, resolveAiDocumentKind("courses.csv", "text/plain"))
        assertEquals(AiDocumentKind.Pdf, resolveAiDocumentKind("syllabus.pdf", null))
        assertEquals(AiDocumentKind.Html, resolveAiDocumentKind("timetable.html", null))
        assertEquals(AiDocumentKind.Html, resolveAiDocumentKind("TIMETABLE.HTM", "text/plain"))
        assertEquals(AiDocumentKind.Html, resolveAiDocumentKind("saved_page.mhtml", null))
        assertEquals(AiDocumentKind.Text, resolveAiDocumentKind("notes.txt", null))
        assertEquals(AiDocumentKind.Markdown, resolveAiDocumentKind("readme.md", null))
        assertEquals(AiDocumentKind.Markdown, resolveAiDocumentKind("guide.MARKDOWN", null))
    }

    @Test
    fun `resolveAiDocumentKind rejects non-whitelisted extensions even with text plain mime`() {
        assertNull(resolveAiDocumentKind("debug.log", "text/plain"))
        assertNull(resolveAiDocumentKind("payload.json", "text/plain"))
        assertNull(resolveAiDocumentKind("screenshot.png", "image/png"))
        assertNull(resolveAiDocumentKind("archive.zip", "application/zip"))
    }

    @Test
    fun `resolveAiDocumentKind falls back to exact mime when display name has no extension`() {
        assertEquals(AiDocumentKind.Text, resolveAiDocumentKind("untitled", "text/plain; charset=utf-8"))
        assertEquals(AiDocumentKind.Html, resolveAiDocumentKind("webpage", "text/html; charset=utf-8"))
        assertEquals(AiDocumentKind.Csv, resolveAiDocumentKind(null, "text/csv"))
        assertEquals(AiDocumentKind.Pdf, resolveAiDocumentKind("", "application/pdf"))
        assertEquals(
            AiDocumentKind.Excel,
            resolveAiDocumentKind(
                "export",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            ),
        )
        assertNull(resolveAiDocumentKind("unknown", "application/octet-stream"))
    }

    @Test
    fun `resolveAiDocumentBadge distinguishes legacy and modern office extensions`() {
        assertEquals("DOC", resolveAiDocumentBadge(AiDocumentKind.Word, "old.doc"))
        assertEquals("DOCX", resolveAiDocumentBadge(AiDocumentKind.Word, "new.docx"))
        assertEquals("XLS", resolveAiDocumentBadge(AiDocumentKind.Excel, "old.xls"))
        assertEquals("XLSX", resolveAiDocumentBadge(AiDocumentKind.Excel, "new.xlsx"))
        assertEquals("CSV", resolveAiDocumentBadge(AiDocumentKind.Csv, "a.csv"))
        assertEquals("PDF", resolveAiDocumentBadge(AiDocumentKind.Pdf, "a.pdf"))
        assertEquals("HTML", resolveAiDocumentBadge(AiDocumentKind.Html, "a.html"))
        assertEquals("TXT", resolveAiDocumentBadge(AiDocumentKind.Text, "a.txt"))
        assertEquals("MD", resolveAiDocumentBadge(AiDocumentKind.Markdown, "a.md"))
    }

    @Test
    fun `resolveAiDocumentShortTitle strips known extension and preserves fallback`() {
        assertEquals("大三上课表", resolveAiDocumentShortTitle("大三上课表.xlsx", "DOC"))
        assertEquals("notes.backup", resolveAiDocumentShortTitle("notes.backup.txt", "TXT"))
        assertEquals("my.config", resolveAiDocumentShortTitle("my.config", "TXT"))
        assertEquals("PDF", resolveAiDocumentShortTitle("   ", "PDF"))
        assertEquals("MD", resolveAiDocumentShortTitle(null, "MD"))
    }
}
