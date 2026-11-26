package com.star.schedule.feature.ai.data

import com.star.schedule.feature.ai.domain.AiTool
import com.star.schedule.feature.ai.domain.AiToolCall
import com.star.schedule.feature.ai.domain.AiToolCallFunction
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class AiToolCallAccumulatorTest {

    @Test
    fun `merges fragmented deltas and orders by index`() {
        val accumulator = AiToolCallAccumulator()
        val extra = buildJsonObject { put("signature", "abc") }

        accumulator.append(index = 1, id = "call_2", type = null, name = "get_notes", argumentsDelta = "{\"date\":")
        accumulator.append(index = 0, id = "call_1", type = "function", name = "get_schedule", argumentsDelta = "{\"week")
        accumulator.append(index = 1, argumentsDelta = "\"2026-11-26\"}")
        accumulator.append(index = 0, argumentsDelta = "day\":3}", extraContent = extra)

        val result = accumulator.build()

        assertEquals(
            listOf(
                AiToolCall(
                    id = "call_1",
                    type = AiTool.TYPE_FUNCTION,
                    function = AiToolCallFunction("get_schedule", """{"weekday":3}"""),
                    extraContent = extra,
                ),
                AiToolCall(
                    id = "call_2",
                    type = AiTool.TYPE_FUNCTION,
                    function = AiToolCallFunction("get_notes", """{"date":"2026-11-26"}"""),
                    extraContent = null,
                ),
            ),
            result,
        )
    }
}
