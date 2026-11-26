package com.star.schedule.core.network

import okio.BufferedSource

/** 单个 SSE 帧，[event] 默认为 `"message"`。 */
data class SseEvent(
    val event: String,
    val data: String,
)

/**
 * 按行解码 SSE 事件流。
 *
 * 遵循 SSE 规范：忽略以 `:` 开头的注释帧（如保活 `: ping`），累积多行 `data:`，
 * 遇到空行派发事件并重置 `event` 类型。
 */
class SseLineDecoder(
    private val onEvent: (SseEvent) -> Unit,
) {
    private var currentEvent: String = DEFAULT_EVENT
    private val dataLines = mutableListOf<String>()

    fun feedLine(rawLine: String) {
        val line = rawLine.trimEnd('\r')
        if (line.isEmpty()) {
            if (dataLines.isNotEmpty()) {
                val payload = dataLines.joinToString("\n")
                dataLines.clear()
                onEvent(SseEvent(event = currentEvent, data = payload))
            }
            currentEvent = DEFAULT_EVENT
            return
        }

        if (line.startsWith(":")) {
            return
        }

        val colonIndex = line.indexOf(':')
        val field = if (colonIndex >= 0) line.substring(0, colonIndex) else line
        val rawValue = if (colonIndex >= 0) line.substring(colonIndex + 1) else ""
        val value = rawValue.removePrefix(" ")

        when (field) {
            "event" -> {
                val trimmed = value.trim()
                if (trimmed.isNotEmpty()) {
                    currentEvent = trimmed
                }
            }
            "data" -> dataLines += value
        }
    }

    private companion object {
        const val DEFAULT_EVENT = "message"
    }
}

/**
 * 从 [source] 逐行读取并派发 SSE 事件。
 *
 * 每读取到一行（含 `: ping` 与空行）先调用 [onLineRead] 供调用方刷新空闲看门狗；
 * 当 [onEvent] 返回 `false` 时提前终止读取。
 */
suspend fun readSseEvents(
    source: BufferedSource,
    onLineRead: () -> Unit = {},
    onEvent: suspend (SseEvent) -> Boolean,
) {
    val pendingEvents = ArrayDeque<SseEvent>()
    val decoder = SseLineDecoder { pendingEvents.addLast(it) }

    while (true) {
        val line = source.readUtf8Line() ?: break
        onLineRead()
        decoder.feedLine(line)
        while (pendingEvents.isNotEmpty()) {
            val event = pendingEvents.removeFirst()
            if (!onEvent(event)) {
                return
            }
        }
    }
}
