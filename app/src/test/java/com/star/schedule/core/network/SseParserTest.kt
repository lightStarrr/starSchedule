package com.star.schedule.core.network

import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class SseParserTest {

    @Test
    fun `decodes event types, multi-line data, comments and resets event name`() = runTest {
        val raw = buildString {
            append(": ping\n")
            append("event: meta\n")
            append("data: {\"id\":\"1\"}\n")
            append("\n")
            append("data: 第一行\n")
            append("data:第二行\n")
            append("data:  保留第二个空格\n")
            append("\n")
            append("event: error\r\n")
            append("data: {\"error\":{\"code\":\"UPSTREAM_TIMEOUT\"}}\r\n")
            append("\r\n")
            append("data: [DONE]\n")
            append("\n")
        }

        val events = mutableListOf<SseEvent>()
        var lineCount = 0
        readSseEvents(
            source = Buffer().writeUtf8(raw),
            onLineRead = { lineCount++ },
            onEvent = {
                events += it
                true
            },
        )

        assertEquals(13, lineCount)
        assertEquals(
            listOf(
                SseEvent("meta", "{\"id\":\"1\"}"),
                SseEvent("message", "第一行\n第二行\n 保留第二个空格"),
                SseEvent("error", "{\"error\":{\"code\":\"UPSTREAM_TIMEOUT\"}}"),
                SseEvent("message", "[DONE]"),
            ),
            events,
        )
    }

    @Test
    fun `does not emit incomplete trailing frame without blank line`() = runTest {
        val raw = "data: {\"partial\":true}\n"
        val events = mutableListOf<SseEvent>()

        readSseEvents(
            source = Buffer().writeUtf8(raw),
            onEvent = {
                events += it
                true
            },
        )

        assertEquals(emptyList<SseEvent>(), events)
    }

    @Test
    fun `stops reading immediately when handler returns false`() = runTest {
        val raw = buildString {
            append("data: first\n\n")
            append("data: [DONE]\n\n")
            append("data: trailing\n\n")
        }
        val events = mutableListOf<SseEvent>()

        readSseEvents(
            source = Buffer().writeUtf8(raw),
            onEvent = { event ->
                events += event
                event.data != "[DONE]"
            },
        )

        assertEquals(
            listOf(
                SseEvent("message", "first"),
                SseEvent("message", "[DONE]"),
            ),
            events,
        )
    }
}
