package com.star.schedule.feature.ai.data

import com.star.schedule.feature.ai.domain.AiTool
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import java.util.TreeMap
import kotlinx.serialization.json.JsonElement

/**
 * 按流式帧里的 `delta.tool_calls[].index` 增量聚合工具调用定义与参数片段。
 */
internal class AiToolCallAccumulator {
    private val entries = TreeMap<Int, Entry>()

    fun append(
        index: Int,
        id: String? = null,
        type: String? = null,
        name: String? = null,
        argumentsDelta: String? = null,
        extraContent: JsonElement? = null,
    ) {
        val entry = entries.getOrPut(index) { Entry() }
        if (!id.isNullOrBlank()) {
            entry.id = id
        }
        if (!type.isNullOrBlank()) {
            entry.type = type
        }
        if (!name.isNullOrEmpty()) {
            entry.name.append(name)
        }
        if (!argumentsDelta.isNullOrEmpty()) {
            entry.arguments.append(argumentsDelta)
        }
        if (extraContent != null) {
            entry.extraContent = extraContent
        }
    }

    fun build(): List<AiToolCall> = entries.values.map { entry ->
        AiToolCall(
            id = entry.id.orEmpty(),
            function = AiToolCallFunction(
                name = entry.name.toString(),
                arguments = entry.arguments.toString(),
            ),
            type = entry.type?.takeIf { it.isNotBlank() } ?: AiTool.TYPE_FUNCTION,
            extraContent = entry.extraContent,
        )
    }

    private class Entry {
        var id: String? = null
        var type: String? = null
        val name = StringBuilder()
        val arguments = StringBuilder()
        var extraContent: JsonElement? = null
    }
}
